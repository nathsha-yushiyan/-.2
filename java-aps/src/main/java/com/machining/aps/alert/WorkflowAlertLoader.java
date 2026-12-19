package com.machining.aps.alert;

import static com.machining.aps.alert.AlertTexts.agoLabel;
import static com.machining.aps.alert.AlertTexts.isBlank;
import static com.machining.aps.alert.AlertTexts.longValue;
import static com.machining.aps.alert.AlertTexts.nonEmpty;
import static com.machining.aps.alert.AlertTexts.stringValue;
import static com.machining.aps.alert.AlertTexts.truncate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.alert.AlertMapper.LineRow;
import com.machining.aps.alert.AlertMapper.WorkflowRow;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.workflow.WorkflowService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 业务审批待办预警（workflow）：急单、加班、工时调整、交期变更等待审批申请。
 * 加班申请按设备/班组/人员解析产线归属；其余申请按订单当前产线过滤，
 * 不能继续使用申请创建时写入 payload 的旧产线快照。
 */
@Component
class WorkflowAlertLoader {

    private static final Map<String, String> WORKFLOW_LABELS = Map.of(
            "URGENT", "急单申请",
            "OVERTIME", "加班申请",
            "WORKTIME", "工时调整申请",
            "DUE_CHANGE", "交期变更申请");

    private final AlertMapper mapper;
    private final ObjectMapper objectMapper;
    private final WorkflowService workflowService;

    WorkflowAlertLoader(AlertMapper mapper, ObjectMapper objectMapper,
                        WorkflowService workflowService) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.workflowService = workflowService;
    }

    void append(List<AlertCandidate> out, AlertLoadContext ctx, AppUserDetails user) {
        for (WorkflowRow row : mapper.selectPendingWorkflows()) {
            String requestType = row.requestType();
            if (!workflowService.canViewRequest(user, requestType, row.requestedBy(),
                    row.decidedBy(), row.payloadJson(), ctx.personLines)) {
                continue;
            }
            String label = WORKFLOW_LABELS.getOrDefault(requestType, requestType);
            AlertCandidate c = new AlertCandidate("WF:" + row.id(),
                    "APPROVAL_" + requestType, "workflow", AlertTexts.WARNING);
            c.title = isBlank(row.title()) ? label + "：" + row.requestNo() : row.title();
            Map<String, Object> payload = parsePayload(row.payloadJson());
            String reason = stringValue(payload.get("reason"));
            StringBuilder message = new StringBuilder();
            message.append(label).append("（").append(row.requestNo()).append("）由 ")
                    .append(nonEmpty(row.requestedByName(), "未知申请人")).append(" 提交，等待审批");
            if (!isBlank(reason)) {
                message.append("；原因：").append(truncate(reason, 120));
            }
            if ("OVERTIME".equals(requestType)) {
                Object requested = payload.get("requested");
                if (requested instanceof Map<?, ?> window) {
                    String startAt = stringValue(window.get("startAt"));
                    String endAt = stringValue(window.get("endAt"));
                    if (!isBlank(startAt) && !isBlank(endAt)) {
                        message.append("；时间 ").append(startAt).append(" 至 ").append(endAt);
                    }
                }
                String resourceType = stringValue(payload.get("resourceType"));
                String resourceCode = stringValue(payload.get("resourceCode"));
                if ("EQUIPMENT".equals(resourceType) && !isBlank(resourceCode)) {
                    c.equipmentCode = resourceCode;
                    c.equipmentName = ctx.equipmentNames.get(resourceCode);
                    ctx.applyLineDisplay(c, ctx.equipmentLines.get(resourceCode));
                } else if ("GROUP".equals(resourceType) && !isBlank(resourceCode)) {
                    String groupLine = ctx.groupLines.get(resourceCode);
                    ctx.applyLineDisplay(c, groupLine == null ? Set.of() : Set.of(groupLine));
                } else if ("PERSON".equals(resourceType) && !isBlank(resourceCode)) {
                    ctx.applyLineDisplay(c, ctx.personLines.get(resourceCode));
                } else {
                    c.allScopeOnly = true;
                    c.lineCodes = Set.of();
                }
            } else {
                c.orderId = longValue(payload.get("orderId"));
                c.productionNo = stringValue(payload.get("productionNo"));
                String lineCode = row.currentLineCode();
                if (!isBlank(lineCode)) {
                    c.lineCode = lineCode;
                    LineRow line = ctx.lineMap.get(lineCode);
                    c.lineName = line != null ? line.name() : lineCode;
                    c.lineCodes = Set.of(lineCode);
                } else {
                    // Missing/deleted order or a non-order row must not fall back to stale payload scope.
                    c.lineCodes = Set.of();
                }
            }
            c.message = message.toString();
            c.occurredAt = row.createdAt();
            c.timeLabel = row.createdAt() == null ? "" : agoLabel(row.createdAt(), ctx.now);
            c.link = "/workflow.html";
            c.handlingLabel = "待审批";
            c.source = "workflow";
            out.add(c);
        }
    }

    private Map<String, Object> parsePayload(String payloadJson) {
        if (isBlank(payloadJson)) {
            return Map.of();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(
                    payloadJson, new TypeReference<Map<String, Object>>() {
                    });
            return map == null ? Map.of() : map;
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
