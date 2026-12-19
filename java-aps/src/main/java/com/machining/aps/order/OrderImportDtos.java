package com.machining.aps.order;

import java.util.List;

/** Result of importing standardized order rows from Excel. */
public final class OrderImportDtos {
    private OrderImportDtos() {
    }

    public record RowError(int row, String message) {
    }

    public record ImportResult(
            int total,
            int success,
            int failed,
            List<Long> orderIds,
            List<RowError> errors
    ) {
    }
}
