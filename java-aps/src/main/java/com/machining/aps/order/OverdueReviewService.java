package com.machining.aps.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.audit.AuditService;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.master.ProductionLinePolicy;
import com.machining.aps.order.OrderDtos.OperationView;
import com.machining.aps.order.OrderDtos.SummaryRow;
import com.machining.aps.order.OverdueDtos.PublishedPlanFacts;
import com.machining.aps.order.OverdueDtos.ReviewHistory;
import com.machining.aps.order.OverdueDtos.ReviewRequest;
import com.machining.aps.order.OverdueDtos.ReviewView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class OverdueReviewService {
    private static final Map<String, String> DECISION_LABELS = Map.ofEntries(
            Map.entry("CONTINUE_REPLAN", "继续生产并重排"),
            Map.entry("FINISH_REPORTING", "已加工/待报工，先补齐清尾"),
            Map.entry("RESOLVE_READINESS", "先处理物料、程序或检验"),
            Map.entry("REQUEST_DUE_CHANGE", "客户沟通后发起延期审批"),
            Map.entry("CAPACITY_ACTION", "协调产能、替代线、加班或外协"),
            Map.entry("CUSTOMER_CANCEL", "客户确认取消，另行执行取消"),
            Map.entry("FOLLOW_UP", "已核查，待进一步跟进")
    );
    private static final Set<String> CLOSED_STATUSES = Set.of("COMPLETED", "CANCELLED");

    private final OrderMapper orderMapper;
    private final OverdueReviewMapper reviewMapper;
    private final ProductionLinePolicy linePolicy;
    private final BusinessClock clock;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public OverdueReviewService(OrderMapper orderMapper,
                                OverdueReviewMapper reviewMapper,
                                ProductionLinePolicy linePolicy,
                                BusinessClock clock,
                                AuditService auditService,
                                ObjectMapper objectMapper) {
        this.orderMapper = orderMapper;
        this.reviewMapper = reviewMapper;
        this.linePolicy = linePolicy;
        this.clock = clock;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public ReviewView view(long orderId) {
        Facts facts = loadFacts(orderId);
        return toView(facts, reviewMapper.selectHistory(orderId));
    }

    @Transactional
    public ReviewView record(long orderId, ReviewRequest request) {
        Facts facts = loadFacts(orderId);
        if (CLOSED_STATUSES.contains(facts.summary().status())) {
            throw ApiException.conflict("ORDER_CLOSED", "已完成或已取消订单不再记录逾期核查");
        }
        String decision = request.decision().trim().toUpperCase();
        if (!DECISION_LABELS.containsKey(decision)) {
            throw ApiException.badRequest("请选择有效的核查结论");
        }
        String note = request.note().trim();
        if (note.isEmpty()) {
            throw ApiException.badRequest("请填写核查说明");
        }
        ReviewView snapshot = toView(facts, List.of());
        String factsJson;
        try {
            factsJson = objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("无法保存逾期核查事实快照", ex);
        }
        LocalDateTime now = clock.now();
        int inserted = reviewMapper.insertReview(orderId, decision, note, factsJson,
                com.machining.aps.auth.CurrentUser.idOrNull(), now);
        if (inserted != 1) {
            throw new IllegalStateException("逾期核查记录写入失败");
        }
        auditService.record("ORDER_OVERDUE_REVIEWED", "SALES_ORDER", orderId,
                Map.of("decision", decision, "note", note));
        return toView(facts, reviewMapper.selectHistory(orderId));
    }

    private Facts loadFacts(long orderId) {
        SummaryRow summary = orderMapper.selectSummaryById(orderId);
        if (summary == null) {
            throw ApiException.notFound("订单不存在");
        }
        linePolicy.requireAccessibleLine(summary.lineCode());
        OrderPersistence.SalesOrder header = orderMapper.selectById(orderId);
        if (header == null) {
            throw ApiException.notFound("订单不存在");
        }
        List<OperationView> operations = orderMapper.selectOperationViews(orderId);
        OverdueReviewMapper.PublishedPlanRow plan =
                reviewMapper.selectLatestPublishedForOrder(orderId);
        long pendingDueChanges = reviewMapper.countPendingDueChanges(orderId);
        return new Facts(summary, header, operations, plan, pendingDueChanges);
    }

    private ReviewView toView(Facts facts, List<OverdueReviewMapper.ReviewHistoryRow> historyRows) {
        SummaryRow summary = facts.summary();
        OrderPersistence.SalesOrder header = facts.header();
        LocalDateTime now = clock.now();
        int buffer = header.shippingBufferMinutes() == null
                ? 0 : header.shippingBufferMinutes();
        LocalDateTime internalDueAt = header.internalDueAt() == null
                ? header.dueAt() : header.internalDueAt();
        boolean active = !CLOSED_STATUSES.contains(summary.status());
        boolean overdue = active && header.dueAt().isBefore(now);
        PublishedPlanFacts plan = facts.publishedPlan() == null ? null
                : new PublishedPlanFacts(
                        facts.publishedPlan().runId(),
                        facts.publishedPlan().publishedAt(),
                        facts.publishedPlan().taskCount(),
                        facts.publishedPlan().unassignedCount(),
                        facts.publishedPlan().lockedCount(),
                        facts.publishedPlan().frozenCount(),
                        facts.publishedPlan().lastEndAt());
        Suggestion suggestion = suggest(summary, internalDueAt, plan,
                facts.pendingDueChanges());
        List<ReviewHistory> history = historyRows.stream().map(row -> new ReviewHistory(
                row.id(), row.decision(),
                DECISION_LABELS.getOrDefault(row.decision(), row.decision()),
                row.note(), parseJson(row.factsJson()), row.reviewerId(),
                row.reviewerName(), row.createdAt())).toList();
        return new ReviewView(
                summary.id(), summary.productionNo(), summary.customerOrderNo(),
                summary.productName(), summary.lineCode(), summary.lineName(),
                summary.status(), summary.version(), overdue,
                header.dueAt(), internalDueAt, buffer, header.plannedDueAt(),
                summary.qty(), summary.completedQty(), summary.materialReady(),
                summary.programReady(), plan, facts.pendingDueChanges(),
                suggestion.code(), suggestion.text(), facts.operations(), history);
    }

    private Suggestion suggest(SummaryRow order, LocalDateTime internalDueAt,
                               PublishedPlanFacts plan, long pendingDueChanges) {
        if ("CANCELLED".equals(order.status())) {
            return new Suggestion("CANCELLED", "订单已取消；历史报工和计划版本保留，不能继续报工。");
        }
        if ("COMPLETED".equals(order.status())) {
            return new Suggestion("COMPLETED", "订单已完成；请核对入库、交付和实际完工时间，不再按逾期未完成订单处理。");
        }
        if (order.qty() > 0 && order.completedQty() >= order.qty()) {
            return new Suggestion("FINISH_REPORTING",
                    "末道工序完成数已达到订单数量。先核对是否还有未报工、未检验或未入库事项，再完成订单收尾；不要删除计划。");
        }
        if (pendingDueChanges > 0) {
            return new Suggestion("WAIT_DUE_CHANGE",
                    "该订单已有待审批的交期变更申请，请勿重复发起。审批只更新交期，不会自动重排或覆盖已发布计划。");
        }
        if (!order.materialReady() || !order.programReady()) {
            return new Suggestion("RESOLVE_READINESS",
                    "物料或程序仍未齐套。先核实到位时间、责任人和可开工工序；齐套问题解决后再重排，不能靠删除逾期任务解决。");
        }
        if (plan == null || plan.taskCount() == 0 || plan.unassignedCount() > 0) {
            return new Suggestion("CONTINUE_REPLAN",
                    "最近已发布版本中没有该订单的完整任务记录，或仍有未排任务。先核查设备、人员、路线和产能，再试排；已开工、锁定和冻结任务不会被普通重排静默覆盖。");
        }
        if (plan.lastEndAt() != null && plan.lastEndAt().isAfter(internalDueAt)) {
            return new Suggestion("CAPACITY_ACTION",
                    "最近已发布版本中该订单最晚任务结束于 " + plan.lastEndAt()
                            + "，晚于内部截止 " + internalDueAt
                            + "。该时间只代表旧发布版本，不代表最新试排结果；请重排核对，并同步与客户确认是否需要延期。");
        }
        return new Suggestion("CONTINUE_REPLAN",
                "订单尚未关闭。请核对实际进度、未排数量、锁定/冻结任务和齐套情况后继续生产或重新排产；若新预计完工仍晚于客户交期，再协商延期。只有客户明确确认且核对在制后才考虑取消。");
    }

    private JsonNode parseJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("逾期核查事实快照无法读取", ex);
        }
    }

    private record Facts(
            SummaryRow summary,
            OrderPersistence.SalesOrder header,
            List<OperationView> operations,
            OverdueReviewMapper.PublishedPlanRow publishedPlan,
            long pendingDueChanges
    ) {
    }

    private record Suggestion(String code, String text) {
    }
}
