package com.machining.aps.readiness;

import com.machining.aps.common.ApiException;

import java.util.Locale;
import java.util.Set;

public record ReadinessQuery(
        String keyword,
        Long orderId,
        String lineCode,
        String status,
        String risk,
        Integer page,
        Integer size
) {
    public static final String ACTIVE = "ACTIVE";
    public static final String ALL = "ALL";
    private static final Set<String> STATUSES =
            Set.of(ACTIVE, ALL, "OPEN", "IN_PROGRESS", "COMPLETED", "CANCELLED");

    public ReadinessQuery {
        keyword = trimToNull(keyword);
        lineCode = trimToNull(lineCode);
        status = trimToNull(status);
        status = status == null ? ACTIVE : status.toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(status)) {
            throw ApiException.badRequest("订单状态筛选不正确");
        }
        risk = trimToNull(risk);
        risk = risk == null ? null : risk.toUpperCase(Locale.ROOT);
        page = page == null || page < 1 ? 1 : page;
        size = size == null || size < 1 ? 20 : Math.min(size, 200);
    }

    public int offset() {
        return (page - 1) * size;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
