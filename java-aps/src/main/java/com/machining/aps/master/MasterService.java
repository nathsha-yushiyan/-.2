package com.machining.aps.master;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.common.LineAccess;
import com.machining.aps.master.MasterViews.EquipmentResource;
import com.machining.aps.master.MasterViews.EquipmentRow;
import com.machining.aps.master.MasterViews.GroupEfficiency;
import com.machining.aps.master.MasterViews.PersonEquipmentLink;
import com.machining.aps.master.MasterViews.PersonResource;
import com.machining.aps.master.MasterViews.PersonRow;
import com.machining.aps.master.MasterViews.ResourceDirectory;
import com.machining.aps.master.MasterViews.RouteOperation;
import com.machining.aps.master.MasterViews.RouteSummary;
import com.machining.aps.master.MasterViews.WorkGroup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class MasterService {
    private final MasterMapper mapper;
    private final ChangeoverRuleMapper changeoverRuleMapper;
    private final BusinessClock clock;
    private final AuditService auditService;
    private final ProductionLinePolicy productionLinePolicy;
    private final LineAccess lineAccess;

    public MasterService(MasterMapper mapper, ChangeoverRuleMapper changeoverRuleMapper,
                         BusinessClock clock, AuditService auditService,
                         ProductionLinePolicy productionLinePolicy, LineAccess lineAccess) {
        this.mapper = mapper;
        this.changeoverRuleMapper = changeoverRuleMapper;
        this.clock = clock;
        this.auditService = auditService;
        this.productionLinePolicy = productionLinePolicy;
        this.lineAccess = lineAccess;
    }

    public List<LineTemplate> lines() {
        List<LineTemplate> lines = mapper.findActiveLines();
        AppUserDetails user = lineAccess.requireUser();
        if (lineAccess.allLines(user)) {
            return lines;
        }
        return lines.stream()
                .filter(line -> lineAccess.canAccess(user, line.code()))
                .toList();
    }

    // ---- 换型矩阵（#59：changeover_rule CRUD；只停用不删除）----

    public List<ChangeoverRuleDtos.RuleView> changeoverRules(boolean includeInactive) {
        return includeInactive ? changeoverRuleMapper.findAllRules()
                : changeoverRuleMapper.findActiveRules();
    }

    @Transactional
    public ChangeoverRuleDtos.RuleView createChangeoverRule(ChangeoverRuleDtos.RuleRequest request) {
        requireGlobalMasterAdministrator("新建全局换型规则");
        String fromFamily = normalizeFamily(request.fromFamily());
        String toFamily = normalizeFamily(request.toFamily());
        int minutes = requireMinutes(request.changeoverMinutes());
        if (fromFamily.equals(toFamily)) {
            throw ApiException.badRequest("同族之间不需要配置换型规则（同族连排零加时）");
        }
        if (changeoverRuleMapper.findIdByFamilies(fromFamily, toFamily) != null) {
            throw ApiException.conflict("CHANGEOVER_RULE_EXISTS",
                    "该准备族组合的换型规则已存在，请直接编辑现有规则");
        }
        boolean active = request.active() == null || request.active();
        changeoverRuleMapper.insert(fromFamily, toFamily, minutes, active);
        Long id = changeoverRuleMapper.findIdByFamilies(fromFamily, toFamily);
        auditService.record("CHANGEOVER_RULE_CREATED", "CHANGEOVER_RULE", id,
                Map.of("fromFamily", fromFamily, "toFamily", toFamily,
                        "changeoverMinutes", minutes, "active", active));
        return changeoverRuleMapper.findById(id);
    }

    @Transactional
    public ChangeoverRuleDtos.RuleView updateChangeoverRule(long id,
                                                            ChangeoverRuleDtos.RuleRequest request) {
        requireGlobalMasterAdministrator("修改全局换型规则");
        ChangeoverRuleDtos.RuleView existing = changeoverRuleMapper.findById(id);
        if (existing == null) {
            throw ApiException.notFound("换型规则不存在");
        }
        String fromFamily = normalizeFamily(request.fromFamily());
        String toFamily = normalizeFamily(request.toFamily());
        int minutes = requireMinutes(request.changeoverMinutes());
        if (fromFamily.equals(toFamily)) {
            throw ApiException.badRequest("同族之间不需要配置换型规则（同族连排零加时）");
        }
        if (!fromFamily.equals(existing.fromFamily()) || !toFamily.equals(existing.toFamily())) {
            Long duplicate = changeoverRuleMapper.findIdByFamilies(fromFamily, toFamily);
            if (duplicate != null && duplicate != id) {
                throw ApiException.conflict("CHANGEOVER_RULE_EXISTS",
                        "该准备族组合的换型规则已存在，请直接编辑现有规则");
            }
            // 族组合是规则的业务键：暂不支持通过编辑改键，避免误覆盖既有矩阵。
            throw ApiException.badRequest("不能修改准备族组合；请停用原规则后新建");
        }
        boolean active = request.active() == null || request.active();
        changeoverRuleMapper.update(id, minutes, active);
        auditService.record("CHANGEOVER_RULE_UPDATED", "CHANGEOVER_RULE", id,
                Map.of("fromFamily", fromFamily, "toFamily", toFamily,
                        "changeoverMinutes", minutes, "active", active,
                        "previousMinutes", existing.changeoverMinutes(),
                        "previousActive", existing.active()));
        return changeoverRuleMapper.findById(id);
    }

    private static String normalizeFamily(String value) {
        String trimmed = value == null ? null : value.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            throw ApiException.badRequest("请填写准备族编号");
        }
        return trimmed;
    }

    private static int requireMinutes(Integer minutes) {
        if (minutes == null || minutes < 0) {
            throw ApiException.badRequest("换型分钟数必须是不小于 0 的整数");
        }
        return minutes;
    }

    public List<RouteTemplate> routes(String lineCode) {
        String normalizedLine = blankToNull(lineCode);
        AppUserDetails user = lineAccess.requireUser();
        if (normalizedLine != null) {
            productionLinePolicy.requireAccessibleLine(normalizedLine);
        }
        return routesInternal(normalizedLine).stream()
                .filter(route -> normalizedLine != null
                        || lineAccess.allLines(user)
                        || lineAccess.canAccess(user, route.lineCode()))
                .toList();
    }

    private List<RouteTemplate> routesInternal(String lineCode) {
        String normalizedLine = blankToNull(lineCode);
        List<RouteTemplate> result = new ArrayList<>();
        for (RouteSummary route : mapper.findActiveRoutes(normalizedLine)) {
            List<RouteOperation> operations = mapper.findRouteOperations(route.code());
            result.add(new RouteTemplate(route.code(), route.lineCode(), route.productName(),
                    route.label(), operations.stream()
                    .map(op -> new RouteTemplate.OperationTemplate(op.seqNo(), op.operationName(),
                            op.operationGroup(), op.designatedEquipmentCode(),
                            op.setupMinutes(), op.unitMinutes()))
                    .toList()));
        }
        return result;
    }

    @Transactional
    public RouteTemplate updateRouteLine(String routeCode, RouteLineRequest request) {
        RouteSummary existing = mapper.findActiveRouteByCode(routeCode);
        if (existing == null) {
            throw ApiException.notFound("工艺路线不存在或已停用");
        }
        String targetLine = request.lineCode().trim();
        productionLinePolicy.requireAccessibleLine(existing.lineCode());
        productionLinePolicy.validateTargetChange(existing.lineCode(), targetLine);
        int changed = mapper.updateRouteLine(routeCode, targetLine);
        if (changed != 1) {
            throw ApiException.conflict("ROUTE_CHANGED", "工艺路线已发生变化，请刷新后重试");
        }
        auditService.record("ROUTE_LINE_UPDATED", "PROCESS_ROUTE", routeCode,
                Map.of("previousLineCode", existing.lineCode(), "lineCode", targetLine,
                        "orderSnapshotsChanged", false));
        return routesInternal(null).stream()
                .filter(route -> route.code().equals(routeCode))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Route disappeared after update"));
    }

    @Transactional
    public RouteTemplate updateRouteHours(String routeCode, RouteHoursRequest request) {
        RouteSummary existing = mapper.findActiveRouteByCode(routeCode);
        if (existing == null) {
            throw ApiException.notFound("工艺路线不存在或已停用");
        }
        productionLinePolicy.requireAccessibleLine(existing.lineCode());
        // 先取一次现有工序：请求未带 designatedEquipmentCode（null）时保持原值，
        // 空串表示显式清除指定机台。
        Map<Integer, String> currentDesignations = new LinkedHashMap<>();
        for (RouteOperation op : mapper.findRouteOperations(routeCode)) {
            currentDesignations.put(op.seqNo(), op.designatedEquipmentCode());
        }
        Set<Integer> sequenceSet = new HashSet<>();
        List<Map<String, Object>> designatedChanges = new ArrayList<>();
        for (RouteHoursRequest.OperationHours operation : request.operations()) {
            if (!sequenceSet.add(operation.seqNo())) {
                throw ApiException.badRequest("同一工序不能重复提交");
            }
            // null = 调用方未提交该字段，保持不变；空白串 = 显式取消指定。
            String designatedEquipment = operation.designatedEquipmentCode() == null
                    ? currentDesignations.get(operation.seqNo())
                    : blankToNull(operation.designatedEquipmentCode());
            if (designatedEquipment != null) {
                EquipmentRow equipment = mapper.findEquipmentByCode(designatedEquipment);
                if (equipment == null) {
                    throw ApiException.badRequest("指定机台不存在：" + designatedEquipment);
                }
                if (!equipment.active()) {
                    throw ApiException.badRequest("指定机台已停用：" + designatedEquipment);
                }
                lineAccess.assertEquipmentAccessible(lineAccess.requireUser(), designatedEquipment);
            }
            String previous = currentDesignations.get(operation.seqNo());
            int changed = mapper.updateOperationHours(routeCode, operation.seqNo(),
                    operation.setupMinutes(), operation.unitMinutes(), designatedEquipment);
            if (changed != 1) {
                throw ApiException.conflict("ROUTE_OPERATION_CHANGED",
                        "工序已发生变化，请刷新后重新提交");
            }
            if (!java.util.Objects.equals(previous, designatedEquipment)) {
                designatedChanges.add(Map.of(
                        "seqNo", operation.seqNo(),
                        "from", previous == null ? "" : previous,
                        "to", designatedEquipment == null ? "" : designatedEquipment));
            }
        }
        auditService.record("ROUTE_HOURS_UPDATED", "PROCESS_ROUTE", routeCode,
                Map.of("operationCount", request.operations().size(),
                        "designatedChanges", designatedChanges));
        return routesInternal(null).stream()
                .filter(route -> route.code().equals(routeCode))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Route disappeared after update"));
    }

    public ResourceDirectory resources() {
        return resources(false);
    }

    public ResourceDirectory resources(boolean includeInactive) {
        AppUserDetails user = lineAccess.requireUser();
        boolean allLines = lineAccess.allLines(user);
        boolean selfRelated = !allLines && ("SELF".equals(user.dataScope())
                || "LINE_SELF".equals(user.dataScope()));
        Map<String, Set<String>> scopeEquipmentLines = lineAccess.equipmentLineIndex();
        Map<String, Set<String>> scopePersonLines = lineAccess.personLineIndex();
        Set<String> ownEquipmentCodes = new HashSet<>();
        if (selfRelated && user.personCode() != null) {
            for (PersonEquipmentLink link : mapper.findAllPersonEquipmentLinks()) {
                if (user.personCode().equals(link.personCode())) {
                    ownEquipmentCodes.add(link.equipmentCode());
                }
            }
        }
        PersonRow ownPerson = selfRelated && user.personCode() != null
                ? mapper.findPersonByCode(user.personCode()) : null;
        boolean canReadCertificates = user.hasPermission("master:edit");

        Map<String, List<String>> equipmentLines = new LinkedHashMap<>();
        (includeInactive ? mapper.findAllEquipmentLines() : mapper.findEquipmentLines()).forEach(link ->
                equipmentLines.computeIfAbsent(link.equipmentCode(), ignored -> new ArrayList<>())
                        .add(link.lineCode()));

        Map<String, List<GroupEfficiency>> efficiencies = new LinkedHashMap<>();
        mapper.findAllEfficiencies().forEach(row -> efficiencies
                .computeIfAbsent(row.equipmentCode(), ignored -> new ArrayList<>())
                .add(new GroupEfficiency(row.operationGroup(), row.efficiency(), row.batchCapacity())));

        List<EquipmentResource> equipment = new ArrayList<>();
        for (EquipmentRow row : includeInactive ? mapper.findAllEquipment() : mapper.findActiveEquipment()) {
            if (!allLines
                    && !lineAccess.canAccessEquipment(user, row.code(), scopeEquipmentLines)
                    && !(selfRelated && ownEquipmentCodes.contains(row.code()))) {
                continue;
            }
            equipment.add(new EquipmentResource(row.code(), row.name(), row.machineGroup(),
                    row.spec(), row.maxSize(),
                    equipmentLines.getOrDefault(row.code(), List.of()),
                    row.precisionLevel(), row.parallelCapacity(), row.active(),
                    efficiencies.getOrDefault(row.code(), List.of())));
        }

        Map<String, List<String>> qualifications = new LinkedHashMap<>();
        (includeInactive ? mapper.findAllPersonEquipmentLinks() : mapper.findPersonEquipmentLinks())
                .forEach(link -> qualifications.computeIfAbsent(link.personCode(), ignored -> new ArrayList<>())
                        .add(link.equipmentCode()));
        List<PersonResource> people = new ArrayList<>();
        for (PersonRow row : includeInactive ? mapper.findAllPeople() : mapper.findActivePeople()) {
            if (!allLines && !lineAccess.canAccessPerson(user, row.code(), scopePersonLines)) {
                continue;
            }
            people.add(new PersonResource(row.code(), row.name(), row.skillLevel(),
                    qualifications.getOrDefault(row.code(), List.of()), row.groupCode(),
                    canReadCertificates ? row.certificateNo() : null,
                    canReadCertificates ? row.certificateValidUntil() : null,
                    canReadCertificates ? row.independentSince() : null, row.active()));
        }
        List<WorkGroup> workGroups = mapper.findAllWorkGroups().stream()
                .filter(group -> includeInactive || group.active())
                .filter(group -> allLines || lineAccess.canAccess(user, group.lineCode())
                        || (ownPerson != null && group.code().equals(ownPerson.groupCode())))
                .toList();
        List<LineTemplate> lines = (includeInactive ? mapper.findAllLines() : mapper.findActiveLines())
                .stream()
                .filter(line -> allLines || lineAccess.canAccess(user, line.code()))
                .toList();
        return new ResourceDirectory(equipment, people, lines, workGroups, clock.now());
    }

    @Transactional
    public ResourceDirectory createLine(ResourceAdminRequests.LineRequest request) {
        requireGlobalMasterAdministrator("新建产线");
        String code = requiredCode(request.code(), "产线编号");
        if (mapper.countLine(code) > 0) {
            throw ApiException.conflict("LINE_EXISTS", "产线编号已存在：" + code);
        }
        mapper.insertLine(code, request.name().trim(), request.shortName().trim(),
                blankToNull(request.description()), request.color().trim(), request.active());
        auditService.record("LINE_CREATED", "PRODUCTION_LINE", code,
                Map.of("name", request.name().trim(), "active", request.active()));
        return resources(true);
    }

    @Transactional
    public ResourceDirectory updateLine(String code, ResourceAdminRequests.LineUpdateRequest request) {
        String normalizedCode = requiredCode(code, "产线编号");
        LineTemplate existing = mapper.findLineByCode(normalizedCode);
        if (existing == null) {
            throw ApiException.notFound("产线不存在");
        }
        lineAccess.assertCanAccess(lineAccess.requireUser(), existing.code());
        mapper.updateLine(normalizedCode, request.name().trim(), request.shortName().trim(),
                blankToNull(request.description()), request.color().trim(), request.active());
        auditService.record("LINE_UPDATED", "PRODUCTION_LINE", normalizedCode,
                Map.of("name", request.name().trim(), "active", request.active(),
                        "previousName", existing.name(), "previousActive", existing.active()));
        return resources(true);
    }

    @Transactional
    public ResourceDirectory createEquipment(ResourceAdminRequests.EquipmentRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        String code = requiredCode(request.code(), "设备编号");
        if (mapper.countEquipment(code) > 0) {
            throw ApiException.conflict("EQUIPMENT_EXISTS", "设备编号已存在：" + code);
        }
        Set<String> requestedLines = validateEquipment(request);
        requireAllManageableLines(user, requestedLines, "设备");
        mapper.insertEquipment(code, request.name().trim(), request.machineGroup().trim(),
                blankToNull(request.spec()), request.maxSize().trim(), request.precisionLevel(),
                request.parallelCapacity(), request.active());
        replaceEquipmentChildren(code, request);
        auditService.record("EQUIPMENT_CREATED", "EQUIPMENT", code,
                Map.of("active", request.active(), "lineCount", size(request.lineCodes()),
                        "efficiencyCount", size(request.efficiencies())));
        return resources(true);
    }

    @Transactional
    public ResourceDirectory updateEquipment(String code, ResourceAdminRequests.EquipmentRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        String normalizedCode = requiredCode(code, "设备编号");
        if (mapper.findEquipmentByCode(normalizedCode) == null) {
            throw ApiException.notFound("设备不存在");
        }
        Set<String> existingLines = lineAccess.equipmentLineIndex()
                .getOrDefault(normalizedCode, Set.of());
        requireAllManageableLines(user, existingLines, "设备");
        Set<String> requestedLines = validateEquipment(request);
        requireAllManageableLines(user, requestedLines, "设备");
        mapper.updateEquipment(normalizedCode, request.name().trim(), request.machineGroup().trim(),
                blankToNull(request.spec()), request.maxSize().trim(), request.precisionLevel(),
                request.parallelCapacity(), request.active());
        replaceEquipmentChildren(normalizedCode, request);
        auditService.record("EQUIPMENT_UPDATED", "EQUIPMENT", normalizedCode,
                Map.of("active", request.active(), "lineCount", size(request.lineCodes()),
                        "efficiencyCount", size(request.efficiencies())));
        return resources(true);
    }

    @Transactional
    public ResourceDirectory createPerson(ResourceAdminRequests.PersonRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        String code = requiredCode(request.code(), "人员编号");
        if (mapper.countPerson(code) > 0) {
            throw ApiException.conflict("PERSON_EXISTS", "人员编号已存在：" + code);
        }
        validatePerson(request, user);
        mapper.insertPerson(code, request.name().trim(), blankToNull(request.skillLevel()),
                blankToNull(request.groupCode()), blankToNull(request.certificateNo()),
                request.certificateValidUntil(), request.independentSince(), request.active());
        replacePersonQualifications(code, request.equipmentCodes());
        auditService.record("PERSON_CREATED", "PERSON", code,
                Map.of("active", request.active(),
                        "qualificationCount", size(request.equipmentCodes())));
        return resources(true);
    }

    @Transactional
    public ResourceDirectory updatePerson(String code, ResourceAdminRequests.PersonRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        String normalizedCode = requiredCode(code, "人员编号");
        if (mapper.findPersonByCode(normalizedCode) == null) {
            throw ApiException.notFound("人员不存在");
        }
        Set<String> existingLines = lineAccess.personLineIndex()
                .getOrDefault(normalizedCode, Set.of());
        requireAllManageableLines(user, existingLines, "人员");
        validatePerson(request, user);
        mapper.updatePerson(normalizedCode, request.name().trim(), blankToNull(request.skillLevel()),
                blankToNull(request.groupCode()), blankToNull(request.certificateNo()),
                request.certificateValidUntil(), request.independentSince(), request.active());
        replacePersonQualifications(normalizedCode, request.equipmentCodes());
        auditService.record("PERSON_UPDATED", "PERSON", normalizedCode,
                Map.of("active", request.active(),
                        "qualificationCount", size(request.equipmentCodes())));
        return resources(true);
    }

    @Transactional
    public ResourceDirectory createWorkGroup(ResourceAdminRequests.WorkGroupRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        String code = requiredCode(request.code(), "班组编号");
        if (mapper.countWorkGroup(code) > 0) {
            throw ApiException.conflict("WORK_GROUP_EXISTS", "班组编号已存在：" + code);
        }
        String lineCode = validateWorkGroupLine(request.lineCode(), user);
        mapper.insertWorkGroup(code, request.name().trim(), lineCode, request.active());
        auditService.record("WORK_GROUP_CREATED", "WORK_GROUP", code,
                Map.of("active", request.active()));
        return resources(true);
    }

    @Transactional
    public ResourceDirectory updateWorkGroup(String code, ResourceAdminRequests.WorkGroupRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        String normalizedCode = requiredCode(code, "班组编号");
        WorkGroup existing = mapper.findWorkGroupByCode(normalizedCode);
        if (existing == null) {
            throw ApiException.notFound("班组不存在");
        }
        requireAllManageableLines(user,
                existing.lineCode() == null ? Set.of() : Set.of(existing.lineCode()), "班组");
        String lineCode = validateWorkGroupLine(request.lineCode(), user);
        mapper.updateWorkGroup(normalizedCode, request.name().trim(), lineCode, request.active());
        auditService.record("WORK_GROUP_UPDATED", "WORK_GROUP", normalizedCode,
                Map.of("active", request.active()));
        return resources(true);
    }

    private Set<String> validateEquipment(ResourceAdminRequests.EquipmentRequest request) {
        Set<String> lines = new HashSet<>();
        if (request.lineCodes() != null) {
            for (String rawLine : request.lineCodes()) {
                String line = blankToNull(rawLine);
                if (line == null || !lines.add(line)) {
                    if (line != null) {
                        throw ApiException.badRequest("产线不能重复提交：" + line);
                    }
                    continue;
                }
                if (mapper.countLine(line) == 0) {
                    throw ApiException.badRequest("产线不存在：" + line);
                }
            }
        }
        Set<String> operationGroups = new HashSet<>();
        if (request.efficiencies() != null) {
            for (ResourceAdminRequests.GroupEfficiencyRequest efficiency : request.efficiencies()) {
                String group = blankToNull(efficiency.operationGroup());
                if (group == null) {
                    throw ApiException.badRequest("效率工序组不能为空");
                }
                if (!operationGroups.add(group)) {
                    throw ApiException.badRequest("同一工序组不能重复配置效率：" + group);
                }
            }
        }
        return lines;
    }

    private void replaceEquipmentChildren(String code, ResourceAdminRequests.EquipmentRequest request) {
        mapper.deleteEquipmentLines(code);
        Set<String> lines = new HashSet<>();
        if (request.lineCodes() != null) {
            for (String rawLine : request.lineCodes()) {
                String line = blankToNull(rawLine);
                if (line != null && lines.add(line)) {
                    mapper.insertEquipmentLine(code, line);
                }
            }
        }
        mapper.deleteEfficiencies(code);
        Set<String> groups = new HashSet<>();
        if (request.efficiencies() != null) {
            for (ResourceAdminRequests.GroupEfficiencyRequest efficiency : request.efficiencies()) {
                String group = efficiency.operationGroup().trim();
                if (groups.add(group)) {
                    mapper.insertEfficiency(code, group, efficiency.efficiency(),
                            efficiency.batchCapacity());
                }
            }
        }
    }

    private void validatePerson(ResourceAdminRequests.PersonRequest request, AppUserDetails user) {
        String groupCode = blankToNull(request.groupCode());
        WorkGroup group = null;
        if (groupCode != null) {
            group = mapper.findWorkGroupByCode(groupCode);
            if (group == null) {
                throw ApiException.badRequest("班组不存在：" + groupCode);
            }
            if (!lineAccess.allLines(user)) {
                if (group.lineCode() == null) {
                    throw inaccessibleMasterResource("班组", groupCode);
                }
                lineAccess.assertCanAccess(user, group.lineCode());
            }
        }
        Set<String> equipmentCodes = new HashSet<>();
        if (request.equipmentCodes() != null) {
            for (String rawEquipment : request.equipmentCodes()) {
                String equipment = blankToNull(rawEquipment);
                if (equipment == null) {
                    continue;
                }
                if (!equipmentCodes.add(equipment)) {
                    throw ApiException.badRequest("资格设备不能重复提交：" + equipment);
                }
                if (mapper.countEquipment(equipment) == 0) {
                    throw ApiException.badRequest("设备不存在：" + equipment);
                }
                lineAccess.assertEquipmentAccessible(user, equipment);
            }
        }
        if (!lineAccess.allLines(user) && group == null && equipmentCodes.isEmpty()) {
            throw inaccessibleMasterResource("人员", null);
        }
    }

    private void replacePersonQualifications(String personCode, List<String> equipmentCodes) {
        mapper.deletePersonEquipment(personCode);
        Set<String> unique = new HashSet<>();
        if (equipmentCodes != null) {
            for (String rawEquipment : equipmentCodes) {
                String equipment = blankToNull(rawEquipment);
                if (equipment != null && unique.add(equipment)) {
                    mapper.insertPersonEquipment(personCode, equipment);
                }
            }
        }
    }

    private String validateWorkGroupLine(String rawLine, AppUserDetails user) {
        String line = blankToNull(rawLine);
        if (line != null && mapper.countLine(line) == 0) {
            throw ApiException.badRequest("产线不存在：" + line);
        }
        if (!lineAccess.allLines(user)) {
            if (line == null) {
                throw inaccessibleMasterResource("班组", null);
            }
            lineAccess.assertCanAccess(user, line);
        }
        return line;
    }

    private void requireAllManageableLines(AppUserDetails user, Collection<String> lines,
                                           String resourceType) {
        if (lineAccess.allLines(user)) {
            return;
        }
        if (lines == null || lines.isEmpty()) {
            throw inaccessibleMasterResource(resourceType, null);
        }
        for (String line : lines) {
            lineAccess.assertCanAccess(user, line);
        }
    }

    private ApiException inaccessibleMasterResource(String resourceType, String resourceCode) {
        String suffix = resourceCode == null ? "未关联可管理产线" : "无权访问该关联产线";
        return ApiException.forbidden("MASTER_RESOURCE_SCOPE_DENIED",
                "当前账号无权修改该" + resourceType + "：" + suffix);
    }

    private void requireGlobalMasterAdministrator(String action) {
        AppUserDetails user = lineAccess.requireUser();
        if (!lineAccess.allLines(user)) {
            throw ApiException.forbidden("GLOBAL_MASTER_SCOPE_DENIED",
                    action + "仅允许全厂数据范围的主数据管理员执行");
        }
    }

    private static String requiredCode(String rawCode, String label) {
        String code = blankToNull(rawCode);
        if (code == null) {
            throw ApiException.badRequest(label + "不能为空");
        }
        return code;
    }

    private static int size(List<?> values) {
        return values == null ? 0 : values.size();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
