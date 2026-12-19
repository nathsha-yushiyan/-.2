package com.machining.aps.schedule;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure scheduling input/output models; no Spring or database dependencies. */
public final class ScheduleModels {
    private ScheduleModels() {
    }

    public record Machine(
            String code,
            String name,
            String group,
            String spec,
            String maxSize,
            List<String> lineCodes,
            int precisionLevel,
            int parallelCapacity,
            Map<String, Double> efficiencyByGroup,
            Map<String, Integer> batchCapacityByGroup
    ) {
        public Machine(String code, String name, String group, String spec, String maxSize,
                       List<String> lineCodes) {
            this(code, name, group, spec, maxSize, lineCodes, 0, 1, Map.of(), Map.of());
        }

        public double efficiency(String operationGroup) {
            return efficiencyByGroup.getOrDefault(operationGroup, 1.0d);
        }

        public int batchCapacity(String operationGroup) {
            return batchCapacityByGroup.getOrDefault(operationGroup, 1);
        }
    }

    public record Person(
            String code,
            String name,
            Set<String> qualifiedEquipmentCodes
    ) {
    }

    public record Operation(
        int seq,
        String name,
        String group,
        double setupMinutes,
        double unitMinutes,
        int plannedQty,
        int completedQty,
        boolean started,
        boolean locked,
        String fixedEquipmentCode,
        String fixedPersonCode,
        String designatedEquipmentCode,
        int minPrecisionLevel,
        String preparationFamily,
        String toolGroup,
        String fixtureGroup,
        String executionMode,
        boolean firstArticleRequired,
        boolean inspectionRequired,
        int waitMinutes,
        BigDecimal outsourcingLeadDays
    ) {
        public Operation(int seq, String name, String group, double setupMinutes,
                         double unitMinutes, int plannedQty, int completedQty, boolean started,
                         boolean locked, String fixedEquipmentCode, String fixedPersonCode) {
            this(seq, name, group, setupMinutes, unitMinutes, plannedQty, completedQty, started,
                    locked, fixedEquipmentCode, fixedPersonCode, null, 0, null, null, null,
                    "INTERNAL", false, false, 0, null);
        }

        public Operation withMinutes(double setup, double unit) {
            return new Operation(seq, name, group, setup, unit, plannedQty, completedQty,
                    started, locked, fixedEquipmentCode, fixedPersonCode,
                    designatedEquipmentCode, minPrecisionLevel, preparationFamily, toolGroup,
                    fixtureGroup, executionMode, firstArticleRequired, inspectionRequired,
                    waitMinutes, outsourcingLeadDays);
        }

        public boolean complete() {
            return completedQty >= plannedQty;
        }

        public boolean outsourced() {
            return "OUTSOURCING".equals(executionMode) || "OUTSOURCE".equals(executionMode);
        }
    }

    public record Order(
            long id,
            String orderKey,
            String productName,
            String routeCode,
            String lineCode,
            LocalDateTime dueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            boolean materialReady,
            boolean programReady,
            List<Operation> operations,
            long lotId,
            String lotNo,
            LocalDateTime internalDueAt,
            String customerLevel,
            String orderType,
            int urgentLevel
    ) {
        public Order(long id, String orderKey, String productName, String routeCode,
                     String lineCode, LocalDateTime dueAt, LocalDateTime orderDate,
                     LocalDateTime readyAt, String sizeCode, boolean materialReady,
                     boolean programReady, List<Operation> operations) {
            this(id, orderKey, productName, routeCode, lineCode, dueAt, orderDate, readyAt,
                    sizeCode, materialReady, programReady, operations, 0, "L01", dueAt,
                    null, "NORMAL", 0);
        }

        public LocalDateTime effectiveDueAt() {
            return internalDueAt == null ? dueAt : internalDueAt;
        }

        public Order withUrgentLevel(int value) {
            return new Order(id, orderKey, productName, routeCode, lineCode, dueAt, orderDate,
                    readyAt, sizeCode, materialReady, programReady, operations, lotId, lotNo,
                    internalDueAt, customerLevel, orderType, value);
        }

        public Order withDueAt(LocalDateTime customerDueAt, LocalDateTime internalDueAt) {
            return new Order(id, orderKey, productName, routeCode, lineCode, customerDueAt,
                    orderDate, readyAt, sizeCode, materialReady, programReady, operations,
                    lotId, lotNo, internalDueAt, customerLevel, orderType, urgentLevel);
        }

        public Order withOperations(List<Operation> value) {
            return new Order(id, orderKey, productName, routeCode, lineCode, dueAt, orderDate,
                    readyAt, sizeCode, materialReady, programReady, value, lotId, lotNo,
                    internalDueAt, customerLevel, orderType, urgentLevel);
        }
    }

    public record ResourceInterval(
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason
    ) {
    }

    public record WorkWindow(
            LocalDateTime startAt,
            LocalDateTime endAt
    ) {
    }

    public record SchedulingOptions(
            String priorityPolicy,
            boolean allowSplit,
            int freezeDays,
            boolean minChangePreference,
            int preparationDays
    ) {
        public static SchedulingOptions defaults() {
            return new SchedulingOptions("DUE_DATE", false, 0, true, 3);
        }
    }

    /** A task from the selected parent run, used for frozen anchors and continuity. */
    public record PreviousTask(
            long orderId,
            long lotId,
            int opIndex,
            int splitNo,
            int allocatedQty,
            String machineCode,
            String personCode,
            LocalDateTime startAt,
            LocalDateTime endAt
    ) {
    }

    public record ScheduleInput(
            LocalDateTime now,
            int slotMinutes,
            int horizonDays,
            List<Machine> machines,
            List<Person> people,
            List<Order> orders,
            List<ResourceInterval> downtime,
            List<ResourceInterval> leave,
            List<WorkWindow> workWindows,
            Map<String, List<String>> allowedGroups,
            SchedulingOptions options,
            List<ResourceInterval> machineOvertime,
            List<ResourceInterval> personOvertime,
            boolean changeoverEnabled,
            Map<String, Integer> changeoverMinutes,
            List<PreviousTask> previousTasks
    ) {
        public ScheduleInput(LocalDateTime now, int slotMinutes, int horizonDays,
                             List<Machine> machines, List<Person> people, List<Order> orders,
                             List<ResourceInterval> downtime, List<ResourceInterval> leave,
                             List<WorkWindow> workWindows, Map<String, List<String>> allowedGroups,
                             SchedulingOptions options,
                             List<ResourceInterval> machineOvertime,
                             List<ResourceInterval> personOvertime,
                             boolean changeoverEnabled,
                             Map<String, Integer> changeoverMinutes) {
            this(now, slotMinutes, horizonDays, machines, people, orders, downtime, leave,
                    workWindows, allowedGroups, options, machineOvertime, personOvertime,
                    changeoverEnabled, changeoverMinutes, List.of());
        }

        public ScheduleInput(LocalDateTime now, int slotMinutes, int horizonDays,
                             List<Machine> machines, List<Person> people, List<Order> orders,
                             List<ResourceInterval> downtime, List<ResourceInterval> leave,
                             List<WorkWindow> workWindows, Map<String, List<String>> allowedGroups,
                             SchedulingOptions options,
                             List<ResourceInterval> machineOvertime,
                             List<ResourceInterval> personOvertime) {
            this(now, slotMinutes, horizonDays, machines, people, orders, downtime, leave,
                    workWindows, allowedGroups, options, machineOvertime, personOvertime,
                    false, Map.of());
        }

        public ScheduleInput(LocalDateTime now, int slotMinutes, int horizonDays,
                             List<Machine> machines, List<Person> people, List<Order> orders,
                             List<ResourceInterval> downtime, List<ResourceInterval> leave,
                             List<WorkWindow> workWindows, Map<String, List<String>> allowedGroups,
                             SchedulingOptions options) {
            this(now, slotMinutes, horizonDays, machines, people, orders, downtime, leave,
                    workWindows, allowedGroups, options, List.of(), List.of(), false, Map.of());
        }

        public ScheduleInput(LocalDateTime now, int slotMinutes, int horizonDays,
                             List<Machine> machines, List<Person> people, List<Order> orders,
                             List<ResourceInterval> downtime, List<ResourceInterval> leave,
                             List<WorkWindow> workWindows, Map<String, List<String>> allowedGroups) {
            this(now, slotMinutes, horizonDays, machines, people, orders, downtime, leave,
                    workWindows, allowedGroups, SchedulingOptions.defaults(), List.of(), List.of(),
                    false, Map.of());
        }

        public ScheduleInput withOrders(List<Order> value) {
            return new ScheduleInput(now, slotMinutes, horizonDays, machines, people, value,
                    downtime, leave, workWindows, allowedGroups, options,
                    machineOvertime, personOvertime, changeoverEnabled, changeoverMinutes,
                    previousTasks);
        }

        public ScheduleInput withPreviousTasks(List<PreviousTask> value) {
            return new ScheduleInput(now, slotMinutes, horizonDays, machines, people, orders,
                    downtime, leave, workWindows, allowedGroups, options,
                    machineOvertime, personOvertime, changeoverEnabled, changeoverMinutes,
                    value);
        }

        public ScheduleInput withResourceIntervals(
                List<ResourceInterval> downtimeValue,
                List<ResourceInterval> leaveValue,
                List<ResourceInterval> machineOvertimeValue,
                List<ResourceInterval> personOvertimeValue) {
            return new ScheduleInput(now, slotMinutes, horizonDays, machines, people, orders,
                    downtimeValue, leaveValue, workWindows, allowedGroups, options,
                    machineOvertimeValue, personOvertimeValue, changeoverEnabled,
                    changeoverMinutes, previousTasks);
        }
    }

    public record ScheduledTask(
            long orderId,
            String orderKey,
            int opIndex,
            String name,
            String group,
            String machineCode,
            String personCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            int durationMinutes,
            int standardDurationMinutes,
            int qty,
            double setupMinutes,
            double unitMinutes,
            boolean preferred,
            boolean alternative,
            boolean unassigned,
            boolean locked,
            long lotId,
            String lotNo,
            int splitNo,
            int allocatedQty,
            String routeCode,
            boolean frozen
    ) {
        public ScheduledTask(long orderId, String orderKey, int opIndex, String name,
                             String group, String machineCode, String personCode,
                             LocalDateTime startAt, LocalDateTime endAt, int durationMinutes,
                             int standardDurationMinutes, int qty, double setupMinutes,
                             double unitMinutes, boolean preferred, boolean alternative,
                             boolean unassigned, boolean locked) {
            this(orderId, orderKey, opIndex, name, group, machineCode, personCode, startAt,
                    endAt, durationMinutes, standardDurationMinutes, qty, setupMinutes,
                    unitMinutes, preferred, alternative, unassigned, locked, 0, "L01", 0,
                    qty, null, false);
        }
    }

    public record OrderResult(
            Order order,
            int remainingQty,
            LocalDateTime completionAt,
            Long lateMinutes,
            String risk,
            List<ScheduledTask> tasks
    ) {
        public String orderKey() {
            return order.orderKey();
        }

        public long orderId() {
            return order.id();
        }

        public LocalDateTime dueAt() {
            return order.dueAt();
        }
    }

    public record ResourceLoad(
            String code,
            String name,
            String group,
            int capacityMinutes,
            long scheduledMinutes,
            double utilization
    ) {
    }

    public record Metrics(
            int total,
            int active,
            int onTime,
            double onTimeRate,
            int late,
            int due3,
            int due7,
            int prepAlertCount,
            int bottleneckCount,
            int altTasks,
            int totalTasks,
            long totalScheduledMinutes,
            List<ResourceLoad> machineLoads,
            List<ResourceLoad> peopleLoads,
            List<ResourceLoad> bottlenecks,
            List<OrderResult> prepAlerts
    ) {
    }

    public record ScheduleResult(
            List<ScheduledTask> tasks,
            List<OrderResult> orderResults,
            List<ResourceLoad> machineLoads,
            List<ResourceLoad> peopleLoads,
            Metrics metrics
    ) {
    }

    public record OrderImpact(
            long orderId,
            String orderKey,
            LocalDateTime beforeCompletionAt,
            LocalDateTime afterCompletionAt,
            Long deltaMinutes,
            long beforeLateMinutes,
            long afterLateMinutes
    ) {
    }

    public record Comparison(
            int changed,
            int machineChanges,
            int startChanges,
            int personChanges,
            List<OrderImpact> impacts,
            int frozenConflicts,
            boolean scopeFiltered
    ) {
        public Comparison(int changed, int machineChanges, int startChanges,
                          int personChanges, List<OrderImpact> impacts, int frozenConflicts) {
            this(changed, machineChanges, startChanges, personChanges, impacts, frozenConflicts, false);
        }

        public Comparison(int changed, int machineChanges, int startChanges,
                          List<OrderImpact> impacts, int frozenConflicts) {
            this(changed, machineChanges, startChanges, 0, impacts, frozenConflicts, false);
        }

        public Comparison(int changed, int machineChanges, int startChanges,
                          List<OrderImpact> impacts) {
            this(changed, machineChanges, startChanges, 0, impacts, 0, false);
        }
    }
}
