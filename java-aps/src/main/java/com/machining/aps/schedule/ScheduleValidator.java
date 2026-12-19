package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import com.machining.aps.schedule.ScheduleModels.WorkWindow;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Independent hard-constraint and completeness checks for a generated plan.
 *
 * <p>The scheduler avoids these conflicts while building a plan. This class deliberately
 * inspects the resulting tasks again so regressions, bad persisted snapshots and manual
 * data changes are reported in Chinese instead of being silently treated as valid.</p>
 */
public final class ScheduleValidator {
    public static final String ERROR = "ERROR";
    public static final String WARNING = "WARNING";

    private static final List<String> SIZE_ORDER = List.of("small", "medium", "long");

    private ScheduleValidator() {
    }

    public record Issue(
            String severity,
            String category,
            String code,
            long orderId,
            String orderKey,
            int opIndex,
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String message
    ) {
    }

    public record Report(
            int errorCount,
            int warningCount,
            int taskCount,
            int assignedCount,
            List<Issue> issues
    ) {
    }

    private record OrderKey(long orderId, long lotId) {
    }

    private record OperationKey(long orderId, long lotId, int opIndex) {
    }

    private record TaskKey(long orderId, long lotId, int opIndex, int splitNo) {
    }

    public static Report validate(ScheduleInput input, List<ScheduledTask> tasks) {
        List<Issue> issues = new ArrayList<>();
        Map<String, Machine> machines = new LinkedHashMap<>();
        Map<String, Person> people = new LinkedHashMap<>();
        Map<OrderKey, Order> orders = new LinkedHashMap<>();
        Map<OperationKey, Operation> operations = new LinkedHashMap<>();
        Map<OperationKey, List<ScheduledTask>> tasksByOperation = new LinkedHashMap<>();
        Set<TaskKey> uniqueTasks = new HashSet<>();
        Set<Long> lateOrdersReported = new HashSet<>();

        for (Machine machine : input.machines()) {
            machines.put(machine.code(), machine);
        }
        for (Person person : input.people()) {
            people.put(person.code(), person);
        }
        for (Order order : input.orders()) {
            orders.put(new OrderKey(order.id(), order.lotId()), order);
            for (int index = 0; index < order.operations().size(); index++) {
                operations.put(new OperationKey(order.id(), order.lotId(), index),
                        order.operations().get(index));
            }
        }
        for (ScheduledTask task : tasks) {
            OperationKey operationKey = operationKey(task);
            TaskKey taskKey = taskKey(task);
            if (!uniqueTasks.add(taskKey)) {
                add(issues, ERROR, "工序", "DUPLICATE_TASK", task, null,
                        "同一订单、批次、工序和拆分段在排产结果中重复出现");
            }
            tasksByOperation.computeIfAbsent(operationKey, ignored -> new ArrayList<>()).add(task);
        }

        for (Order order : input.orders()) {
            validateOrder(order, tasksByOperation, lateOrdersReported, issues);
        }

        Map<String, SlotCalendar> machineCalendars = new LinkedHashMap<>();
        Map<String, SlotCalendar> personCalendars = new LinkedHashMap<>();
        int assignedCount = 0;
        for (ScheduledTask task : tasks) {
            Operation operation = operations.get(operationKey(task));
            boolean outsourced = operation != null && operation.outsourced();
            if (isAssigned(task, outsourced)) {
                assignedCount++;
            }
            validateTask(task, input, orders, operations, machines, people,
                    machineCalendars, personCalendars, issues);
        }

        validateOverlaps(tasks, true, issues);
        validateOverlaps(tasks, false, issues);

        issues.sort(Comparator
                .comparingInt((Issue issue) -> ERROR.equals(issue.severity()) ? 0 : 1)
                .thenComparingLong(Issue::orderId)
                .thenComparingInt(Issue::opIndex)
                .thenComparing(Issue::code));
        int errors = (int) issues.stream().filter(issue -> ERROR.equals(issue.severity())).count();
        int warnings = issues.size() - errors;
        return new Report(errors, warnings, tasks.size(), assignedCount, List.copyOf(issues));
    }

    private static void validateOrder(
            Order order,
            Map<OperationKey, List<ScheduledTask>> tasksByOperation,
            Set<Long> lateOrdersReported,
            List<Issue> issues
    ) {
        LocalDateTime previousEnd = null;
        boolean previousUnassigned = false;
        boolean hasActiveOperation = false;
        boolean completePlan = true;
        LocalDateTime latestEnd = null;

        for (int index = 0; index < order.operations().size(); index++) {
            Operation operation = order.operations().get(index);
            if (operation.complete()) {
                previousEnd = null;
                previousUnassigned = false;
                continue;
            }
            hasActiveOperation = true;
            OperationKey key = new OperationKey(order.id(), order.lotId(), index);
            List<ScheduledTask> operationTasks = tasksByOperation.get(key);
            if (operationTasks == null || operationTasks.isEmpty()) {
                completePlan = false;
                previousEnd = null;
                previousUnassigned = true;
                add(issues, ERROR, "工序", "MISSING_OPERATION", order, index, null,
                        "工序遗漏：订单批次存在未完成工序，但排产结果没有对应任务");
                continue;
            }

            List<ScheduledTask> scheduled = operationTasks.stream()
                    .filter(task -> hasTimeRange(task))
                    .toList();
            if (scheduled.isEmpty()) {
                completePlan = false;
                previousEnd = null;
                previousUnassigned = true;
                continue;
            }
            if (previousUnassigned) {
                for (ScheduledTask task : scheduled) {
                    add(issues, ERROR, "工序", "PREDECESSOR_NOT_SCHEDULED", task, null,
                            "前道工序缺失或未排出，后道工序却已有开始时间");
                }
            }
            LocalDateTime operationEnd = null;
            for (ScheduledTask task : scheduled) {
                if (previousEnd != null && task.startAt() != null
                        && task.startAt().isBefore(previousEnd)) {
                    add(issues, ERROR, "工序", "OPERATION_ORDER", task, null,
                            "工序顺序冲突：本道工序开始于前道工序全部拆分段完成之前");
                }
                if (task.endAt() != null) {
                    if (operationEnd == null || task.endAt().isAfter(operationEnd)) {
                        operationEnd = task.endAt();
                    }
                    if (latestEnd == null || task.endAt().isAfter(latestEnd)) {
                        latestEnd = task.endAt();
                    }
                }
            }
            previousEnd = operationEnd;
            // A missing split has no completion time. A successor cannot be treated as
            // ready merely because every other split was scheduled.
            previousUnassigned = scheduled.size() < operationTasks.size();
        }

        LocalDateTime dueAt = order.effectiveDueAt();
        if (hasActiveOperation && completePlan && latestEnd != null && dueAt != null
                && latestEnd.isAfter(dueAt) && lateOrdersReported.add(order.id())) {
            long lateMinutes = Math.max(0, Duration.between(dueAt, latestEnd).toMinutes());
            add(issues, WARNING, "交期", "ORDER_LATE", order, -1, null,
                    "订单预计晚于内部要求交期约 " + lateMinutes + " 分钟；不同生产批次不重复提示");
        }
    }

    private static void validateTask(
            ScheduledTask task,
            ScheduleInput input,
            Map<OrderKey, Order> orders,
            Map<OperationKey, Operation> operations,
            Map<String, Machine> machines,
            Map<String, Person> people,
            Map<String, SlotCalendar> machineCalendars,
            Map<String, SlotCalendar> personCalendars,
            List<Issue> issues
    ) {
        OperationKey operationKey = operationKey(task);
        Operation operation = operations.get(operationKey);
        if (operation == null) {
            add(issues, ERROR, "工序", "UNKNOWN_OPERATION", task, null,
                    "排产任务对应的订单批次工序不存在于当前订单快照");
            return;
        }
        boolean outsourced = operation.outsourced();
        if (task.startAt() == null || task.endAt() == null
                || (!outsourced && (task.machineCode() == null || task.personCode() == null))) {
            boolean completelyUnassigned = task.unassigned()
                    && task.startAt() == null && task.endAt() == null
                    && (outsourced || (task.machineCode() == null && task.personCode() == null));
            if (completelyUnassigned) {
                add(issues, WARNING, "工序", "UNASSIGNED", task, null,
                        outsourced
                                ? "外协工序未排出：当前提前期或时间窗口内没有可用安排"
                                : "工序未排出：当前班次、设备/人员资格或时间窗口内没有可用空档");
            } else {
                add(issues, ERROR, "时间", "INCOMPLETE_ASSIGNMENT", task, null,
                        outsourced
                                ? "外协任务缺少开始或结束时间"
                                : "任务只包含部分排产字段，缺少设备、人员、开始时间或结束时间");
            }
            return;
        }
        if (!task.endAt().isAfter(task.startAt())) {
            add(issues, ERROR, "时间", "INVALID_TIME_RANGE", task, null,
                    "任务结束时间必须晚于开始时间");
            return;
        }
        if (outsourced) {
            // 外协提前期不占用内部设备、人员或厂内班次。
            return;
        }

        Order order = orders.get(new OrderKey(task.orderId(), task.lotId()));
        Machine machine = machines.get(task.machineCode());
        Person person = people.get(task.personCode());
        if (machine == null) {
            add(issues, ERROR, "设备", "UNKNOWN_MACHINE", task, task.machineCode(),
                    "任务使用了设备清单中不存在的设备");
        } else {
            List<String> allowedGroups = input.allowedGroups()
                    .getOrDefault(operation.group(), List.of(operation.group()));
            if (!allowedGroups.contains(machine.group())) {
                add(issues, ERROR, "设备", "GROUP_NOT_ALLOWED", task, machine.code(),
                        "设备组 " + machine.group() + " 不在工序 " + operation.group() + " 的允许替代范围内");
            }
            if (!"qc".equals(machine.group()) && order != null
                    && order.lineCode() != null
                    && !machine.lineCodes().contains(order.lineCode())) {
                add(issues, ERROR, "设备", "LINE_NOT_ALLOWED", task, machine.code(),
                        "设备不属于订单所在产线 " + order.lineCode());
            }
            if (order != null && sizeRank(machine.maxSize()) < sizeRank(order.sizeCode())) {
                add(issues, ERROR, "设备", "SIZE_EXCEEDED", task, machine.code(),
                        "设备行程/尺寸能力小于订单要求");
            }
            for (ResourceInterval downtime : input.downtime()) {
                if (machine.code().equals(downtime.resourceCode())
                        && overlaps(task.startAt(), task.endAt(), downtime.startAt(), downtime.endAt())) {
                    add(issues, ERROR, "设备", "MACHINE_DOWNTIME", task, machine.code(),
                            "任务落入设备停机/故障区间：" + nullToEmpty(downtime.reason()));
                }
            }
            SlotCalendar calendar = machineCalendars.computeIfAbsent(machine.code(),
                    code -> resourceCalendar(input.workWindows(), input.machineOvertime(),
                            code, input.slotMinutes()));
            if (!insideWorkWindows(calendar, input.slotMinutes(), task.startAt(), task.endAt())) {
                add(issues, ERROR, "时间", "OUTSIDE_WORK_WINDOW", task, machine.code(),
                        "任务超出该设备的班次/加班窗口，或跨过了非工作时段");
            }
        }

        if (person == null) {
            add(issues, ERROR, "人员", "UNKNOWN_PERSON", task, task.personCode(),
                    "任务使用了人员清单中不存在的人员");
        } else {
            if (machine != null && !person.qualifiedEquipmentCodes().contains(machine.code())) {
                add(issues, ERROR, "人员", "PERSON_NOT_QUALIFIED", task, person.code(),
                        "人员 " + person.code() + " 不具备设备 " + machine.code() + " 的操作资格");
            }
            for (ResourceInterval leave : input.leave()) {
                if (person.code().equals(leave.resourceCode())
                        && overlaps(task.startAt(), task.endAt(), leave.startAt(), leave.endAt())) {
                    add(issues, ERROR, "人员", "PERSON_LEAVE", task, person.code(),
                            "任务落入人员请假/不可用区间：" + nullToEmpty(leave.reason()));
                }
            }
            SlotCalendar calendar = personCalendars.computeIfAbsent(person.code(),
                    code -> resourceCalendar(input.workWindows(), input.personOvertime(),
                            code, input.slotMinutes()));
            if (!insideWorkWindows(calendar, input.slotMinutes(), task.startAt(), task.endAt())) {
                add(issues, ERROR, "时间", "OUTSIDE_WORK_WINDOW", task, person.code(),
                        "任务超出该人员的班次/加班窗口，或跨过了非工作时段");
            }
        }
    }

    private static void validateOverlaps(
            List<ScheduledTask> tasks,
            boolean equipment,
            List<Issue> issues
    ) {
        Map<String, List<ScheduledTask>> byResource = new LinkedHashMap<>();
        for (ScheduledTask task : tasks) {
            if (!isAssigned(task, false)) {
                continue;
            }
            String code = equipment ? task.machineCode() : task.personCode();
            if (code == null) {
                continue;
            }
            byResource.computeIfAbsent(code, ignored -> new ArrayList<>()).add(task);
        }

        for (Map.Entry<String, List<ScheduledTask>> entry : byResource.entrySet()) {
            List<ScheduledTask> resourceTasks = entry.getValue();
            resourceTasks.sort(Comparator.comparing(ScheduledTask::startAt)
                    .thenComparing(ScheduledTask::endAt));
            for (int i = 0; i < resourceTasks.size(); i++) {
                ScheduledTask a = resourceTasks.get(i);
                for (int j = i + 1; j < resourceTasks.size(); j++) {
                    ScheduledTask b = resourceTasks.get(j);
                    if (!b.startAt().isBefore(a.endAt())) {
                        break;
                    }
                    if (a.startAt().isBefore(b.endAt()) && b.startAt().isBefore(a.endAt())) {
                        String category = equipment ? "设备" : "人员";
                        String code = equipment ? "EQUIPMENT_OVERLAP" : "PERSON_OVERLAP";
                        add(issues, ERROR, category, code, b, entry.getKey(),
                                category + " " + entry.getKey() + " 上两个任务时间重叠："
                                        + a.orderKey() + " 第 " + (a.opIndex() + 1) + " 道与 "
                                        + b.orderKey() + " 第 " + (b.opIndex() + 1) + " 道");
                    }
                }
            }
        }
    }

    private static SlotCalendar resourceCalendar(
            List<WorkWindow> baseWindows,
            List<ResourceInterval> overtime,
            String resourceCode,
            int slotMinutes
    ) {
        List<WorkWindow> windows = new ArrayList<>(baseWindows);
        for (ResourceInterval interval : overtime) {
            if (resourceCode.equals(interval.resourceCode())) {
                windows.add(new WorkWindow(interval.startAt(), interval.endAt()));
            }
        }
        return SlotCalendar.build(windows, slotMinutes);
    }

    private static boolean insideWorkWindows(
            SlotCalendar calendar,
            int slotMinutes,
            LocalDateTime start,
            LocalDateTime end
    ) {
        long startMinute = Scheduler.minute(start);
        long endMinute = Scheduler.minute(end);
        int startIndex = SlotCalendar.lowerBound(calendar.times, startMinute);
        long duration = Math.max(1, endMinute - startMinute);
        int slotCount = Math.max(1, (int) Math.ceil(duration / (double) slotMinutes));
        if (startIndex >= calendar.times.length
                || calendar.times[startIndex] != startMinute
                || startIndex + slotCount > calendar.times.length) {
            return false;
        }
        for (int offset = 0; offset < slotCount; offset++) {
            if (calendar.times[startIndex + offset] != startMinute + (long) offset * slotMinutes) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAssigned(ScheduledTask task, boolean outsourced) {
        return hasTimeRange(task)
                && (outsourced || (task.machineCode() != null && task.personCode() != null));
    }

    private static boolean hasTimeRange(ScheduledTask task) {
        return task.startAt() != null && task.endAt() != null;
    }

    private static boolean overlaps(
            LocalDateTime aStart,
            LocalDateTime aEnd,
            LocalDateTime bStart,
            LocalDateTime bEnd
    ) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    private static int sizeRank(String size) {
        int index = SIZE_ORDER.indexOf(size);
        return index < 0 ? 1 : index + 1;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static OperationKey operationKey(ScheduledTask task) {
        return new OperationKey(task.orderId(), task.lotId(), task.opIndex());
    }

    private static TaskKey taskKey(ScheduledTask task) {
        return new TaskKey(task.orderId(), task.lotId(), task.opIndex(), task.splitNo());
    }

    private static void add(
            List<Issue> issues,
            String severity,
            String category,
            String code,
            ScheduledTask task,
            String resourceCode,
            String message
    ) {
        add(issues, severity, category, code, task.orderId(), task.orderKey(), task.opIndex(),
                resourceCode, task.startAt(), task.endAt(), message);
    }

    private static void add(
            List<Issue> issues,
            String severity,
            String category,
            String code,
            Order order,
            int opIndex,
            String resourceCode,
            String message
    ) {
        add(issues, severity, category, code, order.id(), order.orderKey(), opIndex,
                resourceCode, null, null, message);
    }

    private static void add(
            List<Issue> issues,
            String severity,
            String category,
            String code,
            long orderId,
            String orderKey,
            int opIndex,
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String message
    ) {
        issues.add(new Issue(severity, category, code, orderId, orderKey, opIndex,
                resourceCode, startAt, endAt, message));
    }
}
