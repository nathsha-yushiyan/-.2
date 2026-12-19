package com.machining.aps.maintenance;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.common.LineAccess;
import com.machining.aps.maintenance.MaintenanceDtos.CompleteRequest;
import com.machining.aps.maintenance.MaintenanceDtos.EquipmentOption;
import com.machining.aps.maintenance.MaintenanceDtos.MetaView;
import com.machining.aps.maintenance.MaintenanceDtos.PlanRequest;
import com.machining.aps.maintenance.MaintenanceDtos.PlanView;
import com.machining.aps.maintenance.MaintenanceMapper.EquipmentLineRow;
import com.machining.aps.maintenance.MaintenanceMapper.PlanRow;
import com.machining.aps.settings.SettingsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class MaintenanceService {
    private final MaintenanceMapper mapper;
    private final SettingsService settingsService;
    private final BusinessClock clock;
    private final AuditService auditService;
    private final LineAccess lineAccess;

    public MaintenanceService(MaintenanceMapper mapper, SettingsService settingsService,
                              BusinessClock clock, AuditService auditService,
                              LineAccess lineAccess) {
        this.mapper = mapper;
        this.settingsService = settingsService;
        this.clock = clock;
        this.auditService = auditService;
        this.lineAccess = lineAccess;
    }

    public List<PlanView> plans(boolean includeInactive, String equipmentCode, String keyword) {
        AppUserDetails user = lineAccess.requireUser();
        String equipment = trimToNull(equipmentCode);
        String search = trimToNull(keyword);
        Map<String, Set<String>> equipmentLines = equipmentLines();
        LocalDateTime now = clock.now();
        int urgentDays = settingsService.getInt("scheduler.urgent_days", 3);
        int warningDays = settingsService.getInt("scheduler.warning_days", 7);
        return mapper.selectPlans(includeInactive, equipment, search).stream()
                .filter(row -> canAccessEquipment(user, row.equipmentCode(), equipmentLines))
                .map(row -> toView(row, now, urgentDays, warningDays))
                .toList();
    }

    public List<EquipmentOption> equipment() {
        AppUserDetails user = lineAccess.requireUser();
        Map<String, Set<String>> equipmentLines = equipmentLines();
        return mapper.selectEquipment().stream()
                .filter(item -> canAccessEquipment(user, item.code(), equipmentLines))
                .toList();
    }

    public MetaView meta() {
        AppUserDetails user = lineAccess.requireUser();
        return new MetaView(settingsService.getInt("scheduler.urgent_days", 3),
                settingsService.getInt("scheduler.warning_days", 7),
                user.hasPermission("maintenance:edit"), clock.now());
    }

    @Transactional
    public PlanView create(PlanRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        String equipmentCode = request.equipmentCode().trim();
        assertEquipmentAccessible(user, equipmentCode);
        String title = validateTitle(request.title());
        int cycle = defaultIfNull(request.cycleMonths(), 1);
        int day = validateDay(request.dayOfMonth(), 1);
        int duration = defaultIfNull(request.durationMinutes(), 120);
        if (duration < 1) {
            throw ApiException.badRequest("保养时长必须大于 0");
        }
        LocalDateTime now = clock.now();
        LocalDateTime lastDone = request.lastDoneAt();
        LocalDateTime nextDue = request.nextDueAt() != null
                ? request.nextDueAt()
                : calculateNextDue(lastDone != null ? lastDone : now, cycle, day);
        boolean active = request.active() == null || request.active();

        mapper.insert(equipmentCode, title, cycle, day, duration, nextDue, lastDone,
                active, user.id());
        long id = mapper.lastInsertId();
        auditService.record("MAINTENANCE_PLAN_CREATED", "MAINTENANCE_PLAN", id,
                auditDetail(equipmentCode, title, cycle, day, nextDue));
        return requireView(id);
    }

    @Transactional
    public PlanView update(long id, PlanRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        PlanRow existing = requireRow(id);
        assertEquipmentAccessible(user, existing.equipmentCode());
        String equipmentCode = request.equipmentCode().trim();
        assertEquipmentAccessible(user, equipmentCode);
        String title = validateTitle(request.title());
        int cycle = defaultIfNull(request.cycleMonths(), existing.cycleMonths());
        int day = validateDay(request.dayOfMonth(), existing.dayOfMonth());
        int duration = defaultIfNull(request.durationMinutes(), existing.durationMinutes());
        if (duration < 1) {
            throw ApiException.badRequest("保养时长必须大于 0");
        }
        LocalDateTime lastDone = request.lastDoneAt() != null
                ? request.lastDoneAt() : existing.lastDoneAt();
        boolean scheduleDefinitionChanged = cycle != existing.cycleMonths()
                || day != existing.dayOfMonth();
        LocalDateTime nextDue;
        if (request.nextDueAt() != null) {
            nextDue = request.nextDueAt();
        } else if (scheduleDefinitionChanged) {
            nextDue = calculateNextDue(lastDone != null ? lastDone : clock.now(), cycle, day);
        } else {
            nextDue = existing.nextDueAt();
        }
        boolean active = request.active() != null ? request.active() : existing.active();

        mapper.update(id, equipmentCode, title, cycle, day, duration, nextDue,
                lastDone, active);
        auditService.record("MAINTENANCE_PLAN_UPDATED", "MAINTENANCE_PLAN", id,
                auditDetail(equipmentCode, title, cycle, day, nextDue));
        return requireView(id);
    }

    @Transactional
    public PlanView setActive(long id, boolean active) {
        AppUserDetails user = lineAccess.requireUser();
        PlanRow existing = requireRow(id);
        assertEquipmentAccessible(user, existing.equipmentCode());
        mapper.setActive(id, active);
        auditService.record(active ? "MAINTENANCE_PLAN_ACTIVATED"
                        : "MAINTENANCE_PLAN_DEACTIVATED",
                "MAINTENANCE_PLAN", id, Map.of("equipmentCode", existing.equipmentCode()));
        return requireView(id);
    }

    @Transactional
    public PlanView complete(long id, CompleteRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        PlanRow existing = requireRow(id);
        assertEquipmentAccessible(user, existing.equipmentCode());
        LocalDateTime completedAt = request != null && request.completedAt() != null
                ? request.completedAt() : clock.now();
        String note = request == null ? null : trimToNull(request.note());
        LocalDateTime nextDue = calculateNextDue(completedAt,
                existing.cycleMonths(), existing.dayOfMonth());
        mapper.complete(id, completedAt, nextDue);
        Map<String, Object> detail = auditDetail(existing.equipmentCode(), existing.title(),
                existing.cycleMonths(), existing.dayOfMonth(), nextDue);
        detail.put("completedAt", completedAt);
        if (note != null) {
            detail.put("note", note);
        }
        auditService.record("MAINTENANCE_COMPLETED", "MAINTENANCE_PLAN", id, detail);
        return requireView(id);
    }

    private PlanView requireView(long id) {
        PlanRow row = mapper.selectPlan(id);
        if (row == null) {
            throw ApiException.notFound("保养计划不存在");
        }
        LocalDateTime now = clock.now();
        return toView(row, now,
                settingsService.getInt("scheduler.urgent_days", 3),
                settingsService.getInt("scheduler.warning_days", 7));
    }

    private PlanRow requireRow(long id) {
        PlanRow row = mapper.selectPlan(id);
        if (row == null) {
            throw ApiException.notFound("保养计划不存在");
        }
        return row;
    }

    private void assertEquipmentAccessible(AppUserDetails user, String equipmentCode) {
        EquipmentOption equipment = mapper.selectEquipmentByCode(equipmentCode);
        if (equipment == null) {
            throw ApiException.badRequest("设备不存在");
        }
        if (!canAccessEquipment(user, equipmentCode, equipmentLines())) {
            throw ApiException.forbidden("EQUIPMENT_LINE_SCOPE_DENIED",
                    "当前账号无权维护该产线设备的保养计划");
        }
    }

    private Map<String, Set<String>> equipmentLines() {
        return mapper.selectEquipmentLines().stream()
                .collect(Collectors.groupingBy(EquipmentLineRow::equipmentCode,
                        Collectors.mapping(EquipmentLineRow::lineCode, Collectors.toSet())));
    }

    private boolean canAccessEquipment(AppUserDetails user, String equipmentCode,
                                       Map<String, Set<String>> equipmentLines) {
        if (lineAccess.allLines(user)) {
            return true;
        }
        return equipmentLines.getOrDefault(equipmentCode, Set.of()).stream()
                .anyMatch(line -> lineAccess.canAccess(user, line));
    }

    private PlanView toView(PlanRow row, LocalDateTime now, int urgentDays, int warningDays) {
        String dueState;
        String severity;
        if (!row.active()) {
            dueState = "INACTIVE";
            severity = "NONE";
        } else if (row.nextDueAt().isBefore(now)) {
            dueState = "OVERDUE";
            severity = "CRITICAL";
        } else if (!row.nextDueAt().isAfter(now.plusDays(urgentDays))) {
            dueState = "DUE_URGENT";
            severity = "WARNING";
        } else if (!row.nextDueAt().isAfter(now.plusDays(warningDays))) {
            dueState = "DUE_SOON";
            severity = "INFO";
        } else {
            dueState = "SCHEDULED";
            severity = "NONE";
        }
        long days = Duration.between(now, row.nextDueAt()).toDays();
        return new PlanView(row.id(), row.equipmentCode(), row.equipmentName(),
                row.equipmentGroup(), row.title(), row.cycleMonths(), row.dayOfMonth(),
                row.durationMinutes(), row.nextDueAt(), row.lastDoneAt(), row.active(),
                dueState, severity, days, row.createdAt(), row.updatedAt());
    }

    private static LocalDateTime calculateNextDue(LocalDateTime base, int cycleMonths,
                                                  int dayOfMonth) {
        LocalDate targetMonth = base.toLocalDate().plusMonths(cycleMonths);
        int safeDay = Math.min(dayOfMonth, targetMonth.lengthOfMonth());
        return LocalDateTime.of(targetMonth.withDayOfMonth(safeDay), base.toLocalTime())
                .withSecond(0).withNano(0);
    }

    private static String validateTitle(String title) {
        String normalized = trimToNull(title);
        if (normalized == null) {
            throw ApiException.badRequest("请填写保养项目");
        }
        if (normalized.length() > 128) {
            throw ApiException.badRequest("保养项目不能超过 128 个字符");
        }
        return normalized;
    }

    private static int validateDay(Integer value, int fallback) {
        int day = defaultIfNull(value, fallback);
        if (day < 1 || day > 31) {
            throw ApiException.badRequest("每月执行日必须在 1—31 之间");
        }
        return day;
    }

    private static int defaultIfNull(Integer value, int fallback) {
        return value == null ? fallback : value;
    }

    private static Map<String, Object> auditDetail(String equipmentCode, String title,
                                                    int cycleMonths, int dayOfMonth,
                                                    LocalDateTime nextDueAt) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("equipmentCode", equipmentCode);
        detail.put("title", title);
        detail.put("cycleMonths", cycleMonths);
        detail.put("dayOfMonth", dayOfMonth);
        detail.put("nextDueAt", nextDueAt);
        return detail;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
