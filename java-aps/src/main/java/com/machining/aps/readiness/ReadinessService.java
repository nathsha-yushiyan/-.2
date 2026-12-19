package com.machining.aps.readiness;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.common.LineAccess;
import com.machining.aps.readiness.ReadinessDtos.MetaView;
import com.machining.aps.readiness.ReadinessDtos.PageView;
import com.machining.aps.readiness.ReadinessDtos.PersonOption;
import com.machining.aps.readiness.ReadinessDtos.ReadinessView;
import com.machining.aps.readiness.ReadinessDtos.Summary;
import com.machining.aps.readiness.ReadinessDtos.UpdateRequest;
import com.machining.aps.readiness.ReadinessMapper.ReadinessRow;
import com.machining.aps.settings.SettingsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class ReadinessService {
    public static final String RELEASE_NOTICE =
            "齐套结果仅用于标识和预警；当前没有强制阻止排产、发布或下发，现场仍需人工核对。";

    private final ReadinessMapper mapper;
    private final SettingsService settingsService;
    private final BusinessClock clock;
    private final AuditService auditService;
    private final LineAccess lineAccess;

    public ReadinessService(ReadinessMapper mapper, SettingsService settingsService,
                            BusinessClock clock, AuditService auditService,
                            LineAccess lineAccess) {
        this.mapper = mapper;
        this.settingsService = settingsService;
        this.clock = clock;
        this.auditService = auditService;
        this.lineAccess = lineAccess;
    }

    public PageView page(ReadinessQuery query) {
        AppUserDetails user = lineAccess.requireUser();
        if (query.lineCode() != null && !lineAccess.allLines(user)) {
            lineAccess.assertCanAccess(user, query.lineCode());
        }
        Thresholds thresholds = thresholds();
        LocalDateTime now = clock.now();
        List<ReadinessView> all = load(query.keyword(), query.orderId(), query.lineCode(),
                query.status(), user, thresholds, now);
        Summary summary = summarize(all);
        List<ReadinessView> filtered = all.stream()
                .filter(view -> matchesRisk(view, query.risk()))
                .toList();
        int from = Math.min(query.offset(), filtered.size());
        int to = Math.min(from + query.size(), filtered.size());
        int pages = query.size() == 0 ? 0
                : (int) ((filtered.size() + query.size() - 1L) / query.size());
        return new PageView(filtered.subList(from, to), filtered.size(), query.page(),
                query.size(), pages, summary, thresholds.preparationDays(),
                thresholds.urgentDays(), thresholds.warningDays(), now, RELEASE_NOTICE);
    }

    /** Used by the alert center; only active orders in the user's line scope. */
    public List<ReadinessView> activeViews() {
        AppUserDetails user = lineAccess.requireUser();
        Thresholds thresholds = thresholds();
        return load(null, null, null, ReadinessQuery.ACTIVE, user, thresholds, clock.now());
    }

    public MetaView meta() {
        AppUserDetails user = lineAccess.requireUser();
        Thresholds thresholds = thresholds();
        List<ReadinessDtos.LineOption> lines = mapper.selectLines().stream()
                .filter(line -> lineAccess.allLines(user) || lineAccess.canAccess(user, line.code()))
                .toList();
        return new MetaView(lines, mapper.selectPeople(), thresholds.preparationDays(),
                thresholds.urgentDays(), thresholds.warningDays(),
                user.hasPermission("readiness:edit"), clock.now());
    }

    @Transactional
    public ReadinessView update(long orderId, UpdateRequest request) {
        AppUserDetails user = lineAccess.requireUser();
        ReadinessRow existing = mapper.selectOrder(orderId);
        if (existing == null) {
            throw ApiException.notFound("订单不存在");
        }
        lineAccess.assertCanAccess(user, existing.lineCode());

        int preparationDays = settingsService.getInt("scheduler.preparation_days", 3);
        LocalDateTime now = clock.now();
        LocalDateTime defaultRequired = existing.orderDate().plusDays(preparationDays);

        boolean materialReady = existing.materialCompletedAt() != null;
        LocalDateTime materialCompleted = existing.materialCompletedAt();
        if (request.materialReady() != null) {
            if (request.materialReady()) {
                materialCompleted = request.materialCompletedAt() != null
                        ? request.materialCompletedAt()
                        : (materialCompleted != null ? materialCompleted : now);
                materialReady = true;
            } else {
                if (request.materialCompletedAt() != null) {
                    throw ApiException.badRequest("物料标记未齐套时不能填写实际完成时间");
                }
                materialCompleted = null;
                materialReady = false;
            }
        } else if (request.materialCompletedAt() != null) {
            materialCompleted = request.materialCompletedAt();
            materialReady = true;
        }

        boolean programReady = existing.programCompletedAt() != null;
        LocalDateTime programCompleted = existing.programCompletedAt();
        if (request.programReady() != null) {
            if (request.programReady()) {
                programCompleted = request.programCompletedAt() != null
                        ? request.programCompletedAt()
                        : (programCompleted != null ? programCompleted : now);
                programReady = true;
            } else {
                if (request.programCompletedAt() != null) {
                    throw ApiException.badRequest("程序标记未齐套时不能填写实际完成时间");
                }
                programCompleted = null;
                programReady = false;
            }
        } else if (request.programCompletedAt() != null) {
            programCompleted = request.programCompletedAt();
            programReady = true;
        }

        boolean incomingRequired = request.incomingInspectionRequired() != null
                ? request.incomingInspectionRequired()
                : existing.incomingInspectionRequired();
        LocalDateTime incomingCompleted = existing.incomingInspectionCompletedAt();
        if (request.incomingInspectionCompleted() != null) {
            if (request.incomingInspectionCompleted()) {
                incomingCompleted = request.incomingInspectionCompletedAt() != null
                        ? request.incomingInspectionCompletedAt()
                        : (incomingCompleted != null ? incomingCompleted : now);
            } else {
                incomingCompleted = null;
            }
        } else if (request.incomingInspectionCompletedAt() != null) {
            incomingCompleted = request.incomingInspectionCompletedAt();
        }

        String ownerCode = existing.ownerPersonCode();
        if (request.ownerPersonCode() != null) {
            ownerCode = trimToNull(request.ownerPersonCode());
            if (ownerCode != null) {
                PersonOption person = mapper.selectPerson(ownerCode);
                if (person == null || !person.active()) {
                    throw ApiException.badRequest("责任人不存在或已停用");
                }
            }
        }
        String missingReason = existing.missingReason();
        if (request.missingReason() != null) {
            missingReason = trimToNull(request.missingReason());
        }
        LocalDateTime materialRequired = request.materialRequiredAt() != null
                ? request.materialRequiredAt()
                : (existing.materialRequiredAt() != null
                        ? existing.materialRequiredAt() : defaultRequired);
        LocalDateTime programRequired = request.programRequiredAt() != null
                ? request.programRequiredAt()
                : (existing.programRequiredAt() != null
                        ? existing.programRequiredAt() : defaultRequired);

        mapper.upsert(orderId, materialRequired, programRequired, materialCompleted,
                programCompleted, incomingRequired, incomingCompleted, ownerCode,
                missingReason, user.id());
        int changed = mapper.updateOrderReadyFlags(orderId, materialReady, programReady);
        if (changed != 1) {
            throw new IllegalStateException("Could not update sales order readiness flags");
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("productionNo", existing.productionNo());
        detail.put("materialReady", materialReady);
        detail.put("programReady", programReady);
        detail.put("incomingInspectionRequired", incomingRequired);
        detail.put("incomingInspectionCompleted", incomingCompleted != null);
        detail.put("ownerPersonCode", ownerCode);
        detail.put("missingReason", missingReason);
        auditService.record("READINESS_UPDATED", "SALES_ORDER", orderId, detail);

        ReadinessRow saved = mapper.selectOrder(orderId);
        return toView(saved, thresholds(), clock.now());
    }

    private List<ReadinessView> load(String keyword, Long orderId, String lineCode, String status,
                                     AppUserDetails user, Thresholds thresholds,
                                     LocalDateTime now) {
        boolean allLines = lineAccess.allLines(user);
        Set<String> scopedLines = lineAccess.lineCodes(user);
        return mapper.selectOrders(keyword, orderId, lineCode, status, allLines, scopedLines).stream()
                .map(row -> toView(row, thresholds, now))
                .sorted(Comparator
                        .comparingInt((ReadinessView view) -> severityRank(view.severity()))
                        .thenComparing(view -> view.dueAt() == null
                                ? LocalDateTime.MAX : view.dueAt())
                        .thenComparingLong(ReadinessView::orderId))
                .toList();
    }

    private ReadinessView toView(ReadinessRow row, Thresholds thresholds, LocalDateTime now) {
        boolean active = "OPEN".equals(row.orderStatus())
                || "IN_PROGRESS".equals(row.orderStatus());
        boolean materialReady = row.materialCompletedAt() != null;
        boolean programReady = row.programCompletedAt() != null;
        boolean incomingReady = !row.incomingInspectionRequired()
                || row.incomingInspectionCompletedAt() != null;
        boolean ready = materialReady && programReady && incomingReady;

        LocalDateTime defaultRequired = row.orderDate() == null
                ? now : row.orderDate().plusDays(thresholds.preparationDays());
        LocalDateTime materialRequired = row.materialRequiredAt() != null
                ? row.materialRequiredAt() : defaultRequired;
        LocalDateTime programRequired = row.programRequiredAt() != null
                ? row.programRequiredAt() : defaultRequired;
        LocalDateTime requiredAt = earliest(materialRequired, programRequired);
        LocalDateTime lastCompletedAt = latest(row.materialCompletedAt(),
                row.programCompletedAt(), row.incomingInspectionCompletedAt());

        boolean preparationOverdue = active && !ready && requiredAt != null
                && requiredAt.isBefore(now);
        boolean deliveryOverdue = active && row.dueAt() != null && row.dueAt().isBefore(now);
        LocalDateTime urgentEnd = now.plusDays(thresholds.urgentDays());
        LocalDateTime warningEnd = now.plusDays(thresholds.warningDays());
        boolean dueUrgent = active && row.dueAt() != null
                && !row.dueAt().isBefore(now) && !row.dueAt().isAfter(urgentEnd);
        boolean dueSoon = active && row.dueAt() != null && row.dueAt().isAfter(urgentEnd)
                && !row.dueAt().isAfter(warningEnd);

        List<String> missing = new ArrayList<>();
        if (!materialReady) {
            missing.add("物料");
        }
        if (!programReady) {
            missing.add("程序");
        }
        if (!incomingReady) {
            missing.add("来料检验");
        }

        String risk;
        String severity;
        if ("COMPLETED".equals(row.orderStatus())) {
            risk = "DONE";
            severity = "INFO";
        } else if ("CANCELLED".equals(row.orderStatus())) {
            risk = "CANCELLED";
            severity = "INFO";
        } else if (deliveryOverdue) {
            risk = "DELIVERY_OVERDUE";
            severity = "CRITICAL";
        } else if (preparationOverdue) {
            risk = "PREPARATION_OVERDUE";
            severity = "CRITICAL";
        } else if (!ready && dueUrgent) {
            risk = "READINESS_URGENT";
            severity = "WARNING";
        } else if (!ready && dueSoon) {
            risk = "READINESS_SOON";
            severity = "WARNING";
        } else if (!ready && requiredAt != null && !requiredAt.isAfter(urgentEnd)) {
            risk = "PREPARATION_URGENT";
            severity = "WARNING";
        } else if (!ready && requiredAt != null && !requiredAt.isAfter(warningEnd)) {
            risk = "PREPARATION_SOON";
            severity = "INFO";
        } else if (!ready) {
            risk = "NOT_READY";
            severity = "WARNING";
        } else if (dueUrgent) {
            risk = "DELIVERY_URGENT";
            severity = "WARNING";
        } else if (dueSoon) {
            risk = "DELIVERY_SOON";
            severity = "INFO";
        } else {
            risk = "READY";
            severity = "NONE";
        }

        long daysToDue = row.dueAt() == null ? Long.MAX_VALUE
                : Duration.between(now, row.dueAt()).toDays();
        return new ReadinessView(row.orderId(), row.productionNo(), row.customerOrderNo(),
                row.productName(), row.qty(), row.orderStatus(), row.lineCode(), row.lineName(),
                row.orderDate(), row.dueAt(), row.orderReadyAt(), materialRequired,
                row.materialCompletedAt(), programRequired, row.programCompletedAt(),
                row.incomingInspectionRequired(), row.incomingInspectionCompletedAt(),
                row.ownerPersonCode(), row.ownerPersonName(), row.missingReason(), row.updatedAt(),
                materialReady, programReady, incomingReady, ready, List.copyOf(missing), requiredAt,
                lastCompletedAt, preparationOverdue, deliveryOverdue, dueUrgent, dueSoon,
                daysToDue, risk, severity, false, RELEASE_NOTICE);
    }

    private Summary summarize(List<ReadinessView> views) {
        long ready = views.stream().filter(ReadinessView::ready).count();
        long prepOverdue = views.stream().filter(ReadinessView::preparationOverdue).count();
        long deliveryOverdue = views.stream().filter(ReadinessView::deliveryOverdue).count();
        long urgent = views.stream().filter(ReadinessView::dueUrgent).count();
        long soon = views.stream().filter(ReadinessView::dueSoon).count();
        return new Summary(views.size(), ready, views.size() - ready, prepOverdue,
                deliveryOverdue, urgent, soon);
    }

    private boolean matchesRisk(ReadinessView view, String risk) {
        if (risk == null) {
            return true;
        }
        return switch (risk) {
            case "OVERDUE" -> view.preparationOverdue() || view.deliveryOverdue();
            case "URGENT" -> view.risk().contains("URGENT");
            case "SOON" -> view.risk().contains("SOON");
            case "NOT_READY" -> !view.ready() && !"DONE".equals(view.risk())
                    && !"CANCELLED".equals(view.risk());
            case "READY" -> view.ready();
            case "DONE" -> "DONE".equals(view.risk()) || "CANCELLED".equals(view.risk());
            default -> view.risk().equals(risk);
        };
    }

    private Thresholds thresholds() {
        return new Thresholds(
                settingsService.getInt("scheduler.preparation_days", 3),
                settingsService.getInt("scheduler.urgent_days", 3),
                settingsService.getInt("scheduler.warning_days", 7));
    }

    private static int severityRank(String severity) {
        return switch (severity) {
            case "CRITICAL" -> 0;
            case "WARNING" -> 1;
            case "INFO" -> 2;
            default -> 3;
        };
    }

    private static LocalDateTime earliest(LocalDateTime a, LocalDateTime b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isBefore(b) ? a : b;
    }

    private static LocalDateTime latest(LocalDateTime... values) {
        LocalDateTime result = null;
        for (LocalDateTime value : values) {
            if (value != null && (result == null || value.isAfter(result))) {
                result = value;
            }
        }
        return result;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record Thresholds(int preparationDays, int urgentDays, int warningDays) {
    }
}
