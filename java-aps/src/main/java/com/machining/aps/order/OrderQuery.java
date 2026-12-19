package com.machining.aps.order;

import com.machining.aps.common.ApiException;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;
import java.util.Set;

public record OrderQuery(
        String keyword,
        String status,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime dueFrom,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime dueTo,
        Integer page,
        Integer size,
        Boolean overdue
) {
    private static final Set<String> STATUSES = Set.of(
            "OPEN", "IN_PROGRESS", "COMPLETED", "CANCELLED");

    /** Compatible with callers that used the original six-component query. */
    public OrderQuery(String keyword, String status, LocalDateTime dueFrom,
                      LocalDateTime dueTo, Integer page, Integer size) {
        this(keyword, status, dueFrom, dueTo, page, size, null);
    }

    public OrderQuery {
        keyword = trimToNull(keyword);
        status = trimToNull(status);
        if (status != null) {
            status = status.toUpperCase();
            if (!STATUSES.contains(status)) {
                throw ApiException.badRequest("订单状态不正确");
            }
        }
        page = com.machining.aps.common.PageRequests.normalizePage(page);
        size = com.machining.aps.common.PageRequests.normalizeSize(size);
        if (dueFrom != null && dueTo != null && !dueFrom.isBefore(dueTo)) {
            throw ApiException.badRequest("交期结束时间必须晚于开始时间");
        }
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
