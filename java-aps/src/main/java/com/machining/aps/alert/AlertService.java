package com.machining.aps.alert;

import com.machining.aps.alert.AlertDtos.AcknowledgeRequest;
import com.machining.aps.alert.AlertDtos.AcknowledgeResult;
import com.machining.aps.alert.AlertDtos.AlertItem;
import com.machining.aps.alert.AlertDtos.AlertView;
import com.machining.aps.alert.AlertDtos.LineOption;
import com.machining.aps.alert.AlertDtos.SourceStatus;
import com.machining.aps.alert.AlertDtos.Summary;
import com.machining.aps.alert.AlertMapper.AckRow;
import com.machining.aps.alert.AlertMapper.LineRow;
import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.common.LineAccess;
import com.machining.aps.settings.SettingsService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 预警中心编排服务：校验查询参数 → 调用各分类加载器
 * （{@code *AlertLoader}，每个对应预警页一个来源面板）→ 按数据权限与条件过滤、
 * 排序、拼装视图；以及预警的个人确认/取消确认。
 *
 * <p>单来源读取失败只标记该来源不可用（{@link #loadCandidates} 中逐个 try/catch），
 * 不影响其他来源——预警页任何时候都应尽量出数。
 */
@Service
public class AlertService {

    private static final String ACK_NOTICE =
            "确认仅作为个人已读标记，不会关闭或消除预警；来源问题解决后预警会自动消失。";

    static final Map<String, String> CATEGORIES = new LinkedHashMap<>();

    static {
        CATEGORIES.put("delivery", "订单交期");
        CATEGORIES.put("readiness", "齐套与准备");
        CATEGORIES.put("capacity", "产能瓶颈");
        CATEGORIES.put("equipment", "设备/人员异常");
        CATEGORIES.put("maintenance", "设备保养");
        CATEGORIES.put("outsourcing", "外协跟催");
        CATEGORIES.put("quality", "质量检验");
        CATEGORIES.put("workflow", "业务审批待办");
        CATEGORIES.put("plan", "计划审批与签收");
    }

    private final AlertMapper mapper;
    private final LineAccess lineAccess;
    private final AuditService auditService;
    private final BusinessClock clock;
    private final SettingsService settingsService;
    private final ReadinessAlertLoader readinessLoader;
    private final CapacityAlertLoader capacityLoader;
    private final EquipmentAlertLoader equipmentLoader;
    private final MaintenanceAlertLoader maintenanceLoader;
    private final OutsourcingAlertLoader outsourcingLoader;
    private final QualityAlertLoader qualityLoader;
    private final WorkflowAlertLoader workflowLoader;
    private final PlanAlertLoader planLoader;

    public AlertService(AlertMapper mapper,
                        LineAccess lineAccess,
                        AuditService auditService,
                        BusinessClock clock,
                        SettingsService settingsService,
                        ReadinessAlertLoader readinessLoader,
                        CapacityAlertLoader capacityLoader,
                        EquipmentAlertLoader equipmentLoader,
                        MaintenanceAlertLoader maintenanceLoader,
                        OutsourcingAlertLoader outsourcingLoader,
                        QualityAlertLoader qualityLoader,
                        WorkflowAlertLoader workflowLoader,
                        PlanAlertLoader planLoader) {
        this.mapper = mapper;
        this.lineAccess = lineAccess;
        this.auditService = auditService;
        this.clock = clock;
        this.settingsService = settingsService;
        this.readinessLoader = readinessLoader;
        this.capacityLoader = capacityLoader;
        this.equipmentLoader = equipmentLoader;
        this.maintenanceLoader = maintenanceLoader;
        this.outsourcingLoader = outsourcingLoader;
        this.qualityLoader = qualityLoader;
        this.workflowLoader = workflowLoader;
        this.planLoader = planLoader;
    }

    public AlertView view(String rawLineCode, String rawCategory, String rawSource,
                          String rawSeverity, String rawStatus, String rawKeyword, Integer rawLimit) {
        AppUserDetails user = lineAccess.requireUser();
        LocalDateTime now = clock.now();
        boolean allLines = lineAccess.allLines(user);
        Set<String> scope = lineAccess.lineCodes(user);

        Map<String, LineRow> lineMap = loadLineMap();
        String lineCode = AlertTexts.trimToNull(rawLineCode);
        if (lineCode != null && "all".equalsIgnoreCase(lineCode)) {
            lineCode = null;
        }
        if (lineCode != null) {
            lineAccess.assertCanAccess(user, lineCode);
            if (!lineMap.containsKey(lineCode)) {
                throw ApiException.badRequest("产线不存在：" + lineCode);
            }
        }

        String category = AlertTexts.trimToNull(rawCategory);
        if (category != null && !CATEGORIES.containsKey(category)) {
            throw ApiException.badRequest("未知预警分类：" + category);
        }
        String source = AlertTexts.trimToNull(rawSource);
        if (category == null) {
            category = source;
        }
        if (category != null && !CATEGORIES.containsKey(category)) {
            throw ApiException.badRequest("未知预警分类：" + category);
        }

        String severity = AlertTexts.trimToNull(rawSeverity);
        if (severity != null) {
            severity = severity.toUpperCase(Locale.ROOT);
            if (!Set.of(AlertTexts.CRITICAL, AlertTexts.WARNING, AlertTexts.INFO).contains(severity)) {
                throw ApiException.badRequest("预警级别必须是 CRITICAL、WARNING 或 INFO");
            }
        }

        String status = AlertTexts.trimToNull(rawStatus);
        status = status == null ? "open" : status.toLowerCase(Locale.ROOT);
        if (!Set.of("open", "all", "unacknowledged", "acknowledged").contains(status)) {
            throw ApiException.badRequest("预警状态筛选必须是 open、all、unacknowledged 或 acknowledged");
        }

        String keyword = AlertTexts.trimToNull(rawKeyword);
        if (keyword != null) {
            keyword = keyword.toLowerCase(Locale.ROOT);
        }

        int limit = rawLimit == null ? 200 : Math.max(1, Math.min(500, rawLimit));
        int urgentDays = settingsService.getInt("scheduler.urgent_days", 3);
        int warningDays = settingsService.getInt("scheduler.warning_days", 7);

        AlertLoadResult loaded = loadCandidates(user, now, allLines, scope, urgentDays, warningDays, lineMap);

        List<AlertCandidate> base = new ArrayList<>();
        for (AlertCandidate c : loaded.candidates) {
            if (!allLines && (c.allScopeOnly || c.lineCodes.stream().noneMatch(scope::contains))) {
                continue;
            }
            if (lineCode != null && !c.lineCodes.contains(lineCode)) {
                continue;
            }
            base.add(c);
        }

        Map<String, LocalDateTime> acknowledgements = new HashMap<>();
        for (AckRow row : mapper.selectAcknowledgements(user.id())) {
            acknowledgements.put(row.alertKey(), row.acknowledgedAt());
        }

        long criticalOpen = base.stream().filter(c -> AlertTexts.CRITICAL.equals(c.severity)).count();
        long warningOpen = base.stream().filter(c -> AlertTexts.WARNING.equals(c.severity)).count();
        long infoOpen = base.stream().filter(c -> AlertTexts.INFO.equals(c.severity)).count();
        long acknowledgedCount = base.stream().filter(c -> acknowledgements.containsKey(c.alertKey)).count();
        Map<String, Long> openByCategory = new LinkedHashMap<>();
        for (String key : CATEGORIES.keySet()) {
            openByCategory.put(key, base.stream().filter(c -> key.equals(c.category)).count());
        }

        List<AlertCandidate> filtered = new ArrayList<>();
        for (AlertCandidate c : base) {
            if (category != null && !category.equals(c.category)) {
                continue;
            }
            if (severity != null && !severity.equals(c.severity)) {
                continue;
            }
            boolean acked = acknowledgements.containsKey(c.alertKey);
            if ("unacknowledged".equals(status) && acked) {
                continue;
            }
            if ("acknowledged".equals(status) && !acked) {
                continue;
            }
            if (keyword != null && !AlertTexts.matchesKeyword(c, keyword)) {
                continue;
            }
            filtered.add(c);
        }

        filtered.sort(Comparator
                .comparingInt((AlertCandidate c) -> AlertTexts.severityRank(c.severity))
                .thenComparing(c -> c.occurredAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(c -> c.alertKey));

        int returned = Math.min(filtered.size(), limit);
        String displayName = user.user().displayName();
        List<AlertItem> items = new ArrayList<>(returned);
        for (int i = 0; i < returned; i++) {
            AlertCandidate c = filtered.get(i);
            LocalDateTime ackAt = acknowledgements.get(c.alertKey);
            boolean acked = ackAt != null;
            items.add(new AlertItem(
                    c.alertKey, c.type, c.category, c.severity, c.title, c.message,
                    c.orderId, c.productionNo, c.customerOrderNo, c.equipmentCode, c.equipmentName,
                    c.lineCode, c.lineName, c.occurredAt, AlertTexts.nonNull(c.timeLabel), c.link,
                    acked, acked ? displayName : null, ackAt, false, c.handlingLabel, c.source));
        }

        List<SourceStatus> sources = new ArrayList<>();
        for (String key : CATEGORIES.keySet()) {
            String reason = loaded.notices.get(key);
            boolean available = !loaded.unavailable.contains(key);
            long count = openByCategory.getOrDefault(key, 0L);
            sources.add(new SourceStatus(key, CATEGORIES.get(key), available, (int) count, reason));
        }

        List<LineOption> lines = new ArrayList<>();
        for (LineRow row : lineMap.values()) {
            if (allLines || scope.contains(row.code())) {
                lines.add(new LineOption(row.code(), row.name(), row.shortName()));
            }
        }

        Summary summary = new Summary(base.size(), criticalOpen, warningOpen, infoOpen,
                acknowledgedCount, filtered.size(), returned, filtered.size() > returned, openByCategory);

        return new AlertView(items, summary, sources, lines, CATEGORIES, urgentDays, warningDays,
                user.hasPermission("alert:view"), ACK_NOTICE, now);
    }

    public AcknowledgeResult acknowledge(AcknowledgeRequest request) {
        String alertKey = requireAlertKey(request);
        AppUserDetails user = lineAccess.requireUser();
        LocalDateTime now = clock.now();
        boolean allLines = lineAccess.allLines(user);
        Set<String> scope = lineAccess.lineCodes(user);
        Map<String, LineRow> lineMap = loadLineMap();
        int urgentDays = settingsService.getInt("scheduler.urgent_days", 3);
        int warningDays = settingsService.getInt("scheduler.warning_days", 7);
        AlertLoadResult loaded = loadCandidates(user, now, allLines, scope, urgentDays, warningDays, lineMap);
        boolean visible = loaded.candidates.stream().anyMatch(c -> c.alertKey.equals(alertKey)
                && (allLines || (!c.allScopeOnly && c.lineCodes.stream().anyMatch(scope::contains))));
        if (!visible) {
            throw ApiException.notFound("预警不存在或已自动消除，无法确认");
        }
        mapper.insertAcknowledgement(user.id(), alertKey, now);
        LocalDateTime ackAt = mapper.selectAcknowledgementAt(user.id(), alertKey);
        auditService.record("ALERT_ACKNOWLEDGED", "ALERT", alertKey, Map.of("alertKey", alertKey));
        return new AcknowledgeResult(alertKey, true, ackAt, user.user().displayName(), "已标记为个人已确认");
    }

    public AcknowledgeResult unacknowledge(AcknowledgeRequest request) {
        String alertKey = requireAlertKey(request);
        AppUserDetails user = lineAccess.requireUser();
        // 不重新要求预警当前可见：来源问题解决后预警会自动消失，仍应允许用户清除自己的历史已读标记。
        // 删除条件同时限定 user.id 与 alertKey，不会影响其他账号的确认记录。
        mapper.deleteAcknowledgement(user.id(), alertKey);
        auditService.record("ALERT_UNACKNOWLEDGED", "ALERT", alertKey, Map.of("alertKey", alertKey));
        return new AcknowledgeResult(alertKey, false, null, null, "已取消确认标记");
    }

    private String requireAlertKey(AcknowledgeRequest request) {
        String alertKey = request == null ? null : AlertTexts.trimToNull(request.alertKey());
        if (alertKey == null) {
            throw ApiException.badRequest("预警标识不能为空");
        }
        if (alertKey.length() > 128) {
            throw ApiException.badRequest("预警标识长度不能超过 128 个字符");
        }
        return alertKey;
    }

    /**
     * 逐个来源加载候选预警。每个来源独立 try/catch：单个来源（表、外部视图）
     * 读取失败时该来源在页面上显示「读取失败」，其余来源照常出数。
     */
    private AlertLoadResult loadCandidates(AppUserDetails user, LocalDateTime now, boolean allLines,
                                           Set<String> scope, int urgentDays, int warningDays,
                                           Map<String, LineRow> lineMap) {
        AlertLoadResult loaded = new AlertLoadResult();
        AlertLoadContext ctx = AlertLoadContext.build(mapper, now, urgentDays, warningDays, lineMap);

        try {
            readinessLoader.append(loaded.candidates, ctx);
        } catch (Exception ex) {
            loaded.unavailable.add("delivery");
            loaded.unavailable.add("readiness");
            loaded.notices.put("delivery", failureReason(ex));
            loaded.notices.put("readiness", failureReason(ex));
        }
        try {
            String notice = capacityLoader.append(loaded.candidates, ctx);
            if (notice != null) {
                loaded.notices.put("capacity", notice);
            }
        } catch (Exception ex) {
            loaded.unavailable.add("capacity");
            loaded.notices.put("capacity", failureReason(ex));
        }
        try {
            equipmentLoader.append(loaded.candidates, ctx);
        } catch (Exception ex) {
            loaded.unavailable.add("equipment");
            loaded.notices.put("equipment", failureReason(ex));
        }
        try {
            maintenanceLoader.append(loaded.candidates, ctx);
        } catch (Exception ex) {
            loaded.unavailable.add("maintenance");
            loaded.notices.put("maintenance", failureReason(ex));
        }
        try {
            outsourcingLoader.append(loaded.candidates, ctx);
        } catch (Exception ex) {
            loaded.unavailable.add("outsourcing");
            loaded.notices.put("outsourcing", failureReason(ex));
        }
        try {
            qualityLoader.append(loaded.candidates, ctx);
        } catch (Exception ex) {
            loaded.unavailable.add("quality");
            loaded.notices.put("quality", failureReason(ex));
        }
        try {
            workflowLoader.append(loaded.candidates, ctx, user);
        } catch (Exception ex) {
            loaded.unavailable.add("workflow");
            loaded.notices.put("workflow", failureReason(ex));
        }
        try {
            String notice = planLoader.append(loaded.candidates, ctx);
            if (notice != null) {
                loaded.notices.put("plan", notice);
            }
        } catch (Exception ex) {
            loaded.unavailable.add("plan");
            loaded.notices.put("plan", failureReason(ex));
        }
        return loaded;
    }

    private String failureReason(Exception ex) {
        String message = ex.getMessage();
        return "来源读取失败：" + (message == null || message.isBlank() ? ex.getClass().getSimpleName() : message);
    }

    private Map<String, LineRow> loadLineMap() {
        Map<String, LineRow> map = new LinkedHashMap<>();
        for (LineRow row : mapper.selectLines()) {
            map.put(row.code(), row);
        }
        return map;
    }
}
