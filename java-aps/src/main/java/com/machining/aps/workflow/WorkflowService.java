package com.machining.aps.workflow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.OrderDataScope;
import com.machining.aps.auth.RbacService;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.common.LineAccess;
import com.machining.aps.quality.QualityOrderAccess;
import com.machining.aps.quality.QualityOrderAccess.OrderScope;
import com.machining.aps.schedule.ScheduleDtos.UrgentImpactView;
import com.machining.aps.schedule.ScheduleService;
import com.machining.aps.settings.SettingsService;
import com.machining.aps.workflow.WorkflowDtos.ActionView;
import com.machining.aps.workflow.WorkflowDtos.CreateRequest;
import com.machining.aps.workflow.WorkflowDtos.EquipmentOption;
import com.machining.aps.workflow.WorkflowDtos.GroupOption;
import com.machining.aps.workflow.WorkflowDtos.OperationOption;
import com.machining.aps.workflow.WorkflowDtos.OptionsView;
import com.machining.aps.workflow.WorkflowDtos.OrderOption;
import com.machining.aps.workflow.WorkflowDtos.PersonOption;
import com.machining.aps.workflow.WorkflowDtos.RequestView;
import com.machining.aps.workflow.WorkflowDtos.UrgentImpactRequest;
import com.machining.aps.workflow.WorkflowMapper.IdempotencyRow;
import com.machining.aps.workflow.WorkflowMapper.RequestRow;
import com.machining.aps.workflow.WorkflowMapper.WorkflowOperationRow;
import com.machining.aps.workflow.WorkflowMapper.WorkflowOrderRow;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.HexFormat;

@Service
@Transactional(readOnly = true)
public class WorkflowService {
    private static final Set<String> TYPES = Set.of("URGENT", "OVERTIME", "WORKTIME", "DUE_CHANGE");
    private static final Set<String> RESOURCE_TYPES = Set.of("ALL", "EQUIPMENT", "PERSON", "GROUP");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final WorkflowMapper mapper;
    private final QualityOrderAccess orderAccess;
    private final OrderDataScope orderDataScope;
    private final RbacService rbacService;
    private final LineAccess lineAccess;
    private final SettingsService settingsService;
    private final AuditService auditService;
    private final BusinessClock clock;
    private final ObjectMapper objectMapper;
    private final ScheduleService scheduleService;

    public WorkflowService(WorkflowMapper mapper, QualityOrderAccess orderAccess,
                           OrderDataScope orderDataScope, RbacService rbacService,
                           LineAccess lineAccess, SettingsService settingsService,
                           AuditService auditService, BusinessClock clock,
                           ObjectMapper objectMapper, ScheduleService scheduleService) {
        this.mapper = mapper;
        this.orderAccess = orderAccess;
        this.orderDataScope = orderDataScope;
        this.rbacService = rbacService;
        this.lineAccess = lineAccess;
        this.settingsService = settingsService;
        this.auditService = auditService;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.scheduleService = scheduleService;
    }

    public List<RequestView> requests(String rawStatus, String rawType, int limit) {
        AppUserDetails user = currentUser();
        String status = normalizeStatus(rawStatus);
        String type = normalizeType(rawType, false);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int batchSize = Math.max(50, safeLimit);
        long beforeId = Long.MAX_VALUE;
        Map<String, Set<String>> personLines = null;
        List<RequestView> result = new ArrayList<>();
        while (result.size() < safeLimit) {
            List<RequestRow> rows = mapper.selectRequests(status, type, batchSize, beforeId);
            if (rows.isEmpty()) {
                break;
            }
            for (RequestRow row : rows) {
                if (personLines == null && "OVERTIME".equals(row.requestType())) {
                    // Build the person index at most once per list instead of once per PERSON request.
                    personLines = lineAccess.personLineIndex();
                }
                if (canView(user, row, personLines)) {
                    result.add(toView(row, false));
                    if (result.size() >= safeLimit) {
                        break;
                    }
                }
            }
            beforeId = rows.get(rows.size() - 1).id();
            if (rows.size() < batchSize) {
                break;
            }
        }
        return result;
    }

    public RequestView get(long id) {
        RequestRow row = requireRequest(id);
        if (!canView(currentUser(), row, null)) {
            throw ApiException.forbidden("WORKFLOW_VIEW_DENIED", "当前账号无权查看该申请");
        }
        return toView(row, true);
    }

    public OptionsView options(String rawType, String rawKeyword, int limit) {
        AppUserDetails user = currentUser();
        String type = normalizeType(rawType, true);
        requirePermission(user, createPermission(type), "WORKFLOW_CREATE_DENIED",
                "当前账号不能提交该类申请");
        int safeLimit = Math.max(1, Math.min(limit, 100));
        if ("OVERTIME".equals(type)) {
            return resourceOptions(user);
        }

        OrderDataScope.LineFilter orderScope = orderDataScope.orderLineFilter(user);
        boolean allScopes = !orderScope.restricted();
        List<String> lineCodes = List.copyOf(orderScope.lineCodes());
        if (orderScope.restricted() && lineCodes.isEmpty()) {
            return new OptionsView(List.of(), List.of(), List.of(), List.of(), false);
        }
        String keyword = trimToNull(rawKeyword);
        List<OrderOption> orders = mapper.selectOrderOptions(keyword, safeLimit, allScopes, lineCodes)
                .stream().map(order -> new OrderOption(order.id(), order.productionNo(),
                        order.customerOrderNo(), order.productName(), order.lineCode(),
                        order.status(), order.dueAt(), order.internalDueAt(), order.urgentLevel(),
                        mapper.selectOperationOptions(order.id()).stream()
                                .map(operation -> new OperationOption(operation.id(),
                                        operation.seqNo(), operation.operationName(),
                                        operation.setupMinutes(), operation.unitMinutes()))
                                .toList()))
                .toList();
        return new OptionsView(orders, List.of(), List.of(), List.of(), false);
    }

    private OptionsView resourceOptions(AppUserDetails user) {
        boolean allScopes = "ALL".equals(user.dataScope());
        Map<String, String> equipmentNames = new LinkedHashMap<>();
        Map<String, LinkedHashSet<String>> equipmentLines = new LinkedHashMap<>();
        for (var row : mapper.selectEquipmentOptions()) {
            if (!allScopes && !rbacService.canAccessLine(user, row.lineCode())) {
                continue;
            }
            equipmentNames.putIfAbsent(row.code(), row.name());
            equipmentLines.computeIfAbsent(row.code(), ignored -> new LinkedHashSet<>());
            if (row.lineCode() != null) {
                equipmentLines.get(row.code()).add(row.lineCode());
            }
        }
        List<EquipmentOption> equipment = equipmentNames.keySet().stream()
                .map(code -> new EquipmentOption(code, equipmentNames.get(code),
                        List.copyOf(equipmentLines.get(code))))
                .toList();
        List<PersonOption> people;
        if (allScopes) {
            people = mapper.selectPersonOptions().stream()
                    .map(row -> new PersonOption(row.code(), row.name(), row.lineCode()))
                    .toList();
        } else {
            Map<String, Set<String>> personLines = lineAccess.personLineIndex();
            people = mapper.selectPersonOptions().stream()
                    .filter(row -> lineAccess.canAccessPerson(user, row.code(), personLines))
                    .map(row -> new PersonOption(row.code(), row.name(),
                            visiblePersonLine(user, row.lineCode(), row.code(), personLines)))
                    .toList();
        }
        List<GroupOption> groups = mapper.selectGroupOptions().stream()
                .filter(row -> allScopes || rbacService.canAccessLine(user, row.lineCode()))
                .map(row -> new GroupOption(row.code(), row.name(), row.lineCode()))
                .toList();
        return new OptionsView(List.of(), equipment, people, groups, allScopes);
    }

    public UrgentImpactView urgentImpact(UrgentImpactRequest request) {
        AppUserDetails user = currentUser();
        if (!user.hasPermission("order:edit") && !user.hasPermission("urgent:decide")) {
            throw ApiException.forbidden("WORKFLOW_IMPACT_DENIED",
                    "只有可编辑订单或具有急单审批权的账号可以试排急单影响");
        }
        if (request == null || request.orderId() == null) {
            throw ApiException.badRequest("请选择要评估的订单");
        }
        int urgentLevel = request.urgentLevel() == null ? 1 : request.urgentLevel();
        if (urgentLevel < 1 || urgentLevel > 10) {
            throw ApiException.badRequest("急单级别必须在 1—10 之间");
        }
        orderAccess.requireAccessibleOrder(request.orderId());
        return scheduleService.previewUrgentImpact(request.orderId(), urgentLevel);
    }

    @Transactional
    public RequestView create(CreateRequest request) {
        AppUserDetails user = currentUser();
        String type = normalizeType(request.requestType(), true);
        requirePermission(user, createPermission(type), "WORKFLOW_CREATE_DENIED",
                "当前账号不能提交该类申请");
        String requestKey = trimToNull(request.requestKey());
        if (requestKey != null && requestKey.length() > 80) {
            throw ApiException.badRequest("申请幂等键不能超过 80 个字符");
        }
        String requestHash = requestKey == null ? null : requestHash(request, type);
        if (requestKey != null) {
            IdempotencyRow existing = mapper.selectByIdempotencyKey(user.id(), requestKey);
            if (existing != null) {
                return replayRequest(existing, requestHash);
            }
        }
        String reason = requiredText(request.reason(), "请填写申请原因");
        LocalDateTime now = clock.now();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reason", reason);
        payload.put("requestedAt", now);
        String entityType;
        String entityId;
        String title;

        if ("OVERTIME".equals(type)) {
            if (request.orderId() != null) {
                throw ApiException.badRequest("加班申请不关联销售订单");
            }
            String resourceType = normalizeResourceType(request.resourceType());
            String resourceCode = trimToNull(request.resourceCode());
            if (!"ALL".equals(resourceType) && resourceCode == null) {
                throw ApiException.badRequest("请选择加班资源");
            }
            if ("ALL".equals(resourceType)) {
                resourceCode = null;
            }
            validateResource(resourceType, resourceCode);
            assertResourceAccessible(user, resourceType, resourceCode);
            validateWindow(request.startAt(), request.endAt());
            payload.put("resourceType", resourceType);
            payload.put("resourceCode", resourceCode);
            payload.put("requested", Map.of(
                    "startAt", request.startAt(), "endAt", request.endAt()));
            entityType = "RESOURCE";
            entityId = resourceCode == null ? "ALL" : resourceCode;
            title = trimToNull(request.title());
            if (title == null) {
                title = "加班申请：" + ("ALL".equals(resourceType) ? "全厂" : resourceCode);
            }
        } else {
            if (request.orderId() == null) {
                throw ApiException.badRequest("请选择订单");
            }
            OrderScope accessible = orderAccess.requireAccessibleOrder(request.orderId());
            WorkflowOrderRow order = lockAccessibleOrder(user, request.orderId());
            assertOrderMutable(order);
            payload.put("orderId", order.id());
            payload.put("productionNo", order.productionNo());
            payload.put("lineCode", order.lineCode());
            entityType = "ORDER";
            entityId = Long.toString(order.id());
            title = trimToNull(request.title());

            switch (type) {
                case "URGENT" -> {
                    int urgentLevel = request.urgentLevel() == null ? 1 : request.urgentLevel();
                    if (urgentLevel < 1 || urgentLevel > 10) {
                        throw ApiException.badRequest("急单级别必须在 1—10 之间");
                    }
                    payload.put("before", Map.of("urgentLevel", order.urgentLevel()));
                    payload.put("requested", Map.of("urgentLevel", urgentLevel));
                    if (urgentLevel == order.urgentLevel()) {
                        throw ApiException.conflict("WORKFLOW_NO_CHANGE", "订单已是该急单级别");
                    }
                    if (title == null) {
                        title = "急单申请：" + order.productionNo();
                    }
                }
                case "DUE_CHANGE" -> {
                    if (request.requestedDueAt() == null) {
                        throw ApiException.badRequest("请填写新的客户承诺交期");
                    }
                    if (request.requestedDueAt().equals(order.dueAt())) {
                        throw ApiException.conflict("WORKFLOW_NO_CHANGE", "新交期与当前交期相同");
                    }
                    payload.put("before", Map.of(
                            "dueAt", order.dueAt(),
                            "internalDueAt", order.internalDueAt(),
                            "shippingBufferMinutes", order.shippingBufferMinutes()));
                    payload.put("requested", Map.of("dueAt", request.requestedDueAt()));
                    if (title == null) {
                        title = "交期变更申请：" + order.productionNo();
                    }
                }
                case "WORKTIME" -> {
                    if (request.orderOperationId() == null) {
                        throw ApiException.badRequest("请选择要调整的工序");
                    }
                    WorkflowOperationRow operation = mapper.lockOperation(
                            request.orderOperationId(), order.id());
                    if (operation == null) {
                        throw ApiException.badRequest("工序不存在或不属于该订单");
                    }
                    double setup = request.setupMinutes() == null
                            ? operation.setupMinutes() : validateMinutes(request.setupMinutes(), "准备工时");
                    double unit = request.unitMinutes() == null
                            ? operation.unitMinutes() : validateMinutes(request.unitMinutes(), "单件工时");
                    if (setup == operation.setupMinutes() && unit == operation.unitMinutes()) {
                        throw ApiException.conflict("WORKFLOW_NO_CHANGE", "准备工时和单件工时均未变化");
                    }
                    payload.put("orderOperationId", operation.id());
                    payload.put("operationName", operation.operationName());
                    payload.put("before", Map.of(
                            "setupMinutes", operation.setupMinutes(),
                            "unitMinutes", operation.unitMinutes()));
                    payload.put("requested", Map.of(
                            "setupMinutes", setup, "unitMinutes", unit));
                    if (title == null) {
                        title = "工时调整申请：" + order.productionNo() + " / " + operation.operationName();
                    }
                }
                default -> throw new IllegalStateException("Unexpected type: " + type);
            }
            // The existence check above is intentionally before taking the row lock; the locked
            // row remains the source of truth for the values stored in the request payload.
            if (!accessible.productionNo().equals(order.productionNo())) {
                throw new IllegalStateException("Order changed during request creation");
            }
        }

        title = requireTitle(title);
        String requestNo = "WF-" + UUID.randomUUID().toString().replace("-", "");
        long requestId;
        try {
            mapper.insertRequest(requestNo, requestKey, type, entityType, entityId, title,
                    writeJson(payload), requestHash, user.id(), now);
            requestId = mapper.lastInsertId();
        } catch (DuplicateKeyException exception) {
            if (requestKey == null) {
                throw exception;
            }
            IdempotencyRow existing = mapper.selectByIdempotencyKey(user.id(), requestKey);
            if (existing == null) {
                throw exception;
            }
            return replayRequest(existing, requestHash);
        }
        mapper.insertAction(requestId, "SUBMIT", reason, null, user.id(), now);
        auditService.record("WORKFLOW_REQUEST_CREATED", "WORKFLOW_REQUEST", requestId,
                Map.of("requestNo", requestNo, "requestType", type));
        return get(requestId);
    }

    @Transactional
    public RequestView approve(long id, String comment) {
        return decide(id, true, comment);
    }

    @Transactional
    public RequestView reject(long id, String comment) {
        return decide(id, false, comment);
    }

    @Transactional
    public RequestView cancel(long id, String rawComment) {
        AppUserDetails user = currentUser();
        RequestRow request = mapper.lockRequest(id);
        if (request == null) {
            throw ApiException.notFound("申请不存在");
        }
        if (request.requestedBy() != user.id()) {
            throw ApiException.forbidden("WORKFLOW_CANCEL_DENIED",
                    "只能取消本人提交的申请；审批人可通过驳回处理");
        }
        if (!"PENDING".equals(request.status())) {
            throw ApiException.conflict("WORKFLOW_ALREADY_DECIDED",
                    "只有待审批申请可以取消，已处理申请不能取消");
        }
        String comment = requiredText(rawComment, "取消申请时必须填写原因");
        LocalDateTime now = clock.now();
        int updated = mapper.decideRequest(id, "CANCELLED", user.id(), comment, now);
        if (updated != 1) {
            throw ApiException.conflict("WORKFLOW_ALREADY_DECIDED", "该申请已被处理");
        }
        mapper.insertAction(id, "CANCEL", comment, null, user.id(), now);
        auditService.record("WORKFLOW_REQUEST_CANCELLED", "WORKFLOW_REQUEST", id,
                Map.of("requestNo", request.requestNo()));
        return get(id);
    }

    private RequestView decide(long id, boolean approved, String rawComment) {
        AppUserDetails user = currentUser();
        RequestRow request = mapper.lockRequest(id);
        if (request == null) {
            throw ApiException.notFound("申请不存在");
        }
        String type = request.requestType();
        requirePermission(user, decisionPermission(type), "WORKFLOW_DECIDE_DENIED",
                "当前账号没有该类申请的批准权限");
        assertNotSelfApproval(request, user);
        if (!"PENDING".equals(request.status())) {
            throw ApiException.conflict("WORKFLOW_ALREADY_DECIDED", "该申请已处理，不能重复审批");
        }
        String comment = trimToNull(rawComment);
        if (!approved && comment == null) {
            throw ApiException.badRequest("驳回时必须填写审批意见");
        }
        Map<String, Object> payload = readPayload(request.payloadJson());
        assertPayloadAccessible(user, payload);
        WorkflowOrderRow lockedOrder = null;
        if (payload.get("orderId") instanceof Number orderId) {
            // Lock and re-check both approval and rejection before changing request state.
            lockedOrder = lockAccessibleOrder(user, orderId.longValue());
        }
        LocalDateTime now = clock.now();
        Map<String, Object> effect = approved
                ? applyApprovedEffect(request, payload, lockedOrder, user, now) : Map.of();
        int updated = mapper.decideRequest(id, approved ? "APPROVED" : "REJECTED",
                user.id(), comment, now);
        if (updated != 1) {
            throw ApiException.conflict("WORKFLOW_ALREADY_DECIDED", "该申请已被其他账号处理");
        }
        if (!effect.isEmpty()) {
            mapper.insertAction(id, "APPROVE", comment, writeJson(effect), user.id(), now);
        } else {
            mapper.insertAction(id, approved ? "APPROVE" : "REJECT", comment, null, user.id(), now);
        }
        auditService.record(approved ? "WORKFLOW_APPROVED" : "WORKFLOW_REJECTED",
                "WORKFLOW_REQUEST", id, Map.of("requestNo", request.requestNo(), "requestType", type));
        return get(id);
    }

    private Map<String, Object> applyApprovedEffect(RequestRow request,
                                                     Map<String, Object> payload,
                                                     WorkflowOrderRow lockedOrder,
                                                     AppUserDetails user,
                                                     LocalDateTime now) {
        String type = request.requestType();
        if ("OVERTIME".equals(type)) {
            String resourceType = text(payload, "resourceType");
            String resourceCode = text(payload, "resourceCode");
            validateResource(resourceType, resourceCode);
            assertResourceAccessible(user, resourceType, resourceCode);
            Map<String, Object> requested = object(payload.get("requested"));
            LocalDateTime start = LocalDateTime.parse(text(requested, "startAt"));
            LocalDateTime end = LocalDateTime.parse(text(requested, "endAt"));
            validateWindow(start, end);
            mapper.insertOvertimeWindow(request.id(), resourceType, resourceCode, start, end,
                    request.title(), user.id(), now);
            return Map.of("resourceWindowId", mapper.lastInsertId(),
                    "resourceType", resourceType,
                    "resourceCode", resourceCode == null ? "ALL" : resourceCode,
                    "startAt", start, "endAt", end);
        }

        long orderId = ((Number) payload.get("orderId")).longValue();
        if (lockedOrder == null || lockedOrder.id() != orderId) {
            throw new IllegalStateException("Order must be locked before applying approval");
        }
        WorkflowOrderRow order = lockedOrder;
        assertOrderMutable(order);
        assertOrderUnchanged(type, order, payload);

        switch (type) {
            case "URGENT" -> {
                int urgentLevel = ((Number) object(payload.get("requested"))
                        .get("urgentLevel")).intValue();
                mapper.updateUrgentLevel(orderId, urgentLevel);
                return Map.of("urgentLevel", urgentLevel,
                        "previousUrgentLevel", order.urgentLevel());
            }
            case "DUE_CHANGE" -> {
                LocalDateTime dueAt = LocalDateTime.parse(
                        text(object(payload.get("requested")), "dueAt"));
                LocalDateTime internalDueAt = dueAt.minusMinutes(order.shippingBufferMinutes());
                mapper.updateDueDates(orderId, dueAt, internalDueAt);
                return Map.of("dueAt", dueAt, "internalDueAt", internalDueAt,
                        "previousDueAt", order.dueAt());
            }
            case "WORKTIME" -> {
                long operationId = ((Number) payload.get("orderOperationId")).longValue();
                WorkflowOperationRow operation = mapper.lockOperation(operationId, orderId);
                if (operation == null) {
                    throw ApiException.conflict("WORKTIME_OPERATION_MISSING", "被调整的工序已不存在");
                }
                Map<String, Object> before = object(payload.get("before"));
                assertSameMinutes(operation, before);
                Map<String, Object> requested = object(payload.get("requested"));
                double setup = ((Number) requested.get("setupMinutes")).doubleValue();
                double unit = ((Number) requested.get("unitMinutes")).doubleValue();
                mapper.updateOperationMinutes(operationId, orderId, setup, unit);
                return Map.of("orderOperationId", operationId,
                        "setupMinutes", setup, "unitMinutes", unit,
                        "previousSetupMinutes", operation.setupMinutes(),
                        "previousUnitMinutes", operation.unitMinutes());
            }
            default -> throw ApiException.badRequest("不支持的申请类型：" + type);
        }
    }

    private void assertOrderUnchanged(String type, WorkflowOrderRow order,
                                      Map<String, Object> payload) {
        Map<String, Object> before = object(payload.get("before"));
        if ("URGENT".equals(type)) {
            int original = ((Number) before.get("urgentLevel")).intValue();
            if (original != order.urgentLevel()) {
                throw ApiException.conflict("WORKFLOW_STALE_ORDER",
                        "申请后订单急单级别已被其他操作修改，请重新发起申请");
            }
        } else if ("DUE_CHANGE".equals(type)) {
            LocalDateTime original = LocalDateTime.parse(text(before, "dueAt"));
            Object originalBuffer = before.get("shippingBufferMinutes");
            Object originalInternal = before.get("internalDueAt");
            boolean bufferChanged = originalBuffer != null
                    && ((Number) originalBuffer).intValue() != order.shippingBufferMinutes();
            boolean internalChanged = originalInternal != null
                    && !LocalDateTime.parse(text(before, "internalDueAt"))
                    .equals(order.internalDueAt());
            if (!original.equals(order.dueAt()) || bufferChanged || internalChanged) {
                throw ApiException.conflict("WORKFLOW_STALE_ORDER",
                        "申请后订单客户交期、发货缓冲或内部截止已被其他操作修改，请重新发起申请");
            }
        }
    }

    private void assertSameMinutes(WorkflowOperationRow operation, Map<String, Object> before) {
        double originalSetup = ((Number) before.get("setupMinutes")).doubleValue();
        double originalUnit = ((Number) before.get("unitMinutes")).doubleValue();
        if (Double.compare(originalSetup, operation.setupMinutes()) != 0
                || Double.compare(originalUnit, operation.unitMinutes()) != 0) {
            throw ApiException.conflict("WORKFLOW_STALE_WORKTIME",
                    "申请后工序定额已被其他操作修改，请重新发起申请");
        }
    }

    private boolean canView(AppUserDetails user, RequestRow row,
                            Map<String, Set<String>> personLines) {
        return canViewRequest(user, row.requestType(), row.requestedBy(), row.decidedBy(),
                row.payloadJson(), personLines);
    }

    /**
     * Same object-level visibility rule for request lists and alert cards.
     * Participation history is visible to requesters and past deciders; other users
     * need a view/decision permission and current order/resource line access.
     */
    public boolean canViewRequest(AppUserDetails user, String requestType, long requestedBy,
                                  Long decidedBy, String payloadJson,
                                  Map<String, Set<String>> personLines) {
        if (requestedBy == user.id()
                || (decidedBy != null && decidedBy == user.id())) {
            return true;
        }
        try {
            if (!user.hasPermission(viewPermission(requestType))
                    && !user.hasPermission(decisionPermission(requestType))) {
                return false;
            }
            assertPayloadAccessible(user, readPayload(payloadJson), personLines);
            return true;
        } catch (ApiException | IllegalArgumentException ex) {
            return false;
        }
    }

    private void assertPayloadAccessible(AppUserDetails user, Map<String, Object> payload) {
        assertPayloadAccessible(user, payload, null);
    }

    private void assertPayloadAccessible(AppUserDetails user, Map<String, Object> payload,
                                         Map<String, Set<String>> personLines) {
        if (payload.get("orderId") != null) {
            long orderId = ((Number) payload.get("orderId")).longValue();
            OrderScope order = orderAccess.requireOrder(orderId);
            if (!rbacService.canAccessLine(user, order.lineCode())) {
                throw ApiException.forbidden("WORKFLOW_ORDER_SCOPE_DENIED",
                        "当前账号无权处理其他产线订单的申请");
            }
            return;
        }
        String resourceType = text(payload, "resourceType");
        String resourceCode = text(payload, "resourceCode");
        assertResourceAccessible(user, resourceType, resourceCode, personLines);
    }

    private void assertResourceAccessible(AppUserDetails user,
                                          String resourceType, String resourceCode) {
        assertResourceAccessible(user, resourceType, resourceCode, null);
    }

    private void assertResourceAccessible(AppUserDetails user,
                                          String resourceType, String resourceCode,
                                          Map<String, Set<String>> personLines) {
        if ("ALL".equals(resourceType)) {
            if (!"ALL".equals(user.dataScope())) {
                throw ApiException.forbidden("WORKFLOW_RESOURCE_SCOPE_DENIED",
                        "全厂加班只能由全厂数据范围的账号申请或审批");
            }
            return;
        }
        if ("ALL".equals(user.dataScope())) {
            return;
        }
        boolean accessible = switch (resourceType) {
            case "EQUIPMENT" -> mapper.selectEquipmentLines(resourceCode).stream()
                    .anyMatch(line -> rbacService.canAccessLine(user, line));
            case "PERSON" -> lineAccess.canAccessPerson(user, resourceCode,
                    personLines == null ? lineAccess.personLineIndex() : personLines);
            case "GROUP" -> rbacService.canAccessLine(user, mapper.selectGroupLine(resourceCode));
            default -> false;
        };
        if (!accessible) {
            throw ApiException.forbidden("WORKFLOW_RESOURCE_SCOPE_DENIED",
                    "当前账号无权处理该产线资源的加班申请");
        }
    }

    private String visiblePersonLine(AppUserDetails user, String groupLine, String personCode,
                                     Map<String, Set<String>> personLines) {
        if (rbacService.canAccessLine(user, groupLine)) {
            return groupLine;
        }
        return personLines.getOrDefault(personCode, Set.of()).stream()
                .filter(line -> rbacService.canAccessLine(user, line))
                .sorted()
                .findFirst()
                .orElse(null);
    }

    private void validateResource(String resourceType, String resourceCode) {
        boolean active = switch (resourceType) {
            case "ALL" -> true;
            case "EQUIPMENT" -> mapper.activeEquipment(resourceCode) != null;
            case "PERSON" -> mapper.activePerson(resourceCode) != null;
            case "GROUP" -> mapper.activeGroup(resourceCode) != null;
            default -> false;
        };
        if (!active) {
            throw ApiException.badRequest("加班资源不存在、已停用或类型不正确");
        }
        if ("GROUP".equals(resourceType) && mapper.selectGroupPersonCodes(resourceCode).isEmpty()) {
            throw ApiException.conflict("WORKFLOW_RESOURCE_EMPTY", "该班组没有可加班的在职人员");
        }
    }

    private void assertNotSelfApproval(RequestRow request, AppUserDetails user) {
        if (request.requestedBy() == user.id()
                && !settingsService.getBoolean("workflow.allow_self", false)) {
            throw ApiException.forbidden("WORKFLOW_SELF_APPROVAL_DENIED",
                    "申请人不能审批自己的申请");
        }
    }

    /** Re-check the current line after locking: order line changes may race the initial read. */
    private WorkflowOrderRow lockAccessibleOrder(AppUserDetails user, long orderId) {
        WorkflowOrderRow order = mapper.lockOrder(orderId);
        if (order == null) {
            throw ApiException.notFound("订单不存在");
        }
        if (!rbacService.canAccessLine(user, order.lineCode())) {
            throw ApiException.forbidden("WORKFLOW_ORDER_SCOPE_DENIED",
                    "当前账号无权处理其他产线订单的申请");
        }
        return order;
    }

    private void assertOrderMutable(WorkflowOrderRow order) {
        if (Set.of("COMPLETED", "CANCELLED").contains(order.status())) {
            throw ApiException.conflict("WORKFLOW_ORDER_CLOSED", "已完成或已取消订单不能发起该变更");
        }
    }

    private void validateWindow(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null || !end.isAfter(start)) {
            throw ApiException.badRequest("加班开始和结束时间不完整，或结束时间未晚于开始时间");
        }
    }

    private double validateMinutes(Double value, String label) {
        if (!Double.isFinite(value) || value < 0 || value > 1_000_000) {
            throw ApiException.badRequest(label + "必须在 0—1000000 分钟之间");
        }
        return value;
    }

    private String createPermission(String type) {
        return switch (type) {
            case "URGENT", "DUE_CHANGE" -> "order:edit";
            case "OVERTIME" -> "exception:edit";
            case "WORKTIME" -> "process:edit";
            default -> throw new IllegalArgumentException(type);
        };
    }

    private String decisionPermission(String type) {
        return switch (type) {
            case "URGENT" -> "urgent:decide";
            case "OVERTIME" -> "overtime:approve";
            case "WORKTIME" -> "worktime:approve";
            case "DUE_CHANGE" -> "due:change";
            default -> throw ApiException.badRequest("未知申请类型：" + type);
        };
    }

    private String viewPermission(String type) {
        return switch (type) {
            case "URGENT", "DUE_CHANGE" -> "order:view";
            case "OVERTIME" -> "exception:view";
            case "WORKTIME" -> "process:edit";
            default -> "order:view";
        };
    }

    private void requirePermission(AppUserDetails user, String permission,
                                   String code, String message) {
        if (!user.hasPermission(permission)) {
            throw ApiException.forbidden(code, message);
        }
    }

    private String normalizeType(String rawType, boolean required) {
        String value = trimToNull(rawType);
        if (value == null) {
            if (required) {
                throw ApiException.badRequest("请选择申请类型");
            }
            return null;
        }
        value = value.toUpperCase(Locale.ROOT);
        if (!TYPES.contains(value)) {
            throw ApiException.badRequest("申请类型不正确");
        }
        return value;
    }

    private String normalizeStatus(String rawStatus) {
        String value = trimToNull(rawStatus);
        if (value == null) {
            return null;
        }
        value = value.toUpperCase(Locale.ROOT);
        if (!Set.of("PENDING", "APPROVED", "REJECTED", "CANCELLED").contains(value)) {
            throw ApiException.badRequest("申请状态不正确");
        }
        return value;
    }

    private String normalizeResourceType(String rawType) {
        String value = requiredText(rawType, "请选择加班资源类型").toUpperCase(Locale.ROOT);
        if (!RESOURCE_TYPES.contains(value)) {
            throw ApiException.badRequest("加班资源类型必须是 ALL、EQUIPMENT、PERSON 或 GROUP");
        }
        return value;
    }

    private RequestRow requireRequest(long id) {
        RequestRow row = mapper.selectRequest(id);
        if (row == null) {
            throw ApiException.notFound("申请不存在");
        }
        return row;
    }

    private RequestView toView(RequestRow row, boolean includeActions) {
        List<ActionView> actions = includeActions
                ? mapper.selectActions(row.id()).stream().map(action -> new ActionView(
                        action.id(), action.action(), action.comment(),
                        action.detailJson() == null ? null : readJson(action.detailJson()),
                        action.actorUserId() == null ? 0 : action.actorUserId(),
                        action.actorName(), action.createdAt())).toList()
                : List.of();
        return new RequestView(row.id(), row.requestNo(), row.requestType(), row.entityType(),
                row.entityId(), row.title(), readPayload(row.payloadJson()), row.status(),
                row.requestedBy(), row.requestedByName(), row.decidedBy(), row.decidedByName(),
                row.decidedAt(), row.decisionComment(), row.createdAt(), row.updatedAt(), actions);
    }

    private Map<String, Object> readPayload(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Workflow payload is not valid JSON", ex);
        }
    }

    private Map<String, Object> readJson(String json) {
        return readPayload(json);
    }

    private RequestView replayRequest(IdempotencyRow existing, String requestHash) {
        if (existing.requestHash() == null || !existing.requestHash().equals(requestHash)) {
            throw ApiException.conflict("WORKFLOW_REQUEST_KEY_CONFLICT",
                    "该申请幂等键已用于内容不同的申请，请刷新后重新提交");
        }
        return get(existing.id());
    }

    private String requestHash(CreateRequest request, String normalizedType) {
        Map<String, Object> canonical = objectMapper.convertValue(request, MAP_TYPE);
        canonical.remove("requestKey");
        canonical.put("requestType", normalizedType);
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(canonical);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Could not fingerprint workflow request", ex);
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize workflow payload", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalStateException("Workflow payload object is missing");
        }
        return (Map<String, Object>) map;
    }

    private String text(Map<String, Object> object, String key) {
        Object value = object.get(key);
        return value == null ? null : value.toString();
    }

    private AppUserDetails currentUser() {
        return CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
    }

    private String requiredText(String value, String message) {
        String result = trimToNull(value);
        if (result == null) {
            throw ApiException.badRequest(message);
        }
        return result;
    }

    private String requireTitle(String value) {
        if (value == null || value.length() > 256) {
            throw ApiException.badRequest("申请标题不能为空且不能超过 256 个字符");
        }
        return value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
