package com.machining.aps.board;

import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.common.LineAccess;
import com.machining.aps.board.BoardDtos.BoardView;
import com.machining.aps.board.BoardDtos.LineOption;
import com.machining.aps.board.BoardDtos.RunView;
import com.machining.aps.board.BoardDtos.SignatureView;
import com.machining.aps.board.BoardDtos.Summary;
import com.machining.aps.board.BoardDtos.TaskView;
import com.machining.aps.board.BoardDtos.WindowView;
import com.machining.aps.board.BoardMapper.ExceptionRow;
import com.machining.aps.board.BoardMapper.ShiftRow;
import com.machining.aps.board.BoardMapper.TaskRow;
import com.machining.aps.settings.SettingsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class BoardService {
    private static final DateTimeFormatter SHIFT_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final Set<String> MODES = Set.of(
            "CURRENT_SHIFT", "NEXT_SHIFT", "TODAY", "NEXT_24H", "UPCOMING", "CUSTOM");

    private final BoardMapper mapper;
    private final SettingsService settingsService;
    private final BusinessClock clock;
    private final LineAccess lineAccess;

    public BoardService(BoardMapper mapper, SettingsService settingsService,
                        BusinessClock clock, LineAccess lineAccess) {
        this.mapper = mapper;
        this.settingsService = settingsService;
        this.clock = clock;
        this.lineAccess = lineAccess;
    }

    public BoardView board(String lineCode, String equipmentCode, String mode,
                           LocalDateTime from, LocalDateTime to) {
        AppUserDetails user = lineAccess.requireUser();
        String line = trimToNull(lineCode);
        String equipment = trimToNull(equipmentCode);
        if (line != null && !lineAccess.allLines(user)) {
            lineAccess.assertCanAccess(user, line);
        }
        LocalDateTime now = clock.now();
        WindowView window = resolveWindow(mode, from, to, now);
        int refreshSeconds = Math.max(5,
                settingsService.getInt("board.refresh_seconds", 30));
        List<LineOption> lines = mapper.selectLines().stream()
                .filter(item -> lineAccess.allLines(user) || lineAccess.canAccess(user, item.code()))
                .toList();
        RunView run = mapper.selectPublishedRun();
        if (run == null) {
            return new BoardView(null, window, lines, List.of(), List.of(),
                    new Summary(0, 0, 0, 0, 0, 0, 0), now, refreshSeconds, true,
                    "尚无 PUBLISHED 当前版本；试排草稿和未发布明细不会作为正式看板任务。");
        }

        boolean shiftWithoutWindow = ("CURRENT_SHIFT".equals(window.mode())
                || "NEXT_SHIFT".equals(window.mode())) && !window.configured();
        List<TaskView> tasks = shiftWithoutWindow ? List.of()
                : mapper.selectTasks(run.id(), line, equipment, window.from(), window.to(),
                        lineAccess.allLines(user), lineAccess.lineCodes(user)).stream()
                .map(row -> toTask(row, now))
                .toList();
        List<SignatureView> signatures = mapper.selectSignatures(run.id(), line,
                lineAccess.allLines(user), lineAccess.lineCodes(user));
        Summary summary = summarize(tasks);
        return new BoardView(run, window, lines, tasks, signatures, summary, now,
                refreshSeconds, true,
                "仅读取 PUBLISHED 当前版本。看板和打印页不提供签收写入；电子签收请在“审批与签收”完成。");
    }

    private WindowView resolveWindow(String requestedMode, LocalDateTime from,
                                     LocalDateTime to, LocalDateTime now) {
        String mode = requestedMode == null || requestedMode.isBlank()
                ? "UPCOMING" : requestedMode.trim().toUpperCase(Locale.ROOT);
        if ("CURRENT".equals(mode)) {
            mode = "CURRENT_SHIFT";
        } else if ("NEXT".equals(mode)) {
            mode = "NEXT_SHIFT";
        }
        if (!MODES.contains(mode)) {
            throw ApiException.badRequest("看板时间窗模式不正确");
        }
        if (from != null || to != null) {
            if (from == null || to == null) {
                throw ApiException.badRequest("自定义时间窗必须同时提供开始和结束时间");
            }
            if (!from.isBefore(to)) {
                throw ApiException.badRequest("时间窗结束必须晚于开始");
            }
            if (from.plusDays(31).isBefore(to)) {
                throw ApiException.badRequest("单次看板时间窗不能超过 31 天");
            }
            return new WindowView("CUSTOM", from, to,
                    from.format(SHIFT_TIME) + " — " + to.format(SHIFT_TIME),
                    true, "自定义任务时间窗（按排产区间重叠筛选）");
        }
        return switch (mode) {
            case "CURRENT_SHIFT" -> shiftWindow(true, now);
            case "NEXT_SHIFT" -> shiftWindow(false, now);
            case "TODAY" -> {
                LocalDateTime start = now.toLocalDate().atStartOfDay();
                yield new WindowView("TODAY", start, start.plusDays(1),
                        "今日 " + now.toLocalDate(), true, "今日 00:00—次日 00:00");
            }
            case "NEXT_24H" -> new WindowView("NEXT_24H", now, now.plusHours(24),
                    "未来 24 小时", true, "从当前时刻起未来 24 小时");
            case "UPCOMING" -> new WindowView("UPCOMING", now, now.plusHours(12),
                    "当前及未来 12 小时", true, "包含已经开始且与时间窗重叠的任务");
            default -> throw ApiException.badRequest("请提供自定义开始和结束时间");
        };
    }

    private WindowView shiftWindow(boolean current, LocalDateTime now) {
        LocalDate fromDate = now.toLocalDate().minusDays(2);
        LocalDate toDate = now.toLocalDate().plusDays(14);
        Map<LocalDate, ExceptionRow> exceptions = mapper.selectExceptions(fromDate, toDate)
                .stream().collect(Collectors.toMap(ExceptionRow::exceptionDate, row -> row,
                        (a, b) -> a, HashMap::new));
        Map<Integer, List<ShiftRow>> shifts = mapper.selectShifts().stream()
                .collect(Collectors.groupingBy(ShiftRow::weekday));
        List<WindowInterval> windows = new ArrayList<>();
        for (LocalDate date = fromDate; !date.isAfter(toDate); date = date.plusDays(1)) {
            ExceptionRow exception = exceptions.get(date);
            if (exception != null && !exception.working()) {
                continue;
            }
            if (exception != null && exception.working()
                    && exception.startMinute() != null && exception.endMinute() != null) {
                windows.add(new WindowInterval(
                        date.atStartOfDay().plusMinutes(exception.startMinute()),
                        date.atStartOfDay().plusMinutes(exception.endMinute())));
                continue;
            }
            for (ShiftRow shift : shifts.getOrDefault(date.getDayOfWeek().getValue(), List.of())) {
                windows.add(new WindowInterval(
                        date.atStartOfDay().plusMinutes(shift.startMinute()),
                        date.atStartOfDay().plusMinutes(shift.endMinute())));
            }
        }
        windows.sort(Comparator.comparing(WindowInterval::start));
        WindowInterval selected = null;
        if (current) {
            selected = windows.stream()
                    .filter(window -> !window.start().isAfter(now) && window.end().isAfter(now))
                    .findFirst().orElse(null);
        } else {
            selected = windows.stream()
                    .filter(window -> window.start().isAfter(now))
                    .findFirst().orElse(null);
        }
        if (selected == null) {
            return new WindowView(current ? "CURRENT_SHIFT" : "NEXT_SHIFT", now, now,
                    current ? "当前时间不在已配置班次内" : "未找到后续班次",
                    false, "未找到符合条件的已启用班次；可改用今日、未来 24 小时或自定义时间窗。");
        }
        String label = (current ? "当前班 · " : "下一班 · ")
                + selected.start().format(SHIFT_TIME) + " — "
                + selected.end().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
        return new WindowView(current ? "CURRENT_SHIFT" : "NEXT_SHIFT",
                selected.start(), selected.end(), label, true,
                "按 weekly_shift 与 calendar_exception 的开始日期规则计算；跨日班次保留实际结束时间。");
    }

    private TaskView toTask(TaskRow row, LocalDateTime now) {
        String operationStatus = row.operationStatus() == null ? "PENDING" : row.operationStatus();
        boolean completed = "COMPLETED".equals(operationStatus) || row.actualEndAt() != null;
        boolean started = "IN_PROGRESS".equals(operationStatus) || row.actualStartAt() != null;
        String status;
        String statusLabel;
        if (completed) {
            status = "COMPLETED";
            statusLabel = "已完成";
        } else if (started) {
            status = "RUNNING";
            statusLabel = "执行中";
        } else if (row.startAt() == null) {
            status = "UNSCHEDULED";
            statusLabel = "未排出";
        } else if (row.endAt() != null && row.endAt().isBefore(now)) {
            status = "SCHEDULE_ELAPSED";
            statusLabel = "计划时段已过";
        } else if (!row.startAt().isAfter(now) && row.endAt() != null && row.endAt().isAfter(now)) {
            status = "IN_WINDOW";
            statusLabel = "计划时段内";
        } else {
            status = "PLANNED";
            statusLabel = "待开工";
        }

        List<String> notices = new ArrayList<>();
        String risk = "NONE";
        if (!completed && row.dueAt() != null && row.dueAt().isBefore(now)) {
            notices.add("订单已过交期");
            risk = "RED";
        }
        if (!completed && row.endAt() != null && row.dueAt() != null
                && row.endAt().isAfter(row.dueAt())) {
            notices.add("计划完成晚于交期");
            risk = "RED";
        }
        if (!completed && row.endAt() != null && row.endAt().isBefore(now)) {
            notices.add("计划结束时间已过且未报完成");
            risk = "RED";
        }
        if (row.unassigned() || row.equipmentCode() == null) {
            notices.add("未分配设备");
            risk = "RED";
        }
        if (!row.materialReady()) {
            notices.add("物料未齐");
            if (!"RED".equals(risk)) {
                risk = "AMBER";
            }
        }
        if (!row.programReady()) {
            notices.add("程序未齐");
            if (!"RED".equals(risk)) {
                risk = "AMBER";
            }
        }
        if (row.incomingInspectionRequired()
                && row.incomingInspectionCompletedAt() == null) {
            notices.add("来料检验未完成");
            if (!"RED".equals(risk)) {
                risk = "AMBER";
            }
        }
        if (!completed && !started && row.startAt() != null && row.startAt().isBefore(now)) {
            notices.add("已到计划开始时间，尚无实际开工记录");
            if (!"RED".equals(risk)) {
                risk = "AMBER";
            }
        }
        if (row.alternative()) {
            notices.add("替代设备任务");
        }
        if (row.frozen()) {
            notices.add("已冻结");
        }
        return new TaskView(row.id(), row.orderId(), row.productionNo(),
                row.customerOrderNo(), row.productName(), row.lineCode(), row.lineName(),
                row.lotNo(), row.splitNo(), row.orderOperationId(), row.operationSeq(),
                row.operationName(), row.equipmentCode(), row.equipmentName(),
                row.equipmentGroup(), row.personCode(), row.personName(), row.startAt(),
                row.endAt(), row.allocatedQty(), row.orderQty(), row.operationPlannedQty(),
                row.completedQty(), row.scrapQty(), operationStatus, row.actualStartAt(),
                row.actualEndAt(), status, statusLabel, risk, List.copyOf(notices),
                row.alternative(), row.unassigned(), row.frozen(), row.dueAt(),
                row.materialReady(), row.programReady(), row.incomingInspectionRequired(),
                row.incomingInspectionCompletedAt());
    }

    private Summary summarize(List<TaskView> tasks) {
        int qty = tasks.stream().mapToInt(TaskView::allocatedQty).sum();
        int running = (int) tasks.stream()
                .filter(task -> Set.of("RUNNING", "IN_WINDOW").contains(task.taskStatus())).count();
        int planned = (int) tasks.stream()
                .filter(task -> Set.of("PLANNED", "SCHEDULE_ELAPSED").contains(task.taskStatus())).count();
        int completed = (int) tasks.stream().filter(task -> "COMPLETED".equals(task.taskStatus())).count();
        int attention = (int) tasks.stream().filter(task -> !"NONE".equals(task.riskLevel())).count();
        int unassigned = (int) tasks.stream().filter(TaskView::unassigned).count();
        return new Summary(tasks.size(), qty, running, planned, completed, attention, unassigned);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record WindowInterval(LocalDateTime start, LocalDateTime end) {
    }
}
