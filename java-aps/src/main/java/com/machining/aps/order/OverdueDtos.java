package com.machining.aps.order;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

/** 逾期核查只保存人工结论和事实快照，不自动改期、取消或删除排产版本。 */
public final class OverdueDtos {
    private OverdueDtos() {
    }

    public record PublishedPlanFacts(
            Long runId,
            LocalDateTime publishedAt,
            long taskCount,
            long unassignedCount,
            long lockedCount,
            long frozenCount,
            LocalDateTime lastEndAt
    ) {
    }

    public record ReviewHistory(
            long id,
            String decision,
            String decisionLabel,
            String note,
            JsonNode facts,
            Long reviewerId,
            String reviewerName,
            LocalDateTime createdAt
    ) {
    }

    public record ReviewView(
            long orderId,
            String productionNo,
            String customerOrderNo,
            String productName,
            String lineCode,
            String lineName,
            String status,
            int version,
            boolean overdue,
            LocalDateTime customerDueAt,
            LocalDateTime internalDueAt,
            int shippingBufferMinutes,
            LocalDateTime plannedDueAt,
            int qty,
            int completedQty,
            boolean materialReady,
            boolean programReady,
            PublishedPlanFacts publishedPlan,
            long pendingDueChangeRequests,
            String suggestedAction,
            String suggestion,
            List<OrderDtos.OperationView> operations,
            List<ReviewHistory> history
    ) {
    }

    public record ReviewRequest(
            @NotBlank(message = "请选择核查结论")
            @Size(max = 40, message = "核查结论编码过长")
            String decision,

            @NotBlank(message = "请填写核查说明、客户沟通结果或后续责任人")
            @Size(max = 1000, message = "核查说明不能超过 1000 个字符")
            String note
    ) {
    }
}
