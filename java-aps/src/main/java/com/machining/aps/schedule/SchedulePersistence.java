package com.machining.aps.schedule;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Database rows for scheduling inputs and immutable run snapshots. */
public final class SchedulePersistence {
    private SchedulePersistence() {
    }

    public record ScheduleOrderRow(
            long id,
            String productionNo,
            String productName,
            int qty,
            LocalDateTime dueAt,
            LocalDateTime internalDueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            boolean materialReady,
            boolean programReady,
            String customerLevel,
            String orderType,
            int urgentLevel
    ) {
    }

    public record SchedulableOperationRow(
            long id,
            long orderId,
            long lotId,
            String lotNo,
            int seqNo,
            String operationName,
            String operationGroup,
            double setupMinutes,
            double unitMinutes,
            int plannedQty,
            int completedQty,
            int reworkQty,
            String status,
            boolean locked,
            LocalDateTime actualStartAt,
            String actualEquipmentCode,
            String actualPersonCode,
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
    }

    public record EquipmentConstraintRow(
            String code,
            int precisionLevel,
            int parallelCapacity
    ) {
    }

    public record EfficiencyRow(
            String equipmentCode,
            String operationGroup,
            double efficiency,
            int batchCapacity
    ) {
    }

    public record ShiftRow(int weekday, int startMinute, int endMinute) {
    }

    public record CalendarExceptionRow(
            LocalDate exceptionDate,
            boolean working,
            Integer startMinute,
            Integer endMinute,
            String note
    ) {
    }

    public record SubstitutionRow(String fromGroup, String toGroup, int priority) {
    }

    public record ChangeoverRuleRow(String fromFamily, String toFamily, int changeoverMinutes) {
    }

    public record DowntimeRow(
            long id,
            String equipmentCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason,
            String kind,
            boolean cancelled,
            LocalDateTime createdAt
    ) {
    }

    public record LeaveRow(
            long id,
            String personCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason,
            boolean cancelled,
            LocalDateTime createdAt
    ) {
    }

    public record ResourceWindowRow(
            long id,
            String windowType,
            String resourceType,
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            Long requestId,
            String note
    ) {
    }

    public record ScheduleRunRow(
            long id,
            Long parentRunId,
            String triggerType,
            String status,
            boolean baseline,
            String parametersJson,
            String metricsJson,
            String orderResultsJson,
            String validationJson,
            String note,
            Long createdBy,
            LocalDateTime createdAt,
            LocalDateTime publishedAt
    ) {
    }

    public record TaskLockState(
            long lotOperationId,
            boolean lotLocked,
            boolean orderLocked
    ) {
    }

    public record ScheduleTaskRow(
            long id,
            long runId,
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
    }
}
