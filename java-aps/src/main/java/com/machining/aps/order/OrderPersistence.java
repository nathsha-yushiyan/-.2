package com.machining.aps.order;

import org.apache.ibatis.annotations.AutomapConstructor;

import java.time.LocalDateTime;

/** Database rows used by the order transaction and scheduler adapter. */
public final class OrderPersistence {
    private OrderPersistence() {
    }

    public record SalesOrder(
            long id,
            String customerOrderNo,
            String productionNo,
            String productName,
            int qty,
            LocalDateTime dueAt,
            LocalDateTime plannedDueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            boolean materialReady,
            boolean programReady,
            String status,
            int version,
            Integer shippingBufferMinutes,
            LocalDateTime internalDueAt
    ) {
    }

    public record NewSalesOrder(
            String customerOrderNo,
            String productionNo,
            String productName,
            int qty,
            LocalDateTime dueAt,
            LocalDateTime plannedDueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            boolean materialReady,
            boolean programReady,
            String status,
            String customerCode,
            String customerLevel,
            String orderType,
            int urgentLevel,
            String customerPoLine,
            int shippingBufferMinutes,
            LocalDateTime internalDueAt,
            int requiredGoodQty
    ) {
        public NewSalesOrder(String customerOrderNo, String productionNo, String productName,
                             int qty, LocalDateTime dueAt, LocalDateTime plannedDueAt,
                             LocalDateTime orderDate, LocalDateTime readyAt, String sizeCode,
                             String routeCode, String lineCode, boolean materialReady,
                             boolean programReady, String status) {
            this(customerOrderNo, productionNo, productName, qty, dueAt, plannedDueAt, orderDate,
                    readyAt, sizeCode, routeCode, lineCode, materialReady, programReady, status,
                    null, null, "NORMAL", 0, null, 0, dueAt, qty);
        }
    }

    public record OrderOperation(
            long id,
            long orderId,
            int seqNo,
            String operationName,
            String operationGroup,
            String designatedEquipmentCode,
            double setupMinutes,
            double unitMinutes,
            int plannedQty,
            int completedQty,
            int scrapQty,
            String status,
            boolean locked,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            String actualEquipmentCode,
            String actualPersonCode,
            int version
    ) {
        @AutomapConstructor
        public OrderOperation {
        }

        public OrderOperation(long id, long orderId, int seqNo, String operationName,
                              String operationGroup, double setupMinutes, double unitMinutes,
                              int plannedQty, int completedQty, int scrapQty, String status,
                              boolean locked, LocalDateTime actualStartAt,
                              LocalDateTime actualEndAt, String actualEquipmentCode,
                              String actualPersonCode, int version) {
            this(id, orderId, seqNo, operationName, operationGroup, null, setupMinutes, unitMinutes,
                    plannedQty, completedQty, scrapQty, status, locked, actualStartAt, actualEndAt,
                    actualEquipmentCode, actualPersonCode, version);
        }
    }

    public record NewOrderOperation(
            long orderId,
            int seqNo,
            String operationName,
            String operationGroup,
            String designatedEquipmentCode,
            double setupMinutes,
            double unitMinutes,
            int plannedQty,
            int completedQty,
            int scrapQty,
            String status,
            boolean locked
    ) {
        public NewOrderOperation(long orderId, int seqNo, String operationName,
                                 String operationGroup, double setupMinutes, double unitMinutes,
                                 int plannedQty, int completedQty, int scrapQty,
                                 String status, boolean locked) {
            this(orderId, seqNo, operationName, operationGroup, null, setupMinutes, unitMinutes,
                    plannedQty, completedQty, scrapQty, status, locked);
        }
    }
}
