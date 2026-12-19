package com.machining.aps.workflow;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.RbacService;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.settings.SettingsService;
import com.machining.aps.workflow.PlanWorkflowDtos.ApprovalView;
import com.machining.aps.workflow.PlanWorkflowDtos.PlanFlowView;
import com.machining.aps.workflow.PlanWorkflowDtos.PlanRunView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class PlanWorkflowService {
    private final PlanWorkflowMapper mapper;
    private final SettingsService settingsService;
    private final RbacService rbacService;
    private final AuditService auditService;
    private final BusinessClock clock;

    public PlanWorkflowService(PlanWorkflowMapper mapper,
                               SettingsService settingsService,
                               RbacService rbacService,
                               AuditService auditService,
                               BusinessClock clock) {
        this.mapper = mapper;
        this.settingsService = settingsService;
        this.rbacService = rbacService;
        this.auditService = auditService;
        this.clock = clock;
    }

    public List<PlanFlowView> flows() {
        AppUserDetails user = currentUser();
        List<PlanFlowView> result = new ArrayList<>();
        for (PlanRunView run : mapper.findRecentRuns()) {
            if (canView(user, run)) {
                result.add(toFlow(run, user));
            }
        }
        return result;
    }

    public PlanFlowView flow(long runId) {
        PlanRunView run = requireRun(runId);
        AppUserDetails user = currentUser();
        if (!canView(user, run)) {
            throw ApiException.forbidden("PLAN_DATA_SCOPE_DENIED", "当前账号无权查看该排产版本");
        }
        return toFlow(run, user);
    }

    @Transactional
    public PlanFlowView submit(long runId, String rawComment) {
        PlanRunView run = requireRun(runId);
        AppUserDetails user = currentUser();
        assertCanView(user, run);
        // Submission moves the whole multi-line version into approval; visibility of
        // one line is not enough to submit changes that affect every other line.
        assertAllLinesAccessible(user, runId);
        if (!approvalEnabled()) {
            throw ApiException.conflict("APPROVAL_DISABLED", "当前未启用计划审批，可由有发布权的账号直接发布");
        }
        if (!"DRAFT".equals(run.status())
                || !Set.of("DRAFT", "REJECTED").contains(run.flowStatus())) {
            throw ApiException.conflict("PLAN_NOT_SUBMITTABLE", "只有草稿或已驳回的排产版本可以提交审批");
        }
        LocalDateTime now = clock.now();
        String comment = normalizeComment(rawComment);
        mapper.insertApproval(runId, "SUBMIT", "SUBMITTED", null, comment,
                user.id(), user.id(), now, now);
        mapper.insertApproval(runId, "APPROVE", "PENDING", null, null,
                user.id(), null, now, null);
        mapper.markSubmitted(runId, now);
        mapper.updateFlowStatus(runId, "PENDING_APPROVAL");
        auditService.record("PLAN_SUBMITTED", "SCHEDULE_RUN", runId, Map.of());
        return flow(runId);
    }

    @Transactional
    public PlanFlowView approve(long runId, String comment) {
        return decideApproval(runId, true, comment);
    }

    @Transactional
    public PlanFlowView reject(long runId, String comment) {
        return decideApproval(runId, false, comment);
    }

    @Transactional
    public PlanFlowView sign(long runId, String rawLineCode, String rawComment) {
        PlanRunView run = requireRun(runId);
        AppUserDetails user = currentUser();
        String lineCode = normalizeLine(rawLineCode);
        Long submitterId = latestSubmitterIdIfSelfForbidden(runId);
        if (!canSign(user, lineCode, submitterId)) {
            throw ApiException.forbidden("PLAN_SIGN_DENIED", "当前账号没有产线签收权限");
        }
        if (!rbacService.canAccessLine(user, lineCode)) {
            throw ApiException.forbidden("PLAN_LINE_SCOPE_DENIED", "当前账号不能签收未授权产线");
        }
        assertNotSelfApproval(user, submitterId);
        if (!"PENDING_SIGN".equals(run.flowStatus())) {
            throw ApiException.conflict("PLAN_NOT_SIGNABLE", "当前版本不在待签收状态");
        }
        ApprovalView pending = mapper.findPendingSign(runId, lineCode);
        if (pending == null) {
            throw ApiException.conflict("PLAN_SIGN_NOT_PENDING", "该产线没有待签收记录，或已经签收");
        }
        LocalDateTime now = clock.now();
        int updated = mapper.decidePending(pending.id(), "SIGNED", normalizeComment(rawComment),
                user.id(), now);
        if (updated != 1) {
            throw ApiException.conflict("PLAN_SIGN_ALREADY_HANDLED", "该签收记录已被处理");
        }
        if (mapper.countPendingSigns(runId) == 0) {
            mapper.markSigned(runId, now);
            mapper.updateFlowStatus(runId, "READY_TO_PUBLISH");
        }
        auditService.record("PLAN_SIGNED", "SCHEDULE_RUN", runId,
                Map.of("lineCode", lineCode == null ? "UNASSIGNED" : lineCode));
        return flow(runId);
    }

    /** Called inside the schedule publication transaction before any previous run is archived. */
    public void assertPublishAllowed(long runId) {
        if (!approvalEnabled()) {
            return;
        }
        PlanRunView run = requireRun(runId);
        if (!"READY_TO_PUBLISH".equals(run.flowStatus())) {
            throw ApiException.conflict("PLAN_APPROVAL_INCOMPLETE",
                    "排产版本尚未完成批准和全部产线签收，不能发布");
        }
        if (mapper.findPendingApproval(runId) != null || mapper.countPendingSigns(runId) > 0) {
            throw ApiException.conflict("PLAN_APPROVAL_INCOMPLETE", "仍有待处理的审批或签收记录");
        }
    }

    public boolean approvalEnabled() {
        return settingsService.getBoolean("approval.enabled", false);
    }

    private PlanFlowView decideApproval(long runId, boolean approved, String rawComment) {
        PlanRunView run = requireRun(runId);
        AppUserDetails user = currentUser();
        Long submitterId = latestSubmitterIdIfSelfForbidden(runId);
        if (!canApprove(user, runId, submitterId)) {
            throw ApiException.forbidden("PLAN_APPROVE_DENIED", "当前账号没有计划审批权限");
        }
        assertAllLinesAccessible(user, runId);
        assertNotSelfApproval(user, submitterId);
        if (!"PENDING_APPROVAL".equals(run.flowStatus())) {
            throw ApiException.conflict("PLAN_NOT_PENDING_APPROVAL", "当前版本不在待审批状态");
        }
        ApprovalView pending = mapper.findPendingApproval(runId);
        if (pending == null) {
            throw ApiException.conflict("PLAN_APPROVAL_NOT_PENDING", "没有待处理的审批记录");
        }
        String comment = normalizeComment(rawComment);
        if (!approved && comment == null) {
            throw ApiException.badRequest("驳回时必须填写审批意见");
        }
        LocalDateTime now = clock.now();
        int updated = mapper.decidePending(pending.id(), approved ? "APPROVED" : "REJECTED",
                comment, user.id(), now);
        if (updated != 1) {
            throw ApiException.conflict("PLAN_APPROVAL_ALREADY_HANDLED", "该审批记录已被处理");
        }
        if (!approved) {
            mapper.updateFlowStatus(runId, "REJECTED");
            auditService.record("PLAN_REJECTED", "SCHEDULE_RUN", runId, Map.of());
            return flow(runId);
        }

        mapper.markApproved(runId, now);
        boolean signRequired = settingsService.getBoolean("approval.sign_required", true);
        if (signRequired) {
            LocalDateTime signRequestedAt = clock.now();
            for (String lineCode : runLines(runId)) {
                mapper.insertApproval(runId, "SIGN", "PENDING", lineCode, null,
                        pending.requestedBy(), null, signRequestedAt, null);
            }
            mapper.updateFlowStatus(runId, "PENDING_SIGN");
        } else {
            mapper.markSigned(runId, now);
            mapper.updateFlowStatus(runId, "READY_TO_PUBLISH");
        }
        auditService.record("PLAN_APPROVED", "SCHEDULE_RUN", runId,
                Map.of("signRequired", signRequired));
        return flow(runId);
    }

    private boolean canApprove(AppUserDetails user, long runId, Long submitterId) {
        if (user.hasPermission("plan:approve")) {
            return true;
        }
        return fallbackAllowed(user, "plan:approve", runLines(runId), true, submitterId);
    }

    private boolean canSign(AppUserDetails user, String lineCode, Long submitterId) {
        if (user.hasPermission("plan:sign")) {
            return true;
        }
        return fallbackAllowed(user, "plan:sign", Collections.singletonList(lineCode), false, submitterId);
    }

    private boolean fallbackAllowed(AppUserDetails user, String permission, List<String> lineCodes,
                                    boolean allLines, Long submitterId) {
        return settingsService.getBoolean("approval.admin_fallback", true)
                && user.hasPermission("schedule:publish")
                && mapper.countAvailablePermissionHolders(
                        permission, lineCodes, allLines, submitterId) == 0;
    }

    private Long latestSubmitterIdIfSelfForbidden(long runId) {
        if (settingsService.getBoolean("approval.allow_self", false)) {
            return null;
        }
        ApprovalView submission = mapper.findLatestSubmission(runId);
        return submission == null ? null : submission.actedBy();
    }

    private void assertNotSelfApproval(AppUserDetails user, Long submitterId) {
        if (submitterId != null && submitterId.equals(user.id())) {
            throw ApiException.forbidden("PLAN_SELF_APPROVAL_DENIED",
                    "当前设置不允许提交人审批或签收自己的计划");
        }
    }

    private void assertAllLinesAccessible(AppUserDetails user, long runId) {
        for (String lineCode : runLines(runId)) {
            if (!rbacService.canAccessLine(user, lineCode)) {
                throw ApiException.forbidden("PLAN_LINE_SCOPE_DENIED",
                    "当前账号必须拥有本版本全部产线的数据范围");
            }
        }
    }

    private List<String> runLines(long runId) {
        Set<String> lines = new LinkedHashSet<>(mapper.findRunLineCodes(runId));
        if (lines.isEmpty()) {
            lines.add(null);
        }
        return new ArrayList<>(lines);
    }

    private PlanFlowView toFlow(PlanRunView run, AppUserDetails user) {
        List<ApprovalView> approvals = mapper.findApprovals(run.id()).stream()
                .filter(row -> row.lineCode() == null
                        || rbacService.canAccessLine(user, row.lineCode()))
                .toList();
        List<String> pendingLines = approvals.stream()
                .filter(row -> "SIGN".equals(row.node()) && "PENDING".equals(row.status()))
                .map(ApprovalView::lineCode)
                .toList();
        return new PlanFlowView(run, approvalEnabled(),
                settingsService.getBoolean("approval.sign_required", true), approvals, pendingLines);
    }

    private boolean canView(AppUserDetails user, PlanRunView run) {
        if ("ALL".equals(user.dataScope())
                || Objects.equals(run.createdBy(), user.id())) {
            return true;
        }
        if ("SELF".equals(user.dataScope())) {
            return false;
        }
        return runLines(run.id()).stream()
                .anyMatch(line -> line != null && rbacService.canAccessLine(user, line));
    }

    private void assertCanView(AppUserDetails user, PlanRunView run) {
        if (!canView(user, run)) {
            throw ApiException.forbidden("PLAN_DATA_SCOPE_DENIED", "当前账号无权操作该排产版本");
        }
    }

    private PlanRunView requireRun(long runId) {
        PlanRunView run = mapper.findRun(runId);
        if (run == null) {
            throw ApiException.notFound("排产方案不存在");
        }
        return run;
    }

    private AppUserDetails currentUser() {
        return CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
    }

    private static String normalizeComment(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > 1024) {
            throw ApiException.badRequest("审批意见不能超过 1024 个字符");
        }
        return trimmed;
    }

    private static String normalizeLine(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
