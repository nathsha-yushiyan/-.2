package com.machining.aps.schedule;

import com.machining.aps.schedule.ScheduleDtos.MetricsView;
import com.machining.aps.schedule.ScheduleDtos.OrderOutcomeView;
import com.machining.aps.schedule.ScheduleModels.Comparison;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

/** DTOs for transient, what-if scheduling scenarios. */
public final class ScheduleScenarioDtos {
    private ScheduleScenarioDtos() {
    }

    public record ScenarioRequest(
            Long parentRunId,

            @NotEmpty(message = "请至少添加一项试排调整")
            @Size(max = 20, message = "每次最多添加 20 项试排调整")
            List<@jakarta.validation.constraints.NotNull @Valid ScenarioChangeRequest> changes
    ) {
    }

    public record ScenarioChangeRequest(
            @NotBlank(message = "请选择调整类型")
            @Pattern(regexp = "DUE_DATE|URGENT|WORKTIME|EQUIPMENT_DOWN|PERSON_LEAVE"
                    + "|EQUIPMENT_OVERTIME|PERSON_OVERTIME",
                    message = "试排调整类型不正确")
            String type,

            Long orderId,
            Long orderOperationId,
            Integer urgentLevel,
            Double setupMinutes,
            Double unitMinutes,
            LocalDateTime dueAt,
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt
    ) {
    }

    public record ScenarioOptionsView(
            LocalDateTime now,
            int horizonDays,
            String priorityPolicy,
            int freezeDays,
            List<ScenarioOrderOption> orders,
            List<ScenarioResourceOption> equipment,
            List<ScenarioResourceOption> people
    ) {
    }

    public record ScenarioOrderOption(
            long id,
            String orderKey,
            String productName,
            String lineCode,
            LocalDateTime dueAt,
            LocalDateTime internalDueAt,
            int urgentLevel,
            String orderType,
            List<ScenarioOperationOption> operations
    ) {
    }

    public record ScenarioOperationOption(
            long id,
            int seq,
            String name,
            String group,
            double setupMinutes,
            double unitMinutes
    ) {
    }

    public record ScenarioResourceOption(
            String code,
            String name,
            String group
    ) {
    }

    public record ScenarioAppliedChange(
            String type,
            Long orderId,
            String orderKey,
            Long orderOperationId,
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String beforeValue,
            String afterValue,
            String description
    ) {
    }

    public record ScenarioResultView(
            Long parentRunId,
            boolean persisted,
            String priorityPolicy,
            List<ScenarioAppliedChange> appliedChanges,
            List<String> warnings,
            MetricsView before,
            MetricsView after,
            Comparison comparison,
            List<OrderOutcomeView> lateOrders
    ) {
    }
}
