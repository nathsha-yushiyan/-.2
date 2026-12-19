package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleModels.Comparison;
import com.machining.aps.schedule.ScheduleModels.Metrics;
import com.machining.aps.schedule.ScheduleModels.ResourceLoad;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class ScheduleDtos {
    private ScheduleDtos() {
    }

    public record PreviewRequest(
            @Pattern(regexp = "MANUAL|ORDER_CHANGE|URGENT_ORDER|EQUIPMENT_FAILURE|PERSON_LEAVE",
                    message = "排产触发类型不正确")
            String triggerType,

            @Size(max = 512, message = "说明不能超过 512 个字符")
            String note,

            Long parentRunId
    ) {
    }

    public record PublishRequest(Boolean acknowledgeUnassigned) {
    }

    public record TaskLockRequest(
            @NotBlank(message = "请填写锁定或解锁原因")
            @Size(max = 500, message = "原因不能超过 500 个字符")
            String reason,

            @Pattern(regexp = "LOT|ORDER", message = "锁作用域必须为 LOT 或 ORDER")
            String scope
    ) {
    }

    public record TaskLockView(
            long taskId,
            long runId,
            long orderId,
            long orderOperationId,
            long lotId,
            String scope,
            boolean lotLocked,
            boolean orderLocked,
            boolean locked
    ) {
    }

    public record MetricsView(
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
            List<ResourceLoad> bottlenecks
    ) {
        public static MetricsView from(Metrics metrics) {
            return new MetricsView(metrics.total(), metrics.active(), metrics.onTime(),
                    metrics.onTimeRate(), metrics.late(), metrics.due3(), metrics.due7(),
                    metrics.prepAlertCount(), metrics.bottleneckCount(), metrics.altTasks(),
                    metrics.totalTasks(), metrics.totalScheduledMinutes(),
                    metrics.machineLoads(), metrics.peopleLoads(), metrics.bottlenecks());
        }
    }

    public record RunView(
            long id,
            Long parentRunId,
            String triggerType,
            String status,
            boolean baseline,
            String note,
            LocalDateTime createdAt,
            LocalDateTime publishedAt,
            MetricsView metrics,
            boolean scopeFiltered
    ) {
    }

    public record TaskView(
            long id,
            long orderId,
            long orderOperationId,
            int opIndex,
            String orderKey,
            String operationName,
            String operationGroup,
            String equipmentCode,
            String personCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            int standardMinutes,
            int scheduledMinutes,
            int orderQty,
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
        public static TaskView from(SchedulePersistence.ScheduleTaskRow row) {
            return new TaskView(row.id(), row.orderId(), row.orderOperationId(), row.opIndex(),
                    row.orderKey(), row.operationName(), row.operationGroup(),
                    row.equipmentCode(), row.personCode(), row.startAt(), row.endAt(),
                    row.standardMinutes(), row.scheduledMinutes(), row.orderQty(),
                    row.preferred(), row.alternative(), row.unassigned(), row.locked(),
                    row.lotId(), row.lotNo(), row.splitNo(), row.allocatedQty(),
                    row.routeCode(), row.frozen());
        }
    }

    public record OrderOutcomeView(
            long orderId,
            String orderKey,
            String productName,
            LocalDateTime dueAt,
            LocalDateTime internalDueAt,
            LocalDateTime orderDate,
            boolean materialReady,
            boolean programReady,
            int remainingQty,
            LocalDateTime completionAt,
            Long lateMinutes,
            String risk,
            String lineCode,
            String lineSource
    ) {
        public static final String LINE_PLAN_SNAPSHOT = "PLAN_SNAPSHOT";
        public static final String LINE_CURRENT_ORDER = "CURRENT_ORDER";
        public static final String LINE_UNRECORDED = "UNRECORDED";

        public static OrderOutcomeView from(ScheduleModels.OrderResult result) {
            return new OrderOutcomeView(result.orderId(), result.orderKey(),
                    result.order().productName(), result.dueAt(), result.order().effectiveDueAt(),
                    result.order().orderDate(),
                    result.order().materialReady(), result.order().programReady(),
                    result.remainingQty(), result.completionAt(), result.lateMinutes(), result.risk(),
                    result.order().lineCode(), LINE_PLAN_SNAPSHOT);
        }

        public OrderOutcomeView withCurrentOrderLine(String currentLineCode) {
            if (lineCode != null && !lineCode.isBlank()) {
                return lineSource == null || lineSource.isBlank()
                        ? new OrderOutcomeView(orderId, orderKey, productName, dueAt, internalDueAt,
                                orderDate, materialReady, programReady, remainingQty, completionAt,
                                lateMinutes, risk, lineCode, LINE_PLAN_SNAPSHOT)
                        : this;
            }
            String source = currentLineCode == null || currentLineCode.isBlank()
                    ? LINE_UNRECORDED : LINE_CURRENT_ORDER;
            return new OrderOutcomeView(orderId, orderKey, productName, dueAt, internalDueAt,
                    orderDate, materialReady, programReady, remainingQty, completionAt,
                    lateMinutes, risk, currentLineCode, source);
        }
    }

    public record DetailView(
            RunView run,
            List<TaskView> tasks,
            List<OrderOutcomeView> orders,
            Comparison comparison,
            ScheduleValidator.Report validation
    ) {
    }

    public record CompareRequest(long baseRunId, long currentRunId) {
    }

    public record UrgentImpactView(
            long orderId,
            String orderKey,
            int beforeUrgentLevel,
            int requestedUrgentLevel,
            String priorityPolicy,
            boolean urgentLevelApplied,
            int beforeOnTime,
            int afterOnTime,
            int beforeLate,
            int afterLate,
            Comparison comparison
    ) {
    }
}
