package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;
import com.machining.aps.schedule.ScheduleValidator.Issue;
import com.machining.aps.schedule.ScheduleValidator.Report;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleValidatorTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 8, 0);
    private static final LocalDateTime DUE = NOW.plusDays(10);
    private static final String MACHINE = "M01";
    private static final String PERSON = "P01";
    private static final String UNQUALIFIED_PERSON = "P02";

    @Test
    void acceptsSequenceAndResourceCompatiblePlan() {
        ScheduleInput input = input(operations(2), List.of(), List.of(), workingDays());
        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, PERSON),
                task(1, NOW.plusHours(2), NOW.plusHours(4), MACHINE, PERSON)
        ));

        assertThat(report.errorCount()).isZero();
        assertThat(report.taskCount()).isEqualTo(2);
        assertThat(report.assignedCount()).isEqualTo(2);
    }

    @Test
    void reportsMissingOperationSequenceAndMachinePersonOverlaps() {
        ScheduleInput input = input(operations(3), List.of(), List.of(), workingDays());
        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, PERSON),
                task(1, NOW.plusHours(1), NOW.plusHours(3), MACHINE, PERSON)
        ));

        assertThat(codes(report)).contains(
                "MISSING_OPERATION", "OPERATION_ORDER",
                "EQUIPMENT_OVERLAP", "PERSON_OVERLAP");
        assertThat(report.errorCount()).isGreaterThanOrEqualTo(4);
    }

    @Test
    void reportsPersonWithoutEquipmentQualification() {
        ScheduleInput input = input(operations(1), List.of(), List.of(), workingDays());
        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, UNQUALIFIED_PERSON)
        ));

        assertThat(codes(report)).contains("PERSON_NOT_QUALIFIED");
        assertThat(report.errorCount()).isEqualTo(1);
    }

    @Test
    void reportsMachineDowntimeAndPersonLeave() {
        List<ResourceInterval> downtime = List.of(new ResourceInterval(
                MACHINE, NOW.plusMinutes(30), NOW.plusMinutes(90), "故障测试"));
        List<ResourceInterval> leave = List.of(new ResourceInterval(
                PERSON, NOW.plusMinutes(90), NOW.plusMinutes(150), "请假测试"));
        ScheduleInput input = input(operations(1), downtime, leave, workingDays());

        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, PERSON)
        ));

        assertThat(codes(report)).contains("MACHINE_DOWNTIME", "PERSON_LEAVE");
    }

    @Test
    void reportsTaskOutsideWorkWindow() {
        ScheduleInput input = input(operations(1), List.of(), List.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(1))));

        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(2), MACHINE, PERSON)
        ));

        assertThat(codes(report)).contains("OUTSIDE_WORK_WINDOW");
    }

    @Test
    void reportsUnassignedOperationAsWarningInsteadOfSilentlyDroppingIt() {
        ScheduleInput input = input(operations(1), List.of(), List.of(), workingDays());
        ScheduledTask unassigned = new ScheduledTask(
                100, "O-1", 0, "工序1", "mill", null, null, null, null,
                120, 100, 10, 0, 10, false, false, true, false);

        Report report = ScheduleValidator.validate(input, List.of(unassigned));

        assertThat(report.errorCount()).isZero();
        assertThat(report.warningCount()).isEqualTo(1);
        assertThat(codes(report)).contains("UNASSIGNED");
        assertThat(report.assignedCount()).isZero();
    }

    @Test
    void reportsPartiallyAssignedTaskAsHardErrorEvenWhenUnassignedFlagIsSet() {
        ScheduleInput input = input(operations(1), List.of(), List.of(), workingDays());
        ScheduledTask partial = new ScheduledTask(
                100, "O-1", 0, "工序1", "mill", MACHINE, null, NOW, NOW.plusHours(2),
                120, 100, 10, 0, 10, true, false, true, false);

        Report report = ScheduleValidator.validate(input, List.of(partial));

        assertThat(codes(report)).contains("INCOMPLETE_ASSIGNMENT");
        assertThat(codes(report)).doesNotContain("UNASSIGNED");
        assertThat(report.errorCount()).isEqualTo(1);
    }

    @Test
    void reportsInvalidTaskTimeRange() {
        ScheduleInput input = input(operations(1), List.of(), List.of(), workingDays());

        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW.plusHours(2), NOW, MACHINE, PERSON)
        ));

        assertThat(codes(report)).contains("INVALID_TIME_RANGE");
        assertThat(report.errorCount()).isEqualTo(1);
    }

    @Test
    void distinguishesLotsAndSplitNumbersAndRejectsOnlyExactDuplicateTaskKey() {
        List<Operation> operations = operations(1);
        Order lot7 = order(7, "L07", DUE, DUE, operations);
        Order lot8 = order(8, "L08", DUE, DUE, operations);
        ScheduleInput input = inputForOrders(List.of(lot7, lot8), List.of(), List.of(), workingDays());
        ScheduledTask first = taskForLot(7, 0, 0, NOW, NOW.plusHours(2), MACHINE, PERSON);
        List<ScheduledTask> tasks = new java.util.ArrayList<>(List.of(
                first,
                taskForLot(8, 0, 0, NOW.plusHours(2), NOW.plusHours(4), MACHINE, PERSON),
                taskForLot(7, 1, 0, NOW.plusHours(4), NOW.plusHours(6), MACHINE, PERSON)
        ));

        Report report = ScheduleValidator.validate(input, tasks);
        assertThat(report.errorCount()).isZero();
        assertThat(report.taskCount()).isEqualTo(3);

        tasks.add(first);
        Report duplicated = ScheduleValidator.validate(input, tasks);
        assertThat(codes(duplicated)).contains("DUPLICATE_TASK");
    }

    @Test
    void successorWaitsForEverySplitAndForAnUnassignedPredecessorSplit() {
        List<Operation> operations = operations(2);
        ScheduleInput input = inputForOrders(List.of(order(0, "L01", DUE, DUE, operations)),
                List.of(), List.of(), workingDays());
        ScheduledTask split0 = taskForLot(0, 0, 0, NOW, NOW.plusHours(1), MACHINE, PERSON);
        ScheduledTask split1 = taskForLot(0, 1, 0,
                NOW.plusHours(1), NOW.plusHours(2), MACHINE, PERSON);

        Report early = ScheduleValidator.validate(input, List.of(
                split0, split1,
                taskForLot(0, 0, 1, NOW.plusHours(1), NOW.plusHours(3), MACHINE, PERSON)));
        assertThat(codes(early)).contains("OPERATION_ORDER");

        Report ready = ScheduleValidator.validate(input, List.of(
                split0, split1,
                taskForLot(0, 0, 1, NOW.plusHours(2), NOW.plusHours(4), MACHINE, PERSON)));
        assertThat(ready.errorCount()).isZero();

        Report missingSplit = ScheduleValidator.validate(input, List.of(
                split0, unassignedTask(0, 1, 0),
                taskForLot(0, 0, 1, NOW.plusHours(2), NOW.plusHours(4), MACHINE, PERSON)));
        assertThat(codes(missingSplit)).contains("UNASSIGNED", "PREDECESSOR_NOT_SCHEDULED");
    }

    @Test
    void outsourcedTaskNeedsOnlyATimeRangeAndDoesNotUseInternalCalendars() {
        Operation base = operations(1).get(0);
        Operation outsourcing = new Operation(
                base.seq(), base.name(), base.group(), base.setupMinutes(), base.unitMinutes(),
                base.plannedQty(), base.completedQty(), false, false, null, null, null, 0,
                null, null, null, "OUTSOURCING", false, false, 0, null);
        Order order = order(0, "L01", DUE, DUE, List.of(outsourcing));
        ScheduleInput input = inputForOrders(List.of(order), List.of(), List.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(1))));
        ScheduledTask task = new ScheduledTask(
                100, "O-1", 0, "外协工序", "mill", null, null,
                NOW.plusDays(1), NOW.plusDays(2), 120, 100, 10,
                0, 10, false, false, false, false, 0, "L01", 0, 10, null, false);

        Report report = ScheduleValidator.validate(input, List.of(task));

        assertThat(report.errorCount()).isZero();
        assertThat(report.warningCount()).isZero();
        assertThat(report.assignedCount()).isEqualTo(1);
    }

    @Test
    void machineAndPersonOvertimeCalendarsAreAppliedSeparately() {
        ScheduleInput base = input(operations(1), List.of(), List.of(),
                List.of(new WorkWindow(NOW, NOW.plusHours(1))));
        ResourceInterval overtime = new ResourceInterval(
                MACHINE, NOW.plusHours(1), NOW.plusHours(2), "设备加班");
        ScheduleInput machineOnly = new ScheduleInput(
                base.now(), base.slotMinutes(), base.horizonDays(), base.machines(), base.people(),
                base.orders(), base.downtime(), base.leave(), base.workWindows(),
                base.allowedGroups(), base.options(), List.of(overtime), List.of());
        ScheduledTask task = task(0, NOW.plusHours(1), NOW.plusHours(2), MACHINE, PERSON);

        Report personOutside = ScheduleValidator.validate(machineOnly, List.of(task));
        assertThat(personOutside.issues().stream()
                .filter(issue -> "OUTSIDE_WORK_WINDOW".equals(issue.code())))
                .extracting(Issue::resourceCode)
                .containsExactly(PERSON);

        ScheduleInput both = new ScheduleInput(
                base.now(), base.slotMinutes(), base.horizonDays(), base.machines(), base.people(),
                base.orders(), base.downtime(), base.leave(), base.workWindows(),
                base.allowedGroups(), base.options(), List.of(overtime),
                List.of(new ResourceInterval(PERSON, NOW.plusHours(1), NOW.plusHours(2), "人员加班")));
        Report valid = ScheduleValidator.validate(both, List.of(task));
        assertThat(valid.errorCount()).isZero();
    }

    @Test
    void lateWarningUsesInternalDueAtRatherThanCustomerDueAt() {
        Order order = order(0, "L01", DUE, NOW.plusHours(2), operations(1));
        ScheduleInput input = inputForOrders(List.of(order), List.of(), List.of(), workingDays());

        Report report = ScheduleValidator.validate(input, List.of(
                task(0, NOW, NOW.plusHours(4), MACHINE, PERSON)));

        assertThat(codes(report)).contains("ORDER_LATE");
        assertThat(report.warningCount()).isEqualTo(1);
    }

    private static Set<String> codes(Report report) {
        return report.issues().stream().map(Issue::code).collect(java.util.stream.Collectors.toSet());
    }

    private static List<Operation> operations(int count) {
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(index -> new Operation(
                        (index + 1) * 10, "工序" + (index + 1), "mill",
                        0, 10, 10, 0, false, false, null, null))
                .toList();
    }

    private static List<WorkWindow> workingDays() {
        return List.of(new WorkWindow(NOW, NOW.plusDays(2)));
    }

    private static ScheduleInput input(
            List<Operation> operations,
            List<ResourceInterval> downtime,
            List<ResourceInterval> leave,
            List<WorkWindow> windows
    ) {
        return inputForOrders(List.of(order(0, "L01", DUE, DUE, operations)), downtime, leave, windows);
    }

    private static ScheduleInput inputForOrders(
            List<Order> orders,
            List<ResourceInterval> downtime,
            List<ResourceInterval> leave,
            List<WorkWindow> windows
    ) {
        Machine machine = new Machine(MACHINE, "测试设备", "mill", "", "medium", List.of("L1"));
        Person qualified = new Person(PERSON, "合格人员", Set.of(MACHINE));
        Person unqualified = new Person(UNQUALIFIED_PERSON, "无资格人员", Set.of());
        return new ScheduleInput(
                NOW, 30, 21, List.of(machine), List.of(qualified, unqualified),
                orders, downtime, leave, windows, Map.of("mill", List.of("mill")));
    }

    private static Order order(
            long lotId,
            String lotNo,
            LocalDateTime customerDueAt,
            LocalDateTime internalDueAt,
            List<Operation> operations
    ) {
        return new Order(
                100, "O-1", "测试零件", "R-1", "L1", customerDueAt,
                NOW.minusDays(1), NOW, "small", true, true, operations,
                lotId, lotNo, internalDueAt, null, "NORMAL", 0);
    }

    private static ScheduledTask task(
            int opIndex,
            LocalDateTime start,
            LocalDateTime end,
            String machineCode,
            String personCode
    ) {
        return taskForLot(0, 0, opIndex, start, end, machineCode, personCode);
    }

    private static ScheduledTask taskForLot(
            long lotId,
            int splitNo,
            int opIndex,
            LocalDateTime start,
            LocalDateTime end,
            String machineCode,
            String personCode
    ) {
        return new ScheduledTask(
                100, "O-1", opIndex, "工序" + (opIndex + 1), "mill",
                machineCode, personCode, start, end, 120, 100, 10,
                0, 10, true, false, false, false, lotId,
                lotId == 0 ? "L01" : "L" + lotId, splitNo, 10, null, false);
    }

    private static ScheduledTask unassignedTask(long lotId, int splitNo, int opIndex) {
        return new ScheduledTask(
                100, "O-1", opIndex, "工序" + (opIndex + 1), "mill",
                null, null, null, null, 0, 100, 10,
                0, 10, false, false, true, false, lotId,
                lotId == 0 ? "L01" : "L" + lotId, splitNo, 0, null, false);
    }
}
