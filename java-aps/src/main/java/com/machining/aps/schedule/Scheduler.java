package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Comparison;
import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.OrderImpact;
import com.machining.aps.schedule.ScheduleModels.OrderResult;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.PreviousTask;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;
import com.machining.aps.schedule.SlotCalendar.Candidate;

import java.util.HashMap;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Finite-capacity job-shop scheduling rules, independent of Spring and the database. */
public final class Scheduler {
    private static final LocalDateTime EPOCH = LocalDateTime.of(2020, 1, 1, 0, 0);
    private static final long DAY_MINUTES = 1440;
    private static final List<String> SIZE_ORDER = List.of("small", "medium", "long");

    private Scheduler() {
    }

    public static ScheduleResult schedule(ScheduleInput input) {
        int slot = input.slotMinutes();
        long now = minute(input.now());
        List<Machine> machines = input.machines();
        List<Person> people = input.people();
        List<WorkWindow> calendarWindows = new ArrayList<>(input.workWindows());
        appendOvertimeWindows(calendarWindows, input.machineOvertime());
        appendOvertimeWindows(calendarWindows, input.personOvertime());
        SlotCalendar calendar = SlotCalendar.build(calendarWindows, slot);
        int n = calendar.times.length;

        Map<String, Integer> machineIndex = indexByCode(machines.stream().map(Machine::code).toList());
        Map<String, Integer> personIndex = indexByCode(people.stream().map(Person::code).toList());
        byte[][] machineBusy = new byte[machines.size()][n];
        byte[][] personBusy = new byte[people.size()][n];
        byte[][] machineBlocked = calendar.availabilityBlocked(
                machines.size(), machineIndex, input.workWindows(), input.machineOvertime(), slot);
        byte[][] personBlocked = calendar.availabilityBlocked(
                people.size(), personIndex, input.workWindows(), input.personOvertime(), slot);
        calendar.blockIntervals(machineBlocked, machineIndex, input.downtime(), slot);
        calendar.blockIntervals(personBlocked, personIndex, input.leave(), slot);

        List<Order> sortedOrders = new ArrayList<>(input.orders());
        sortedOrders.sort(orderComparator(input.options().priorityPolicy()));
        List<ScheduledTask> tasks = new ArrayList<>();
        String[] machineLastFamily = new String[machines.size()];
        ResourceState resources = new ResourceState(machines, people, calendar,
                machineBusy, personBusy, machineBlocked, personBlocked,
                input.allowedGroups(), slot, input.changeoverEnabled(),
                input.changeoverMinutes(), machineLastFamily);
        PlanMemory planMemory = PlanMemory.prepare(input, sortedOrders, resources, now);

        for (Order order : sortedOrders) {
            List<Operation> operations = order.operations();
            long earliest = Math.max(now, minute(order.readyAt() == null ? input.now() : order.readyAt()));
            double[] durations = new double[operations.size()];
            for (int i = 0; i < operations.size(); i++) {
                durations[i] = operationDuration(operations.get(i));
            }

            for (int opIndex = 0; opIndex < operations.size(); opIndex++) {
                Operation operation = operations.get(opIndex);
                if (operation.complete()) {
                    continue;
                }
                int duration = (int) Math.ceil(durations[opIndex]);
                int slotCount = Math.max(1, (int) Math.ceil(duration / (double) slot));
                double laterMinutes = 0;
                for (int j = opIndex + 1; j < operations.size(); j++) {
                    if (!operations.get(j).complete()) {
                        laterMinutes += durations[j];
                    }
                }
                long operationDeadline = minute(order.effectiveDueAt()) - Math.round(laterMinutes);

                if (operation.outsourced()) {
                    int remainingQty = Math.max(0,
                            operation.plannedQty() - operation.completedQty());
                    long leadMinutes = operation.outsourcingLeadDays() == null ? 0
                            : (long) Math.ceil(operation.outsourcingLeadDays().doubleValue() * DAY_MINUTES);
                    LocalDateTime start = time(earliest);
                    LocalDateTime end = start.plusMinutes(Math.max(slot, leadMinutes));
                    int outsourcingMinutes = (int) Math.max(slot, leadMinutes);
                    tasks.add(new ScheduledTask(order.id(), order.orderKey(), opIndex,
                            operation.name(), operation.group(), null, null, start, end,
                            outsourcingMinutes, duration, remainingQty, operation.setupMinutes(),
                            operation.unitMinutes(), false, false, false,
                            operation.locked() || operation.started(), order.lotId(), order.lotNo(),
                            0, remainingQty, order.routeCode(), false));
                    earliest = minute(end) + operation.waitMinutes();
                    continue;
                }

                int remainingQty = Math.max(0, operation.plannedQty() - operation.completedQty());
                OperationKey operationKey = new OperationKey(order.id(), order.lotId(), opIndex);
                List<FrozenSegment> frozenSegments = planMemory.frozenSegments(operationKey);
                if (!frozenSegments.isEmpty()) {
                    long operationEnd = earliest;
                    for (FrozenSegment segment : frozenSegments) {
                        PreviousTask previous = segment.previous();
                        if (earliest > minute(previous.startAt())) {
                            throw new FrozenPlanConflictException("订单 " + order.orderKey()
                                    + " 工序 " + opIndex + " 的前序或准备工作在冻结开始时间之后完成");
                        }
                        CandidateChoice frozenChoice = scheduleFrozen(resources, operation, order,
                                previous.allocatedQty() > 0
                                        ? previous.allocatedQty() : remainingQty,
                                previous, segment.reservation());
                        Candidate frozen = frozenChoice.candidate();
                        markFamily(resources, operation, frozen.machineIndex());
                        LocalDateTime frozenStart = time(calendar.times[frozen.startIndex()]);
                        LocalDateTime frozenEnd = time(calendar.times[frozen.endIndex()] + slot);
                        operationEnd = Math.max(operationEnd, minute(frozenEnd));
                        tasks.add(new ScheduledTask(order.id(), order.orderKey(), opIndex,
                                operation.name(), operation.group(),
                                machines.get(frozen.machineIndex()).code(),
                                people.get(frozen.personIndex()).code(), frozenStart, frozenEnd,
                                frozenChoice.slotCount() * slot, frozenChoice.durationMinutes(),
                                remainingQty, operation.setupMinutes(), operation.unitMinutes(),
                                frozen.preferred(), !frozen.preferred(), false, true,
                                order.lotId(), order.lotNo(), previous.splitNo(),
                                previous.allocatedQty() > 0
                                        ? previous.allocatedQty() : remainingQty,
                                order.routeCode(), true));
                    }
                    earliest = operationEnd + operation.waitMinutes();
                    continue;
                }

                CandidateChoice fullChoice = findCandidate(resources, operation, order, remainingQty,
                        earliest, operationDeadline, Set.of());
                PreviousTask previous = planMemory.single(operationKey);
                if (input.options().minChangePreference() && previous != null) {
                    fullChoice = preferPrevious(resources, operation, order, remainingQty,
                            earliest, operationDeadline, previous, fullChoice);
                }
                Candidate chosen = fullChoice == null ? null : fullChoice.candidate();
                if (fullChoice != null) {
                    duration = fullChoice.durationMinutes();
                    slotCount = fullChoice.slotCount();
                }

                List<PlannedSegment> split = null;
                boolean maySplit = input.options().allowSplit()
                        && remainingQty >= 2
                        && !operation.started() && !operation.locked()
                        && operation.designatedEquipmentCode() == null
                        && operationDeadline >= earliest
                        && (chosen == null || chosen.end() > operationDeadline);
                if (maySplit) {
                    split = trySplit(resources, operation, order, remainingQty,
                            earliest, operationDeadline);
                }

                if (split != null) {
                    long operationEnd = earliest;
                    for (int splitNo = 0; splitNo < split.size(); splitNo++) {
                        PlannedSegment segment = split.get(splitNo);
                        Candidate part = segment.choice().candidate();
                        LocalDateTime start = time(calendar.times[part.startIndex()]);
                        LocalDateTime end = time(calendar.times[part.endIndex()] + slot);
                        operationEnd = Math.max(operationEnd, minute(end));
                        tasks.add(new ScheduledTask(order.id(), order.orderKey(), opIndex,
                                operation.name(), operation.group(),
                                machines.get(part.machineIndex()).code(),
                                people.get(part.personIndex()).code(), start, end,
                                segment.choice().slotCount() * slot,
                                segment.choice().durationMinutes(), remainingQty,
                                operation.setupMinutes(), operation.unitMinutes(), part.preferred(),
                                !part.preferred(), false, false, order.lotId(), order.lotNo(),
                                splitNo, segment.qty(), order.routeCode(), false));
                    }
                    earliest = operationEnd + operation.waitMinutes();
                    continue;
                }

                if (chosen == null) {
                    tasks.add(new ScheduledTask(order.id(), order.orderKey(), opIndex,
                            operation.name(), operation.group(), null, null, null, null,
                            duration, duration, remainingQty, operation.setupMinutes(),
                            operation.unitMinutes(), false, false, true,
                            operation.locked() || operation.started(), order.lotId(), order.lotNo(),
                            0, remainingQty, order.routeCode(), false));
                    earliest = now + input.horizonDays() * DAY_MINUTES;
                    continue;
                }

                reserve(resources, chosen, slotCount, false);
                markFamily(resources, operation, chosen.machineIndex());
                LocalDateTime start = time(calendar.times[chosen.startIndex()]);
                LocalDateTime end = time(calendar.times[chosen.endIndex()] + slot);
                tasks.add(new ScheduledTask(order.id(), order.orderKey(), opIndex,
                        operation.name(), operation.group(),
                        machines.get(chosen.machineIndex()).code(),
                        people.get(chosen.personIndex()).code(), start, end,
                        slotCount * slot, duration, remainingQty,
                        operation.setupMinutes(), operation.unitMinutes(), chosen.preferred(),
                        !chosen.preferred(), false, operation.locked() || operation.started(),
                        order.lotId(), order.lotNo(), 0, remainingQty, order.routeCode(), false));
                earliest = minute(end) + operation.waitMinutes();
            }
        }

        OutcomeCalculator.Outcome outcome = OutcomeCalculator.calculate(
                input, tasks, calendar, machineBlocked, personBlocked, now);
        return new ScheduleResult(tasks, outcome.orderResults(), outcome.machineLoads(),
                outcome.peopleLoads(), outcome.metrics());
    }

    public static Comparison compare(ScheduleResult base, ScheduleResult current) {
        Map<TaskKey, ScheduledTask> baseMap = new HashMap<>();
        for (ScheduledTask task : base.tasks()) {
            baseMap.put(taskKey(task), task);
        }
        int changed = 0;
        int machineChanges = 0;
        int startChanges = 0;
        int personChanges = 0;
        int frozenConflicts = 0;
        for (ScheduledTask task : current.tasks()) {
            ScheduledTask before = baseMap.get(taskKey(task));
            if (before == null) {
                continue;
            }
            boolean taskChanged = !Objects.equals(before.startAt(), task.startAt())
                    || !Objects.equals(before.machineCode(), task.machineCode())
                    || !Objects.equals(before.personCode(), task.personCode());
            if (taskChanged) {
                changed++;
                if (before.frozen()) {
                    frozenConflicts++;
                }
                if (!Objects.equals(before.machineCode(), task.machineCode())) {
                    machineChanges++;
                }
                if (!Objects.equals(before.startAt(), task.startAt())) {
                    startChanges++;
                }
                if (!Objects.equals(before.personCode(), task.personCode())) {
                    personChanges++;
                }
            }
        }

        List<OrderImpact> impacts = new ArrayList<>();
        for (OrderResult after : current.orderResults()) {
            OrderResult before = base.orderResults().stream()
                    .filter(o -> o.orderId() == after.orderId()).findFirst().orElse(null);
            if (before == null) {
                continue;
            }
            Long delta = before.completionAt() != null && after.completionAt() != null
                    ? Duration.between(before.completionAt(), after.completionAt()).toMinutes() : null;
            long beforeLate = before.lateMinutes() == null ? 0 : before.lateMinutes();
            long afterLate = after.lateMinutes() == null ? 0 : after.lateMinutes();
            if (Math.abs(delta == null ? 0 : delta) >= 30 || beforeLate != afterLate) {
                impacts.add(new OrderImpact(after.orderId(), after.orderKey(),
                        before.completionAt(), after.completionAt(), delta, beforeLate, afterLate));
            }
        }
        impacts.sort(Comparator.comparingLong((OrderImpact impact) ->
                -Math.abs(impact.deltaMinutes() == null ? 0 : impact.deltaMinutes())));
        return new Comparison(changed, machineChanges, startChanges, personChanges,
                impacts, frozenConflicts);
    }

    public static long minute(LocalDateTime value) {
        return Duration.between(EPOCH, value).toMinutes();
    }

    public static LocalDateTime time(long minute) {
        return EPOCH.plusMinutes(minute);
    }

    /**
     * Splits one lot operation by quantity across different compatible machines. Trials are
     * reserved immediately so later parts see earlier parts' people and machine bookings;
     * unsuccessful trials are rolled back before trying another split count.
     */
    private static List<PlannedSegment> trySplit(
            ResourceState resources,
            Operation operation,
            Order order,
            int remainingQty,
            long earliest,
            long operationDeadline
    ) {
        int maxParts = Math.min(remainingQty, resources.machines().size());
        for (int parts = 2; parts <= maxParts; parts++) {
            List<PlannedSegment> trial = new ArrayList<>();
            Set<Integer> usedMachines = new java.util.HashSet<>();
            String[] familyBefore = resources.machineLastFamily().clone();
            long latestCandidateEnd = Long.MIN_VALUE;
            boolean feasible = true;
            int baseQty = remainingQty / parts;
            int remainder = remainingQty % parts;

            for (int partIndex = 0; partIndex < parts; partIndex++) {
                int qty = baseQty + (partIndex < remainder ? 1 : 0);
                CandidateChoice choice = findCandidate(resources, operation, order, qty,
                        earliest, operationDeadline, usedMachines);
                if (choice == null) {
                    feasible = false;
                    break;
                }
                usedMachines.add(choice.candidate().machineIndex());
                reserve(resources, choice.candidate(), choice.slotCount(), false);
                markFamily(resources, operation, choice.candidate().machineIndex());
                trial.add(new PlannedSegment(qty, choice));
                latestCandidateEnd = Math.max(latestCandidateEnd, choice.candidate().end());
            }

            if (feasible && latestCandidateEnd <= operationDeadline) {
                return trial;
            }
            for (PlannedSegment segment : trial) {
                reserve(resources, segment.choice().candidate(),
                        segment.choice().slotCount(), true);
            }
            System.arraycopy(familyBefore, 0, resources.machineLastFamily(), 0,
                    familyBefore.length);
        }
        return null;
    }

    private static CandidateChoice findCandidate(
            ResourceState resources,
            Operation operation,
            Order order,
            int qty,
            long earliest,
            long operationDeadline,
            Set<Integer> excludedMachines
    ) {
        List<Machine> machines = resources.machines();
        List<Person> people = resources.people();
        SlotCalendar calendar = resources.calendar();
        Candidate bestPreferred = null;
        Candidate bestAny = null;

        for (int mi = 0; mi < machines.size(); mi++) {
            if (excludedMachines.contains(mi)) {
                continue;
            }
            Machine machine = machines.get(mi);
            if (!machineAllowed(resources, operation, order, mi)) {
                continue;
            }

            int machineDuration = operationDuration(operation, machine, qty);
            int windowSlotCount = machineWindowSlots(
                    resources, operation, mi, machineDuration);
            for (int pi = 0; pi < people.size(); pi++) {
                Person person = people.get(pi);
                if (!personAllowed(operation, person, machine)) {
                    continue;
                }
                Candidate candidate = calendar.find(
                        resources.machineBusy()[mi], resources.personBusy()[pi],
                        resources.machineBlocked()[mi], resources.personBlocked()[pi],
                        earliest, windowSlotCount, mi, pi,
                        machine.group().equals(operation.group()));
                if (candidate == null) {
                    continue;
                }
                if (bestAny == null || candidate.end() < bestAny.end()
                        || (candidate.end() == bestAny.end()
                        && candidate.preferred() && !bestAny.preferred())) {
                    bestAny = candidate;
                }
                if (candidate.preferred()
                        && (bestPreferred == null || candidate.end() < bestPreferred.end())) {
                    bestPreferred = candidate;
                }
            }
        }

        Candidate chosen;
        if (bestPreferred != null && bestPreferred.end() <= operationDeadline) {
            chosen = bestPreferred;
        } else if (bestPreferred != null) {
            chosen = bestAny != null && bestAny.end() < bestPreferred.end() - resources.slotMinutes()
                    ? bestAny : bestPreferred;
        } else {
            chosen = bestAny;
        }
        if (chosen == null) {
            return null;
        }
        int duration = operationDuration(operation, machines.get(chosen.machineIndex()), qty);
        int slotCount = machineWindowSlots(
                resources, operation, chosen.machineIndex(), duration);
        return new CandidateChoice(chosen, duration, slotCount);
    }

    private static boolean machineAllowed(ResourceState resources, Operation operation,
                                          Order order, int machineIndex) {
        Machine machine = resources.machines().get(machineIndex);
        List<String> allowedGroups = resources.allowedGroups()
                .getOrDefault(operation.group(), List.of(operation.group()));
        if (!allowedGroups.contains(machine.group())) {
            return false;
        }
        if (!"qc".equals(machine.group()) && !machine.lineCodes().contains(order.lineCode())) {
            return false;
        }
        if (sizeRank(machine.maxSize()) < sizeRank(order.sizeCode())) {
            return false;
        }
        if (operation.designatedEquipmentCode() != null
                && !Objects.equals(operation.designatedEquipmentCode(), machine.code())) {
            return false;
        }
        if (machine.precisionLevel() < operation.minPrecisionLevel()) {
            return false;
        }
        return !(operation.started() || operation.locked())
                || operation.fixedEquipmentCode() == null
                || Objects.equals(operation.fixedEquipmentCode(), machine.code());
    }

    private static boolean personAllowed(Operation operation, Person person, Machine machine) {
        if (!person.qualifiedEquipmentCodes().contains(machine.code())) {
            return false;
        }
        return !(operation.started() || operation.locked())
                || operation.fixedPersonCode() == null
                || Objects.equals(operation.fixedPersonCode(), person.code());
    }

    private static CandidateChoice preferPrevious(
            ResourceState resources, Operation operation, Order order, int qty,
            long earliest, long operationDeadline, PreviousTask previous,
            CandidateChoice normal) {
        if (previous.machineCode() == null || previous.personCode() == null
                || previous.startAt() == null) {
            return normal;
        }
        int mi = machineIndex(resources.machines(), previous.machineCode());
        int pi = personIndex(resources.people(), previous.personCode());
        if (mi < 0 || pi < 0
                || !machineAllowed(resources, operation, order, mi)
                || !personAllowed(operation, resources.people().get(pi),
                resources.machines().get(mi))) {
            return normal;
        }
        Machine machine = resources.machines().get(mi);
        int duration = operationDuration(operation, machine, qty);
        int slotCount = machineWindowSlots(resources, operation, mi, duration);
        long requestedStart = minute(previous.startAt());
        boolean preferred = machine.group().equals(operation.group());
        Candidate candidate = requestedStart >= earliest
                ? exactCandidate(resources, mi, pi, requestedStart, slotCount, preferred)
                : null;
        if (candidate == null) {
            candidate = resources.calendar().find(
                    resources.machineBusy()[mi], resources.personBusy()[pi],
                    resources.machineBlocked()[mi], resources.personBlocked()[pi],
                    earliest, slotCount, mi, pi, preferred);
        }
        if (candidate == null) {
            return normal;
        }
        CandidateChoice continuity = new CandidateChoice(candidate, duration, slotCount);
        if (candidate.end() <= operationDeadline
                || normal == null || candidate.end() <= normal.candidate().end()) {
            return continuity;
        }
        return normal;
    }

    private static CandidateChoice scheduleFrozen(
            ResourceState resources, Operation operation, Order order, int qty,
            PreviousTask previous, AnchorReservation reservation) {
        Candidate old = new Candidate(reservation.machineIndex(), reservation.personIndex(),
                reservation.startIndex(),
                reservation.startIndex() + reservation.slotCount() - 1,
                previous.startAt() == null ? 0 : minute(previous.startAt()), 0, true);
        reserve(resources, old, reservation.slotCount(), true);

        int mi = machineIndex(resources.machines(), previous.machineCode());
        int pi = personIndex(resources.people(), previous.personCode());
        if (mi < 0 || pi < 0
                || !machineAllowed(resources, operation, order, mi)
                || !personAllowed(operation, resources.people().get(pi),
                resources.machines().get(mi))) {
            throw frozenConflict(order, operation, "原设备或人员已不具备当前工序资格");
        }
        Machine machine = resources.machines().get(mi);
        int duration = operationDuration(operation, machine, qty);
        int slotCount = machineWindowSlots(resources, operation, mi, duration);
        Candidate candidate = exactCandidate(resources, mi, pi, minute(previous.startAt()),
                slotCount, machine.group().equals(operation.group()));
        if (candidate == null) {
            throw frozenConflict(order, operation,
                    "原开始时间遇停机、请假、资源占用或班次变化");
        }
        reserve(resources, candidate, slotCount, false);
        return new CandidateChoice(candidate, duration, slotCount);
    }

    private static FrozenPlanConflictException frozenConflict(Order order, Operation operation,
                                                                String reason) {
        return new FrozenPlanConflictException("订单 " + order.orderKey()
                + " 工序 " + operation.seq() + " 的冻结计划无法保持：" + reason
                + "。请先解锁或调整冻结设置后再试排");
    }

    private static Candidate exactCandidate(ResourceState resources, int mi, int pi,
                                            long requestedStart, int slotCount,
                                            boolean preferred) {
        SlotCalendar calendar = resources.calendar();
        int startIndex = SlotCalendar.lowerBound(calendar.times, requestedStart);
        if (startIndex >= calendar.times.length
                || calendar.times[startIndex] != requestedStart
                || startIndex + slotCount > calendar.times.length
                || calendar.runLength[startIndex] < slotCount) {
            return null;
        }
        for (int k = 0; k < slotCount; k++) {
            int index = startIndex + k;
            if (resources.machineBusy()[mi][index] != 0
                    || resources.personBusy()[pi][index] != 0
                    || resources.machineBlocked()[mi][index] != 0
                    || resources.personBlocked()[pi][index] != 0) {
                return null;
            }
        }
        return new Candidate(mi, pi, startIndex, startIndex + slotCount - 1,
                calendar.times[startIndex],
                calendar.times[startIndex + slotCount - 1], preferred);
    }

    private static int machineIndex(List<Machine> machines, String code) {
        for (int i = 0; i < machines.size(); i++) {
            if (machines.get(i).code().equals(code)) {
                return i;
            }
        }
        return -1;
    }

    private static int personIndex(List<Person> people, String code) {
        for (int i = 0; i < people.size(); i++) {
            if (people.get(i).code().equals(code)) {
                return i;
            }
        }
        return -1;
    }

    private static void reserve(ResourceState resources, Candidate candidate,
                                int slotCount, boolean release) {
        for (int k = 0; k < slotCount; k++) {
            int index = candidate.startIndex() + k;
            byte value = release ? (byte) 0 : (byte) 1;
            resources.machineBusy()[candidate.machineIndex()][index] = value;
            resources.personBusy()[candidate.personIndex()][index] = value;
        }
    }

    private record ResourceState(
            List<Machine> machines,
            List<Person> people,
            SlotCalendar calendar,
            byte[][] machineBusy,
            byte[][] personBusy,
            byte[][] machineBlocked,
            byte[][] personBlocked,
            Map<String, List<String>> allowedGroups,
            int slotMinutes,
            boolean changeoverEnabled,
            Map<String, Integer> changeoverMinutes,
            String[] machineLastFamily
    ) {
    }

    private record CandidateChoice(Candidate candidate, int durationMinutes, int slotCount) {
    }

    private record PlannedSegment(int qty, CandidateChoice choice) {
    }

    private static double operationDuration(Operation operation) {
        int remaining = Math.max(0, operation.plannedQty() - operation.completedQty());
        double setup = operation.started() ? 0 : operation.setupMinutes();
        return Math.ceil(setup + remaining * operation.unitMinutes());
    }

    private static int operationDuration(Operation operation, Machine machine) {
        int remaining = Math.max(0, operation.plannedQty() - operation.completedQty());
        return operationDuration(operation, machine, remaining);
    }

    private static int operationDuration(Operation operation, Machine machine, int qty) {
        int allocatedQty = Math.max(0, qty);
        double setup = operation.started() ? 0 : operation.setupMinutes();
        int capacity = Math.max(1, machine.batchCapacity(operation.group()));
        double unitMinutes = Math.ceil(allocatedQty / (double) capacity)
                * operation.unitMinutes() / machine.efficiency(operation.group());
        return (int) Math.ceil(setup + unitMinutes);
    }

    private static int changeoverExtraMinutes(ResourceState resources,
                                              Operation operation, int machineIndex) {
        if (!resources.changeoverEnabled()) {
            return 0;
        }
        String family = operation.preparationFamily();
        if (family == null || family.isBlank()) {
            return 0;
        }
        String lastFamily = resources.machineLastFamily()[machineIndex];
        if (lastFamily == null || lastFamily.equals(family)) {
            return 0;
        }
        return resources.changeoverMinutes().getOrDefault(lastFamily + "|" + family, 0);
    }

    private static int machineWindowSlots(ResourceState resources, Operation operation,
                                          int machineIndex, int pureDurationMinutes) {
        int extra = changeoverExtraMinutes(resources, operation, machineIndex);
        return Math.max(1, (int) Math.ceil(
                (pureDurationMinutes + extra) / (double) resources.slotMinutes()));
    }

    private static void markFamily(ResourceState resources,
                                   Operation operation, int machineIndex) {
        String family = operation.preparationFamily();
        if (family != null && !family.isBlank()) {
            resources.machineLastFamily()[machineIndex] = family;
        }
    }

    private record OperationKey(long orderId, long lotId, int opIndex) {
    }

    private record AnchorReservation(int machineIndex, int personIndex,
                                     int startIndex, int slotCount) {
    }

    private record FrozenSegment(PreviousTask previous, AnchorReservation reservation) {
    }

    private record PlanMemory(
            Map<OperationKey, List<PreviousTask>> previousByOperation,
            Map<OperationKey, List<FrozenSegment>> frozenByOperation) {

        static PlanMemory prepare(ScheduleInput input, List<Order> orders,
                                  ResourceState resources, long now) {
            Map<OperationKey, List<PreviousTask>> grouped = new HashMap<>();
            if (input.previousTasks() != null) {
                for (PreviousTask task : input.previousTasks()) {
                    if (task == null) {
                        continue;
                    }
                    OperationKey key = new OperationKey(
                            task.orderId(), task.lotId(), task.opIndex());
                    grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(task);
                }
            }
            Map<OperationKey, List<FrozenSegment>> frozen = new HashMap<>();
            int freezeDays = Math.max(0, input.options().freezeDays());
            long freezeEnd = now + freezeDays * DAY_MINUTES;

            for (Order order : orders) {
                for (int opIndex = 0; opIndex < order.operations().size(); opIndex++) {
                    Operation operation = order.operations().get(opIndex);
                    OperationKey key = new OperationKey(order.id(), order.lotId(), opIndex);
                    List<PreviousTask> history = grouped.getOrDefault(key, List.of());
                    if (history.isEmpty() || operation.complete() || operation.outsourced()) {
                        continue;
                    }
                    boolean inFreezeWindow = freezeDays > 0 && history.stream()
                            .filter(task -> task.startAt() != null)
                            .mapToLong(task -> minute(task.startAt()))
                            .anyMatch(start -> start >= now && start < freezeEnd);
                    if (!operation.started() && !operation.locked() && !inFreezeWindow) {
                        continue;
                    }
                    if (history.stream().anyMatch(task -> task.startAt() == null
                            || task.machineCode() == null || task.personCode() == null)) {
                        throw frozenConflict(order, operation, "上一版缺少设备、人员或开始时间");
                    }
                    if (history.stream().anyMatch(task -> minute(task.startAt()) < now)) {
                        if (operation.started()) {
                            // 已开工工序保留实际设备/人员，剩余数量从当前时间重新排产。
                            continue;
                        }
                        throw frozenConflict(order, operation, "上一版开始时间已经过期");
                    }
                    if (history.size() > 1 && history.stream()
                            .anyMatch(task -> task.allocatedQty() <= 0)) {
                        throw frozenConflict(order, operation,
                                "旧版拆分任务缺少各段分配数量，无法安全恢复；请取消冻结后重排");
                    }
                    int remainingQty = Math.max(0,
                            operation.plannedQty() - operation.completedQty());
                    long previousQty = history.stream()
                            .mapToLong(task -> task.allocatedQty()).sum();
                    if (!operation.started() && previousQty > 0 && previousQty != remainingQty) {
                        throw frozenConflict(order, operation,
                                "工序数量已从 " + previousQty + " 改为 " + remainingQty
                                        + "，请先取消冻结或调整计划");
                    }

                    List<FrozenSegment> segments = new ArrayList<>();
                    for (PreviousTask previous : history) {
                        int mi = machineIndex(resources.machines(), previous.machineCode());
                        int pi = personIndex(resources.people(), previous.personCode());
                        if (mi < 0 || pi < 0
                                || !machineAllowed(resources, operation, order, mi)
                                || !personAllowed(operation, resources.people().get(pi),
                                resources.machines().get(mi))) {
                            throw frozenConflict(order, operation, "原设备或人员不再具备资格");
                        }
                        int qty = previous.allocatedQty() > 0
                                ? previous.allocatedQty() : remainingQty;
                        int duration = operationDuration(operation,
                                resources.machines().get(mi), qty);
                        int slots = machineWindowSlots(resources, operation, mi, duration);
                        Candidate candidate = exactCandidate(resources, mi, pi,
                                minute(previous.startAt()), slots, true);
                        if (candidate == null) {
                            throw frozenConflict(order, operation,
                                    "原开始时间遇停机、请假、班次变化或多个冻结任务重叠");
                        }
                        reserve(resources, candidate, slots, false);
                        AnchorReservation reservation = new AnchorReservation(
                                mi, pi, candidate.startIndex(), slots);
                        segments.add(new FrozenSegment(previous, reservation));
                    }
                    segments.sort(Comparator.comparingLong(
                            segment -> minute(segment.previous().startAt())));
                    frozen.put(key, List.copyOf(segments));
                }
            }
            return new PlanMemory(grouped, frozen);
        }

        PreviousTask single(OperationKey key) {
            List<PreviousTask> tasks = previousByOperation.getOrDefault(key, List.of());
            return tasks.size() == 1 ? tasks.getFirst() : null;
        }

        List<FrozenSegment> frozenSegments(OperationKey key) {
            return frozenByOperation.getOrDefault(key, List.of());
        }
    }

    private static TaskKey taskKey(ScheduledTask task) {
        return new TaskKey(task.orderId(), task.lotId(), task.opIndex(), task.splitNo());
    }

    private record TaskKey(long orderId, long lotId, int opIndex, int splitNo) {
    }

    private static Comparator<Order> orderComparator(String policy) {
        Comparator<Order> dueDate = Comparator.comparing(Order::effectiveDueAt)
                .thenComparing(Order::orderDate)
                .thenComparing(Order::orderKey)
                .thenComparingLong(Order::lotId);
        return switch (policy == null ? "DUE_DATE" : policy) {
            case "CUSTOMER_LEVEL" -> Comparator
                    .comparingInt((Order order) -> customerRank(order.customerLevel()))
                    .thenComparing(dueDate);
            case "URGENT_APPROVED" -> Comparator
                    .comparingInt(Order::urgentLevel).reversed()
                    .thenComparing(dueDate);
            case "COMBINED" -> Comparator
                    .comparingInt((Order order) -> "URGENT".equals(order.orderType())
                            || "URGENT_ORDER".equals(order.orderType()) ? 0 : 1)
                    .thenComparingInt(order -> customerRank(order.customerLevel()))
                    .thenComparing(dueDate);
            default -> dueDate;
        };
    }

    private static int customerRank(String level) {
        if (level == null) {
            return 4;
        }
        return switch (level.trim().toUpperCase()) {
            case "A" -> 0;
            case "B" -> 1;
            case "C" -> 2;
            default -> 3;
        };
    }

    private static int sizeRank(String size) {
        int index = SIZE_ORDER.indexOf(size);
        return index < 0 ? 1 : index + 1;
    }

    private static void appendOvertimeWindows(List<WorkWindow> windows,
                                              List<ResourceInterval> overtime) {
        if (overtime != null) {
            for (ResourceInterval interval : overtime) {
                windows.add(new WorkWindow(interval.startAt(), interval.endAt()));
            }
        }
    }

    private static Map<String, Integer> indexByCode(List<String> codes) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < codes.size(); i++) {
            result.put(codes.get(i), i);
        }
        return result;
    }
}
