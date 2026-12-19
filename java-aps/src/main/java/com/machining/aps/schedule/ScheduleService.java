package com.machining.aps.schedule;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.OrderDataScope;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.schedule.ScheduleDtos.DetailView;
import com.machining.aps.schedule.ScheduleDtos.MetricsView;
import com.machining.aps.schedule.ScheduleDtos.OrderOutcomeView;
import com.machining.aps.schedule.ScheduleDtos.PreviewRequest;
import com.machining.aps.schedule.ScheduleDtos.RunView;
import com.machining.aps.schedule.ScheduleDtos.TaskLockRequest;
import com.machining.aps.schedule.ScheduleDtos.TaskLockView;
import com.machining.aps.schedule.ScheduleDtos.TaskView;
import com.machining.aps.schedule.ScheduleDtos.UrgentImpactView;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioAppliedChange;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioChangeRequest;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioOperationOption;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioOptionsView;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioOrderOption;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioRequest;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioResourceOption;
import com.machining.aps.schedule.ScheduleScenarioDtos.ScenarioResultView;
import com.machining.aps.schedule.ScheduleInputAssembler.Assembly;
import com.machining.aps.schedule.ScheduleInputAssembler.OperationKey;
import com.machining.aps.schedule.ScheduleModels.Comparison;
import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Operation;
import com.machining.aps.schedule.ScheduleModels.Order;
import com.machining.aps.schedule.ScheduleModels.OrderImpact;
import com.machining.aps.schedule.ScheduleModels.OrderResult;
import com.machining.aps.schedule.ScheduleModels.Person;
import com.machining.aps.schedule.ScheduleModels.PreviousTask;
import com.machining.aps.schedule.ScheduleModels.ResourceInterval;
import com.machining.aps.schedule.ScheduleModels.ResourceLoad;
import com.machining.aps.schedule.ScheduleModels.ScheduleInput;
import com.machining.aps.schedule.ScheduleModels.ScheduleResult;
import com.machining.aps.schedule.ScheduleModels.ScheduledTask;
import com.machining.aps.schedule.SchedulePersistence.ScheduleRunRow;
import com.machining.aps.schedule.SchedulePersistence.ScheduleTaskRow;
import com.machining.aps.schedule.SchedulePersistence.TaskLockState;
import com.machining.aps.workflow.PlanWorkflowService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class ScheduleService {
    private static final TypeReference<List<OrderOutcomeView>> OUTCOME_LIST = new TypeReference<>() {
    };
    private static final int TASK_INSERT_BATCH_SIZE = 500;

    private final ScheduleMapper scheduleMapper;
    private final ScheduleInputAssembler assembler;
    private final BusinessClock clock;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final PlanWorkflowService workflowService;
    private final OrderDataScope orderDataScope;

    public ScheduleService(
            ScheduleMapper scheduleMapper,
            ScheduleInputAssembler assembler,
            BusinessClock clock,
            ObjectMapper objectMapper,
            AuditService auditService,
            PlanWorkflowService workflowService,
            OrderDataScope orderDataScope
    ) {
        this.scheduleMapper = scheduleMapper;
        this.assembler = assembler;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.workflowService = workflowService;
        this.orderDataScope = orderDataScope;
    }

    @Transactional
    public DetailView preview(PreviewRequest request) {
        requireGlobalScope();
        Long parentRunId = resolveParentRunId(request.parentRunId());
        Assembly assembly = assembler.assemble();
        ScheduleInput input = assembly.input().withPreviousTasks(loadPreviousTasks(parentRunId));
        ScheduleResult result = Scheduler.schedule(input);
        ScheduleValidator.Report validation = ScheduleValidator.validate(input, result.tasks());
        String triggerType = request.triggerType() == null ? "MANUAL" : request.triggerType();

        String parametersJson = writeJson(Map.of(
                "now", assembly.input().now().toString(),
                "slotMinutes", assembly.input().slotMinutes(),
                "horizonDays", assembly.input().horizonDays(),
                "source", "database"
        ));
        ScheduleRunRow run = new ScheduleRunRow(0, parentRunId, triggerType, "DRAFT", false,
                parametersJson,
                writeJson(MetricsView.from(result.metrics())),
                writeJson(result.orderResults().stream().map(OrderOutcomeView::from).toList()),
                writeJson(validation),
                request.note(), CurrentUser.idOrNull(), null, null);
        scheduleMapper.insertRun(run);
        long runId = scheduleMapper.lastInsertId();

        List<ScheduleTaskRow> taskRows = new ArrayList<>(result.tasks().size());
        for (ScheduledTask task : result.tasks()) {
            Long operationId = assembly.operationIds().get(
                    new OperationKey(task.orderId(), task.lotId(), task.opIndex()));
            if (operationId == null) {
                throw new IllegalStateException("Missing order_operation mapping for order "
                        + task.orderId() + " lot " + task.lotId()
                        + " opIndex " + task.opIndex());
            }
            taskRows.add(new ScheduleTaskRow(0, runId, task.orderId(), operationId,
                    task.opIndex(), task.orderKey(), task.name(), task.group(),
                    task.machineCode(), task.personCode(), task.startAt(), task.endAt(),
                    task.standardDurationMinutes(), task.durationMinutes(), task.qty(),
                    task.preferred(), task.alternative(), task.unassigned(), task.locked(),
                    task.lotId(), task.lotNo(), task.splitNo(), task.allocatedQty(),
                    task.routeCode(), task.frozen()));
        }
        for (int from = 0; from < taskRows.size(); from += TASK_INSERT_BATCH_SIZE) {
            int to = Math.min(from + TASK_INSERT_BATCH_SIZE, taskRows.size());
            scheduleMapper.insertTasks(taskRows.subList(from, to));
        }
        auditService.record("SCHEDULE_PREVIEWED", "SCHEDULE_RUN", runId,
                Map.of("triggerType", triggerType, "taskCount", result.tasks().size()));
        return detail(runId);
    }

    public List<RunView> runs() {
        AccessContext access = accessContext();
        return scheduleMapper.selectRuns().stream()
                .map(row -> access.scoped
                        ? toRunView(row, null, true)
                        : toRunView(row, readMetrics(row), false))
                .toList();
    }

    public DetailView run(long id) {
        return detail(id);
    }

    public DetailView latest() {
        ScheduleRunRow row = scheduleMapper.selectLatestRun();
        if (row == null) {
            throw ApiException.notFound("还没有排产方案，请先生成试排");
        }
        return detail(row.id());
    }

    public DetailView currentPublished() {
        ScheduleRunRow row = scheduleMapper.selectPublishedRun();
        if (row == null) {
            throw ApiException.notFound("还没有已发布计划");
        }
        return detail(row.id());
    }

    public Comparison compare(long baseRunId, long currentRunId) {
        ScheduleRunRow base = requireRun(baseRunId);
        ScheduleRunRow current = requireRun(currentRunId);
        return compareRuns(base, current, accessContext());
    }

    /**
     * Transient what-if comparison for an urgent request. It neither changes the order's
     * urgent level nor creates a schedule run; the normal preview/approval flow persists one.
     */
    public UrgentImpactView previewUrgentImpact(long orderId, int urgentLevel) {
        if (urgentLevel < 1 || urgentLevel > 10) {
            throw ApiException.badRequest("急单级别必须在 1—10 之间");
        }
        OrderDataScope.LineFilter orderScope = orderDataScope.orderLineFilter(
                orderDataScope.requireUser());
        ScheduleInput input = assembler.assemble().input()
                .withPreviousTasks(loadPreviousTasks(resolveParentRunId(null)));
        Order target = input.orders().stream()
                .filter(order -> order.id() == orderId)
                .findFirst()
                .orElseThrow(() -> ApiException.conflict("ORDER_NOT_SCHEDULABLE",
                        "该订单当前没有可参与试排的未完成工序，无法评估急单影响"));
        orderDataScope.requireAccessibleLine(target.lineCode());
        Set<Long> visibleOrderIds = null;
        if (orderScope.restricted()) {
            visibleOrderIds = new HashSet<>();
            for (Order order : input.orders()) {
                if (orderScope.lineCodes().contains(order.lineCode())) {
                    visibleOrderIds.add(order.id());
                }
            }
        }
        List<Order> whatIfOrders = input.orders().stream()
                .map(order -> order.id() == orderId ? order.withUrgentLevel(urgentLevel) : order)
                .toList();

        ScheduleResult before = Scheduler.schedule(input);
        ScheduleResult after = Scheduler.schedule(input.withOrders(whatIfOrders));
        UrgentImpactScope.Summary summary = UrgentImpactScope.summarize(
                before, after, visibleOrderIds);
        String policy = input.options().priorityPolicy();
        return new UrgentImpactView(orderId, target.orderKey(), target.urgentLevel(), urgentLevel,
                policy, "URGENT_APPROVED".equals(policy),
                summary.beforeOnTime(), summary.afterOnTime(),
                summary.beforeLate(), summary.afterLate(),
                summary.comparison());
    }

    public ScenarioOptionsView scenarioOptions() {
        requireGlobalScope();
        Assembly assembly = assembler.assemble();
        ScheduleInput input = assembly.input();
        Map<Long, Order> orders = new LinkedHashMap<>();
        Map<Long, Map<Long, ScenarioOperationOption>> operationsByOrder = new HashMap<>();

        for (Order order : input.orders()) {
            orders.putIfAbsent(order.id(), order);
            Map<Long, ScenarioOperationOption> operations = operationsByOrder
                    .computeIfAbsent(order.id(), ignored -> new LinkedHashMap<>());
            for (int opIndex = 0; opIndex < order.operations().size(); opIndex++) {
                Operation operation = order.operations().get(opIndex);
                Long operationId = assembly.operationIds().get(
                        new OperationKey(order.id(), order.lotId(), opIndex));
                if (operationId != null) {
                    operations.putIfAbsent(operationId, new ScenarioOperationOption(
                            operationId, operation.seq(), operation.name(), operation.group(),
                            operation.setupMinutes(), operation.unitMinutes()));
                }
            }
        }

        List<ScenarioOrderOption> orderOptions = orders.values().stream()
                .map(order -> new ScenarioOrderOption(order.id(), order.orderKey(),
                        order.productName(), order.lineCode(), order.dueAt(),
                        order.effectiveDueAt(), order.urgentLevel(), order.orderType(),
                        List.copyOf(operationsByOrder.getOrDefault(order.id(), Map.of()).values())))
                .toList();
        List<ScenarioResourceOption> equipment = input.machines().stream()
                .map(machine -> new ScenarioResourceOption(
                        machine.code(), machine.name(), machine.group()))
                .toList();
        List<ScenarioResourceOption> people = input.people().stream()
                .map(person -> new ScenarioResourceOption(person.code(), person.name(), null))
                .toList();
        return new ScenarioOptionsView(input.now(), input.horizonDays(),
                input.options().priorityPolicy(), input.options().freezeDays(),
                orderOptions, equipment, people);
    }

    /**
     * Applies explicit assumptions in memory and compares two finite-capacity schedules.
     * This method never persists the assumptions or creates a run; real changes still use
     * the existing order/workflow/resource exception paths.
     */
    public ScenarioResultView simulateScenario(ScenarioRequest request) {
        requireGlobalScope();
        Long parentRunId = resolveParentRunId(request.parentRunId());
        Assembly assembly = assembler.assemble();
        ScheduleInput input = assembly.input()
                .withPreviousTasks(loadPreviousTasks(parentRunId));
        ScheduleInput after = input;
        List<ResourceInterval> downtime = new ArrayList<>(after.downtime());
        List<ResourceInterval> leave = new ArrayList<>(after.leave());
        List<ResourceInterval> machineOvertime = new ArrayList<>(after.machineOvertime());
        List<ResourceInterval> personOvertime = new ArrayList<>(after.personOvertime());
        List<ScenarioAppliedChange> applied = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean urgentWarningAdded = false;

        for (ScenarioChangeRequest change : request.changes()) {
            String type = change.type();
            switch (type) {
                case "DUE_DATE" -> {
                    Order target = requireSchedulableOrder(after, change.orderId());
                    if (change.dueAt() == null) {
                        throw ApiException.badRequest("请选择新的客户承诺交期");
                    }
                    if (change.dueAt().equals(target.dueAt())) {
                        throw ApiException.conflict("SCENARIO_NO_CHANGE",
                                "新交期与订单 " + target.orderKey() + " 的当前交期相同");
                    }
                    int buffer = Objects.requireNonNullElse(
                            scheduleMapper.selectShippingBufferMinutes(target.id()), 0);
                    LocalDateTime internalDueAt = change.dueAt().minusMinutes(buffer);
                    List<Order> orders = after.orders().stream()
                            .map(order -> order.id() == target.id()
                                    ? order.withDueAt(change.dueAt(), internalDueAt) : order)
                            .toList();
                    after = after.withOrders(orders);
                    applied.add(new ScenarioAppliedChange(type, target.id(), target.orderKey(),
                            null, null, null, null, target.dueAt().toString(),
                            change.dueAt().toString(),
                            "客户承诺交期由 " + target.dueAt() + " 调整为 " + change.dueAt()
                                    + "，内部截止同步扣除发货缓冲 " + buffer + " 分钟"));
                }
                case "URGENT" -> {
                    Order target = requireSchedulableOrder(after, change.orderId());
                    if (change.urgentLevel() == null || change.urgentLevel() < 1
                            || change.urgentLevel() > 10) {
                        throw ApiException.badRequest("急单级别必须在 1—10 之间");
                    }
                    if (change.urgentLevel() == target.urgentLevel()) {
                        throw ApiException.conflict("SCENARIO_NO_CHANGE",
                                "急单级别与订单 " + target.orderKey() + " 的当前级别相同");
                    }
                    int beforeLevel = target.urgentLevel();
                    List<Order> orders = after.orders().stream()
                            .map(order -> order.id() == target.id()
                                    ? order.withUrgentLevel(change.urgentLevel()) : order)
                            .toList();
                    after = after.withOrders(orders);
                    applied.add(new ScenarioAppliedChange(type, target.id(), target.orderKey(),
                            null, null, null, null, Integer.toString(beforeLevel),
                            Integer.toString(change.urgentLevel()),
                            "订单 " + target.orderKey() + " 的急单级别由 " + beforeLevel
                                    + " 调整为 " + change.urgentLevel()));
                    if (!urgentWarningAdded) {
                        String policy = input.options().priorityPolicy();
                        if ("URGENT_APPROVED".equals(policy)) {
                            warnings.add("当前优先级策略直接使用急单级别，可能改变订单排序。");
                        } else if ("COMBINED".equals(policy)) {
                            warnings.add("当前组合策略只使用订单类型、客户等级和交期，不使用 urgentLevel；"
                                    + "仅修改急单级别不会改变本次排产顺序。");
                        } else {
                            warnings.add("当前交期优先策略不使用急单级别；仅修改急单级别不会改变本次排产顺序。");
                        }
                        urgentWarningAdded = true;
                    }
                }
                case "WORKTIME" -> {
                    Order target = requireSchedulableOrder(after, change.orderId());
                    if (change.orderOperationId() == null) {
                        throw ApiException.badRequest("请选择要调整的工序");
                    }
                    if (change.setupMinutes() == null && change.unitMinutes() == null) {
                        throw ApiException.badRequest("请至少填写新的准备工时或单件工时");
                    }
                    Double setupValue = change.setupMinutes();
                    Double unitValue = change.unitMinutes();
                    if (setupValue != null) {
                        validateScenarioMinutes(setupValue, "准备工时");
                    }
                    if (unitValue != null) {
                        validateScenarioMinutes(unitValue, "单件工时");
                    }

                    List<Order> orders = new ArrayList<>(after.orders());
                    boolean found = false;
                    boolean changed = false;
                    String beforeValue = null;
                    String afterValue = null;
                    for (int orderIndex = 0; orderIndex < orders.size(); orderIndex++) {
                        Order order = orders.get(orderIndex);
                        if (order.id() != target.id()) {
                            continue;
                        }
                        List<Operation> operations = null;
                        for (int opIndex = 0; opIndex < order.operations().size(); opIndex++) {
                            Long mappedId = assembly.operationIds().get(
                                    new OperationKey(order.id(), order.lotId(), opIndex));
                            if (!Objects.equals(mappedId, change.orderOperationId())) {
                                continue;
                            }
                            found = true;
                            Operation operation = order.operations().get(opIndex);
                            double newSetup = setupValue == null
                                    ? operation.setupMinutes() : setupValue;
                            double newUnit = unitValue == null
                                    ? operation.unitMinutes() : unitValue;
                            if (Double.compare(newSetup, operation.setupMinutes()) != 0
                                    || Double.compare(newUnit, operation.unitMinutes()) != 0) {
                                changed = true;
                            }
                            if (beforeValue == null) {
                                beforeValue = minutesText(operation.setupMinutes()) + " / "
                                        + minutesText(operation.unitMinutes());
                                afterValue = minutesText(newSetup) + " / "
                                        + minutesText(newUnit);
                            }
                            if (operations == null) {
                                operations = new ArrayList<>(order.operations());
                            }
                            operations.set(opIndex, operation.withMinutes(newSetup, newUnit));
                        }
                        if (operations != null) {
                            orders.set(orderIndex, order.withOperations(operations));
                        }
                    }
                    if (!found) {
                        throw ApiException.badRequest("工序不存在、不属于该订单，或当前没有可排产批次");
                    }
                    if (!changed) {
                        throw ApiException.conflict("SCENARIO_NO_CHANGE",
                                "准备工时和单件工时均未变化");
                    }
                    after = after.withOrders(orders);
                    applied.add(new ScenarioAppliedChange(type, target.id(), target.orderKey(),
                            change.orderOperationId(), null, null, null, beforeValue, afterValue,
                            "工序 " + change.orderOperationId() + " 的准备/单件工时（分钟）调整为 "
                                    + afterValue + "；同一订单工序的全部生产批次使用该假设"));
                }
                case "EQUIPMENT_DOWN", "PERSON_LEAVE",
                        "EQUIPMENT_OVERTIME", "PERSON_OVERTIME" -> {
                    ScenarioResourceOption resource = requireScenarioResource(after, type,
                            change.resourceCode());
                    if (change.startAt() == null || change.endAt() == null) {
                        throw ApiException.badRequest("请填写资源调整的开始和结束时间");
                    }
                    if (!change.endAt().isAfter(change.startAt())) {
                        throw ApiException.badRequest("结束时间必须晚于开始时间");
                    }
                    ResourceInterval interval = new ResourceInterval(resource.code(),
                            change.startAt(), change.endAt(), "自动化排产临时试排假设");
                    String action;
                    switch (type) {
                        case "EQUIPMENT_DOWN" -> {
                            downtime.add(interval);
                            action = "设备临时停机";
                        }
                        case "PERSON_LEAVE" -> {
                            leave.add(interval);
                            action = "人员临时请假";
                        }
                        case "EQUIPMENT_OVERTIME" -> {
                            machineOvertime.add(interval);
                            action = "设备临时加班可用";
                        }
                        default -> {
                            personOvertime.add(interval);
                            action = "人员临时加班可用";
                        }
                    }
                    applied.add(new ScenarioAppliedChange(type, null, null, null,
                            resource.code(), change.startAt(), change.endAt(), null,
                            change.endAt().toString(),
                            action + "：" + resource.name() + "（" + resource.code() + "），"
                                    + change.startAt() + " 至 " + change.endAt()));
                    if (!change.endAt().isAfter(after.now())) {
                        warnings.add(action + "的结束时间不晚于当前排产时间，不会影响后续任务。");
                    }
                }
                default -> throw ApiException.badRequest("不支持的试排调整类型");
            }
        }

        after = after.withResourceIntervals(downtime, leave, machineOvertime, personOvertime);
        ScheduleResult beforeResult = Scheduler.schedule(input);
        ScheduleResult afterResult = Scheduler.schedule(after);
        List<OrderOutcomeView> lateOrders = afterResult.orderResults().stream()
                .filter(result -> result.lateMinutes() != null && result.lateMinutes() > 0)
                .map(OrderOutcomeView::from)
                .toList();
        return new ScenarioResultView(parentRunId, false, input.options().priorityPolicy(),
                List.copyOf(applied), List.copyOf(warnings),
                MetricsView.from(beforeResult.metrics()), MetricsView.from(afterResult.metrics()),
                Scheduler.compare(beforeResult, afterResult), lateOrders);
    }

    private Order requireSchedulableOrder(ScheduleInput input, Long orderId) {
        if (orderId == null) {
            throw ApiException.badRequest("请选择要调整的订单");
        }
        return input.orders().stream()
                .filter(order -> order.id() == orderId)
                .findFirst()
                .orElseThrow(() -> ApiException.conflict("ORDER_NOT_SCHEDULABLE",
                        "该订单当前没有可参与试排的未完成工序"));
    }

    private void validateScenarioMinutes(Double value, String label) {
        if (!Double.isFinite(value) || value < 0 || value > 1_000_000) {
            throw ApiException.badRequest(label + "必须在 0—1000000 分钟之间");
        }
    }

    private String minutesText(double value) {
        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }
        return Double.toString(value);
    }

    private ScenarioResourceOption requireScenarioResource(
            ScheduleInput input, String type, String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw ApiException.badRequest("请选择设备或人员");
        }
        String code = rawCode.trim();
        if (type.startsWith("EQUIPMENT_")) {
            return input.machines().stream()
                    .filter(machine -> machine.code().equals(code))
                    .findFirst()
                    .map(machine -> new ScenarioResourceOption(
                            machine.code(), machine.name(), machine.group()))
                    .orElseThrow(() -> ApiException.badRequest(
                            "设备不存在、已停用或不参与本次排产：" + code));
        }
        return input.people().stream()
                .filter(person -> person.code().equals(code))
                .findFirst()
                .map(person -> new ScenarioResourceOption(person.code(), person.name(), null))
                .orElseThrow(() -> ApiException.badRequest(
                        "人员不存在、已停用或不参与本次排产：" + code));
    }

    @Transactional
    public DetailView publish(long id, boolean acknowledgeUnassigned) {
        requireGlobalScope();
        ScheduleRunRow run = requireRun(id);
        if ("ARCHIVED".equals(run.status())) {
            throw ApiException.conflict("RUN_ARCHIVED", "历史方案已归档，不能重新发布；请基于当前数据重新试排");
        }
        workflowService.assertPublishAllowed(id);
        ScheduleValidator.Report validation = readValidation(run.validationJson());
        if (validation == null) {
            throw ApiException.conflict("VALIDATION_MISSING",
                    "该历史版本没有排产校验快照，不能直接发布；请基于当前数据重新试排");
        }
        if (validation.errorCount() > 0) {
            throw ApiException.conflict("SCHEDULE_CONFLICTS",
                    "排产校验发现 " + validation.errorCount()
                            + " 项硬冲突，不能发布；请重新试排或修正基础数据");
        }
        long unassigned = validation.issues().stream()
                .filter(issue -> "UNASSIGNED".equals(issue.code()))
                .count();
        if (unassigned > 0 && !acknowledgeUnassigned) {
            throw ApiException.conflict("UNASSIGNED_ACK_REQUIRED",
                    "本版本有 " + unassigned
                            + " 道工序未排出；发布前必须明确确认该风险");
        }
        scheduleMapper.clearPublished();
        scheduleMapper.publishRun(id, clock.now());
        auditService.record("SCHEDULE_PUBLISHED", "SCHEDULE_RUN", id, Map.of(
                "acknowledgeUnassigned", acknowledgeUnassigned,
                "unassignedCount", unassigned));
        return detail(id);
    }

    @Transactional
    public DetailView setBaseline(long id) {
        requireGlobalScope();
        requireRun(id);
        scheduleMapper.clearBaseline();
        scheduleMapper.setBaseline(id);
        auditService.record("BASELINE_SET", "SCHEDULE_RUN", id, Map.of());
        return detail(id);
    }

    public TaskLockView taskLockState(long taskId) {
        ScheduleTaskRow task = requireAccessibleTask(taskId);
        TaskLockState state = requireLockState(task, false);
        return toTaskLockView(task, null, state);
    }

    /**
     * Changes the source operation lock, never the historical schedule_task snapshot. LOT is
     * specific to this production lot; ORDER applies to every lot of the order operation.
     * Unlocking one layer deliberately leaves the other layer effective.
     */
    @Transactional
    public TaskLockView setTaskLocked(long taskId, TaskLockRequest request, boolean locked) {
        ScheduleTaskRow task = requireAccessibleTask(taskId);
        String scope = request.scope() == null ? "LOT" : request.scope();
        if (!"LOT".equals(scope) && !"ORDER".equals(scope)) {
            throw ApiException.badRequest("锁作用域必须为 LOT 或 ORDER");
        }
        if (locked) {
            validateScheduledSegments(task);
        }

        TaskLockState before = requireLockState(task, true);
        boolean lotBefore = before.lotLocked();
        boolean orderBefore = before.orderLocked();
        boolean changed;
        if ("LOT".equals(scope)) {
            changed = lotBefore != locked;
            if (changed && scheduleMapper.updateLotOperationLock(
                    before.lotOperationId(), locked) != 1) {
                throw ApiException.conflict("TASK_LOCK_UPDATE_FAILED",
                        "批次工序锁状态已被其他操作修改，请刷新后重试");
            }
        } else {
            changed = orderBefore != locked;
            if (changed && scheduleMapper.updateOrderOperationLock(
                    task.orderOperationId(), locked) != 1) {
                throw ApiException.conflict("TASK_LOCK_UPDATE_FAILED",
                        "订单工序锁状态已被其他操作修改，请刷新后重试");
            }
        }
        boolean lotAfter = "LOT".equals(scope) ? locked : lotBefore;
        boolean orderAfter = "ORDER".equals(scope) ? locked : orderBefore;

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("taskId", task.id());
        details.put("runId", task.runId());
        details.put("orderId", task.orderId());
        details.put("orderOperationId", task.orderOperationId());
        details.put("lotId", task.lotId());
        details.put("scope", scope);
        details.put("locked", locked);
        details.put("changed", changed);
        details.put("reason", request.reason().trim());
        details.put("lotLockedBefore", lotBefore);
        details.put("orderLockedBefore", orderBefore);
        auditService.record(locked ? "SCHEDULE_TASK_LOCKED" : "SCHEDULE_TASK_UNLOCKED",
                "SCHEDULE_TASK", task.id(), details);

        return toTaskLockView(task, scope,
                new TaskLockState(before.lotOperationId(), lotAfter, orderAfter));
    }

    private DetailView detail(long id) {
        ScheduleRunRow run = requireRun(id);
        AccessContext access = accessContext();
        List<ScheduleTaskRow> allTasks = scheduleMapper.selectTasks(id);
        List<OrderOutcomeView> allOutcomes = readOutcomes(run.orderResultsJson());
        access.prefetch(orderIds(allTasks, allOutcomes));
        List<OrderOutcomeView> attributedOutcomes = allOutcomes.stream()
                .map(outcome -> outcome.withCurrentOrderLine(access.currentOrderLine(outcome.orderId())))
                .toList();

        List<ScheduleTaskRow> visibleTasks = allTasks.stream()
                .filter(access::canViewTask)
                .toList();
        Set<Long> visibleTaskOrderIds = visibleTasks.stream()
                .map(ScheduleTaskRow::orderId)
                .collect(java.util.stream.Collectors.toSet());
        List<OrderOutcomeView> outcomes = attributedOutcomes.stream()
                .filter(outcome -> access.canViewOutcome(outcome.orderId(), visibleTaskOrderIds))
                .toList();
        List<TaskView> tasks = visibleTasks.stream().map(TaskView::from).toList();
        MetricsView metrics = access.scoped
                ? calculateScopedMetrics(run, visibleTasks, outcomes)
                : readMetrics(run);

        Comparison comparison = null;
        if (run.parentRunId() != null) {
            ScheduleRunRow parent = scheduleMapper.selectRunById(run.parentRunId());
            if (parent != null) {
                comparison = compareRuns(parent, run, access);
            }
        }
        // 校验报告含全厂订单、资源和提示；受限账号只返回其可见任务/结果，不返回完整报告。
        ScheduleValidator.Report validation = access.scoped ? null : readValidation(run.validationJson());
        return new DetailView(toRunView(run, metrics, access.scoped), tasks, outcomes, comparison,
                validation);
    }

    private void requireGlobalScope() {
        if (!"ALL".equals(orderDataScope.requireUser().dataScope())) {
            throw ApiException.forbidden("SCHEDULE_GLOBAL_SCOPE_REQUIRED",
                    "试排、发布和基线会改动全厂计划，仅允许全厂数据范围的账号操作");
        }
    }

    private AccessContext accessContext() {
        AppUserDetails user = orderDataScope.requireUser();
        return switch (user.dataScope()) {
            case "ALL" -> new AccessContext(user, false, false);
            case "LINE" -> new AccessContext(user, true, false);
            case "SELF" -> new AccessContext(user, false, true);
            case "LINE_SELF" -> new AccessContext(user, true, true);
            default -> throw ApiException.forbidden("SCHEDULE_DATA_SCOPE_DENIED",
                    "当前账号的数据范围无效，不能读取排产版本");
        };
    }

    private static Collection<Long> orderIds(
            List<ScheduleTaskRow> tasks, List<OrderOutcomeView> outcomes) {
        Set<Long> ids = new HashSet<>();
        tasks.forEach(task -> ids.add(task.orderId()));
        outcomes.forEach(outcome -> ids.add(outcome.orderId()));
        return ids;
    }

    private final class AccessContext {
        private final AppUserDetails user;
        private final boolean lineRestricted;
        private final boolean personRestricted;
        private final boolean scoped;
        private final Map<Long, String> orderLines = new HashMap<>();
        private final Set<Long> loadedOrderIds = new HashSet<>();

        private AccessContext(AppUserDetails user, boolean lineRestricted, boolean personRestricted) {
            this.user = user;
            this.lineRestricted = lineRestricted;
            this.personRestricted = personRestricted;
            this.scoped = lineRestricted || personRestricted;
        }

        private void prefetch(Collection<Long> orderIds) {
            if (orderIds.isEmpty()) {
                return;
            }
            Set<Long> missing = new HashSet<>();
            for (Long orderId : orderIds) {
                if (!loadedOrderIds.contains(orderId)) {
                    missing.add(orderId);
                }
            }
            if (missing.isEmpty()) {
                return;
            }
            orderLines.putAll(orderDataScope.findOrderLines(missing));
            loadedOrderIds.addAll(missing);
        }

        private String currentOrderLine(long orderId) {
            return orderLines.get(orderId);
        }

        private boolean canViewTask(ScheduleTaskRow task) {
            if (personRestricted && (user.personCode() == null
                    || !user.personCode().equals(task.personCode()))) {
                return false;
            }
            return canViewOrderLine(task.orderId());
        }

        private boolean canViewOutcome(long orderId, Set<Long> visibleTaskOrderIds) {
            if (personRestricted && !visibleTaskOrderIds.contains(orderId)) {
                return false;
            }
            return canViewOrderLine(orderId);
        }

        private boolean canViewOrderLine(long orderId) {
            return !lineRestricted
                    || orderDataScope.canAccessLine(user, orderLines.get(orderId));
        }
    }

    private MetricsView calculateScopedMetrics(
            ScheduleRunRow run, List<ScheduleTaskRow> tasks, List<OrderOutcomeView> outcomes) {
        MetricsView saved = readMetrics(run);
        LocalDateTime now = runNow(run);
        LocalDateTime due3End = now.plusDays(3);
        LocalDateTime due7End = now.plusDays(7);
        int active = 0;
        int onTime = 0;
        int late = 0;
        int due3 = 0;
        int due7 = 0;
        int prepAlerts = 0;
        for (OrderOutcomeView outcome : outcomes) {
            if ("late".equals(outcome.risk())) {
                late++;
            }
            if (outcome.remainingQty() <= 0) {
                continue;
            }
            active++;
            LocalDateTime planningDueAt = outcome.internalDueAt() == null
                    ? outcome.dueAt() : outcome.internalDueAt();
            if (outcome.completionAt() != null && planningDueAt != null
                    && !outcome.completionAt().isAfter(planningDueAt)) {
                onTime++;
            }
            if (outcome.dueAt() != null && !outcome.dueAt().isBefore(now)) {
                if (!outcome.dueAt().isAfter(due3End)) {
                    due3++;
                }
                if (!outcome.dueAt().isAfter(due7End)) {
                    due7++;
                }
            }
            if ((!outcome.materialReady() || !outcome.programReady())
                    && outcome.orderDate() != null
                    && Duration.between(outcome.orderDate(), now).toMinutes() >= 3 * 1440L) {
                prepAlerts++;
            }
        }
        int altTasks = (int) tasks.stream().filter(ScheduleTaskRow::alternative).count();
        long scheduledMinutes = tasks.stream().mapToLong(ScheduleTaskRow::scheduledMinutes).sum();
        List<ResourceLoad> machineLoads = scopedLoads(
                saved == null ? List.of() : saved.machineLoads(), true, tasks, now);
        List<ResourceLoad> peopleLoads = scopedLoads(
                saved == null ? List.of() : saved.peopleLoads(), false, tasks, now);
        List<ResourceLoad> bottlenecks = machineLoads.stream()
                .filter(load -> load.capacityMinutes() > 0 && load.utilization() >= .85
                        && !"qc".equals(load.group()))
                .toList();
        double onTimeRate = active == 0 ? 1 : onTime / (double) active;
        return new MetricsView(outcomes.size(), active, onTime, onTimeRate, late, due3, due7,
                prepAlerts, bottlenecks.size(), altTasks, tasks.size(), scheduledMinutes,
                machineLoads, peopleLoads, bottlenecks);
    }

    private List<ResourceLoad> scopedLoads(List<ResourceLoad> savedLoads, boolean machine,
                                           List<ScheduleTaskRow> tasks, LocalDateTime now) {
        Map<String, ResourceLoad> templates = new HashMap<>();
        for (ResourceLoad load : savedLoads) {
            templates.put(load.code(), load);
        }
        Map<String, Long> scheduled = new LinkedHashMap<>();
        long windowStart = Scheduler.minute(now);
        long windowEnd = windowStart + 3 * 1440L;
        for (ScheduleTaskRow task : tasks) {
            String code = machine ? task.equipmentCode() : task.personCode();
            if (code == null || task.startAt() == null || task.endAt() == null) {
                continue;
            }
            long start = Math.max(windowStart, Scheduler.minute(task.startAt()));
            long end = Math.min(windowEnd, Scheduler.minute(task.endAt()));
            scheduled.merge(code, Math.max(0, end - start), Long::sum);
        }
        List<ResourceLoad> result = new ArrayList<>();
        for (Map.Entry<String, Long> entry : scheduled.entrySet()) {
            ResourceLoad template = templates.get(entry.getKey());
            int capacity = template == null ? 0 : template.capacityMinutes();
            long minutes = entry.getValue();
            double utilization = capacity > 0 ? Math.min(1.2, minutes / (double) capacity) : 0;
            result.add(new ResourceLoad(entry.getKey(),
                    template == null ? entry.getKey() : template.name(),
                    template == null ? (machine ? null : "person") : template.group(),
                    capacity, minutes, utilization));
        }
        return result;
    }

    private LocalDateTime runNow(ScheduleRunRow run) {
        if (run.parametersJson() != null && !run.parametersJson().isBlank()) {
            try {
                JsonNode parameters = objectMapper.readTree(run.parametersJson());
                String now = parameters.path("now").asText(null);
                if (now != null) {
                    return LocalDateTime.parse(now);
                }
            } catch (JsonProcessingException | RuntimeException ignored) {
                // Historical snapshots with missing/invalid parameters fall back to creation time.
            }
        }
        return run.createdAt() == null ? clock.now() : run.createdAt();
    }

    private ScheduleTaskRow requireAccessibleTask(long taskId) {
        ScheduleTaskRow task = scheduleMapper.selectTaskById(taskId);
        if (task == null) {
            throw ApiException.notFound("排产任务不存在");
        }
        orderDataScope.requireAccessibleOrder(task.orderId());
        return task;
    }

    private TaskLockState requireLockState(ScheduleTaskRow task, boolean forUpdate) {
        TaskLockState state = forUpdate
                ? scheduleMapper.selectLockStateForUpdate(task.lotId(), task.orderOperationId())
                : scheduleMapper.selectLockState(task.lotId(), task.orderOperationId());
        if (state == null) {
            throw ApiException.conflict("LOT_OPERATION_NOT_FOUND",
                    "任务对应的批次工序不存在或已变更，无法修改锁状态");
        }
        return state;
    }

    private void validateScheduledSegments(ScheduleTaskRow task) {
        for (ScheduleTaskRow segment : scheduleMapper.selectTasks(task.runId())) {
            if (segment.orderId() != task.orderId()
                    || segment.lotId() != task.lotId()
                    || segment.opIndex() != task.opIndex()) {
                continue;
            }
            if (segment.startAt() == null || segment.equipmentCode() == null
                    || segment.personCode() == null) {
                throw ApiException.conflict("TASK_LOCK_WITHOUT_ANCHOR",
                        "该工序存在未排出设备、人员或开始时间的任务，不能安全锁定；请先完成排产或仅解除已有锁定");
            }
        }
    }

    private static TaskLockView toTaskLockView(ScheduleTaskRow task, String scope,
                                                TaskLockState state) {
        return new TaskLockView(task.id(), task.runId(), task.orderId(),
                task.orderOperationId(), task.lotId(), scope,
                state.lotLocked(), state.orderLocked(),
                state.lotLocked() || state.orderLocked());
    }

    private ScheduleRunRow requireRun(long id) {
        ScheduleRunRow run = scheduleMapper.selectRunById(id);
        if (run == null) {
            throw ApiException.notFound("排产方案不存在");
        }
        return run;
    }

    private List<PreviousTask> loadPreviousTasks(Long parentRunId) {
        if (parentRunId == null) {
            return List.of();
        }
        return scheduleMapper.selectTasks(parentRunId).stream()
                .map(task -> new PreviousTask(task.orderId(), task.lotId(), task.opIndex(),
                        task.splitNo(), task.allocatedQty(), task.equipmentCode(),
                        task.personCode(), task.startAt(), task.endAt()))
                .toList();
    }

    private Long resolveParentRunId(Long requestedParentId) {
        if (requestedParentId != null) {
            requireRun(requestedParentId);
            return requestedParentId;
        }
        ScheduleRunRow baseline = scheduleMapper.selectBaselineRun();
        if (baseline != null) {
            return baseline.id();
        }
        ScheduleRunRow published = scheduleMapper.selectPublishedRun();
        return published == null ? null : published.id();
    }

    private RunView toRunView(ScheduleRunRow row, MetricsView metrics, boolean scopeFiltered) {
        return new RunView(row.id(), row.parentRunId(), row.triggerType(), row.status(),
                row.baseline(), row.note(), row.createdAt(), row.publishedAt(), metrics,
                scopeFiltered);
    }

    private MetricsView readMetrics(ScheduleRunRow row) {
        if (row.metricsJson() == null || row.metricsJson().isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(row.metricsJson(), MetricsView.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid metrics_json for schedule run " + row.id(), exception);
        }
    }

    private ScheduleValidator.Report readValidation(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, ScheduleValidator.Report.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid validation_json for schedule run", exception);
        }
    }

    private List<OrderOutcomeView> readOutcomes(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, OUTCOME_LIST);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid order_results_json", exception);
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize schedule snapshot", exception);
        }
    }

    private Comparison compareRuns(
            ScheduleRunRow baseRun, ScheduleRunRow currentRun, AccessContext access) {
        List<ScheduleTaskRow> baseAllTasks = scheduleMapper.selectTasks(baseRun.id());
        List<ScheduleTaskRow> currentAllTasks = scheduleMapper.selectTasks(currentRun.id());
        List<OrderOutcomeView> baseAllOutcomes = readOutcomes(baseRun.orderResultsJson());
        List<OrderOutcomeView> currentAllOutcomes = readOutcomes(currentRun.orderResultsJson());

        Set<Long> orderIds = new HashSet<>();
        baseAllTasks.forEach(task -> orderIds.add(task.orderId()));
        currentAllTasks.forEach(task -> orderIds.add(task.orderId()));
        baseAllOutcomes.forEach(outcome -> orderIds.add(outcome.orderId()));
        currentAllOutcomes.forEach(outcome -> orderIds.add(outcome.orderId()));
        access.prefetch(orderIds);

        List<ScheduleTaskRow> baseTasks = baseAllTasks.stream()
                .filter(access::canViewTask).toList();
        List<ScheduleTaskRow> currentTasks = currentAllTasks.stream()
                .filter(access::canViewTask).toList();
        Set<Long> baseTaskOrderIds = baseTasks.stream()
                .map(ScheduleTaskRow::orderId).collect(java.util.stream.Collectors.toSet());
        Set<Long> currentTaskOrderIds = currentTasks.stream()
                .map(ScheduleTaskRow::orderId).collect(java.util.stream.Collectors.toSet());

        Map<TaskKey, ScheduleTaskRow> beforeByTask = new HashMap<>();
        for (ScheduleTaskRow task : baseTasks) {
            beforeByTask.put(taskKey(task), task);
        }

        int changed = 0;
        int machineChanges = 0;
        int startChanges = 0;
        int personChanges = 0;
        int frozenConflicts = 0;
        for (ScheduleTaskRow task : currentTasks) {
            ScheduleTaskRow before = beforeByTask.get(taskKey(task));
            if (before == null) {
                continue;
            }
            boolean taskChanged = !Objects.equals(before.startAt(), task.startAt())
                    || !Objects.equals(before.equipmentCode(), task.equipmentCode())
                    || !Objects.equals(before.personCode(), task.personCode());
            if (taskChanged) {
                changed++;
                if (before.frozen()) {
                    frozenConflicts++;
                }
                if (!Objects.equals(before.equipmentCode(), task.equipmentCode())) {
                    machineChanges++;
                }
                if (!Objects.equals(before.startAt(), task.startAt())) {
                    startChanges++;
                }
                if (!Objects.equals(before.personCode(), task.personCode())) {
                    personChanges++;
                }
            }
        }

        Map<Long, OrderOutcomeView> beforeByOrder = new LinkedHashMap<>();
        for (OrderOutcomeView outcome : baseAllOutcomes) {
            if (access.canViewOutcome(outcome.orderId(), baseTaskOrderIds)) {
                beforeByOrder.put(outcome.orderId(), outcome);
            }
        }
        List<OrderImpact> impacts = new ArrayList<>();
        for (OrderOutcomeView after : currentAllOutcomes) {
            if (!access.canViewOutcome(after.orderId(), currentTaskOrderIds)) {
                continue;
            }
            OrderOutcomeView before = beforeByOrder.get(after.orderId());
            if (before == null) {
                continue;
            }
            Long delta = before.completionAt() != null && after.completionAt() != null
                    ? Duration.between(before.completionAt(), after.completionAt()).toMinutes() : null;
            long beforeLate = before.lateMinutes() == null ? 0 : before.lateMinutes();
            long afterLate = after.lateMinutes() == null ? 0 : after.lateMinutes();
            if (Math.abs(delta == null ? 0 : delta) >= 30 || beforeLate != afterLate) {
                impacts.add(new OrderImpact(after.orderId(), after.orderKey(),
                        before.completionAt(), after.completionAt(), delta, beforeLate, afterLate));
            }
        }
        impacts.sort(Comparator.comparingLong((OrderImpact impact) ->
                        -Math.abs(impact.deltaMinutes() == null ? 0 : impact.deltaMinutes()))
                .thenComparingLong(OrderImpact::orderId));
        return new Comparison(changed, machineChanges, startChanges, personChanges,
                impacts, frozenConflicts, access.scoped);
    }

    private static TaskKey taskKey(ScheduleTaskRow task) {
        return new TaskKey(task.orderId(), task.lotId(), task.opIndex(), task.splitNo());
    }

    private record TaskKey(long orderId, long lotId, int opIndex, int splitNo) {
    }
}
