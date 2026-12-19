package com.machining.aps.order;

import org.apache.ibatis.annotations.AutomapConstructor;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class OrderDtos {
    private OrderDtos() {
    }

    public record SummaryRow(
            long id,
            String customerOrderNo,
            String productionNo,
            String productName,
            int qty,
            int completedQty,
            LocalDateTime dueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            String lineName,
            boolean materialReady,
            boolean programReady,
            String status,
            int version,
            int operationCount,
            int completedOperationCount
    ) {
    }

    public record OperationView(
            long id,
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
            String actualPersonCode
    ) {
        @AutomapConstructor
        public OperationView {
        }

        public OperationView(long id, int seqNo, String operationName, String operationGroup,
                             double setupMinutes, double unitMinutes, int plannedQty,
                             int completedQty, int scrapQty, String status, boolean locked,
                             LocalDateTime actualStartAt, LocalDateTime actualEndAt,
                             String actualEquipmentCode, String actualPersonCode) {
            this(id, seqNo, operationName, operationGroup, null, setupMinutes, unitMinutes,
                    plannedQty, completedQty, scrapQty, status, locked, actualStartAt, actualEndAt,
                    actualEquipmentCode, actualPersonCode);
        }
    }

    public record DetailView(
            long id,
            String customerOrderNo,
            String productionNo,
            String productName,
            int qty,
            int completedQty,
            LocalDateTime dueAt,
            LocalDateTime plannedDueAt,
            LocalDateTime orderDate,
            LocalDateTime readyAt,
            String sizeCode,
            String routeCode,
            String lineCode,
            String lineName,
            boolean materialReady,
            boolean programReady,
            String status,
            int version,
            List<OperationView> operations
    ) {
    }

    public record CreateRequest(
            @NotBlank(message = "请填写客户订单号")
            @Size(max = 64, message = "客户订单号不能超过 64 个字符")
            String customerOrderNo,

            @Size(max = 64, message = "生产编号不能超过 64 个字符")
            String productionNo,

            @NotBlank(message = "请填写产品名称")
            @Size(max = 128, message = "产品名称不能超过 128 个字符")
            String productName,

            @Min(value = 1, message = "数量必须大于 0")
            int qty,

            @NotNull(message = "请选择交期")
            LocalDateTime dueAt,

            LocalDateTime readyAt,

            @NotBlank(message = "请选择工件尺寸")
            @Pattern(regexp = "small|medium|long", message = "工件尺寸不正确")
            String sizeCode,

            @NotBlank(message = "请选择工艺路线")
            @Size(max = 32, message = "工艺路线编码过长")
            String routeCode,

            Boolean materialReady,
            Boolean programReady,

            @Min(value = 0, message = "发货缓冲不能为负数")
            Integer shippingBufferMinutes,

            @Size(max = 64) String customerCode,
            @Size(max = 16) String customerLevel,
            @Pattern(regexp = "NORMAL|URGENT|REWORK|SPARE|SAMPLE",
                    message = "订单类型不正确") String orderType,
            @Min(value = 0) Integer urgentLevel,
            @Size(max = 64) String customerPoLine,
            @Min(value = 1) Integer requiredGoodQty
    ) {
        public CreateRequest(String customerOrderNo, String productionNo, String productName,
                             int qty, LocalDateTime dueAt, LocalDateTime readyAt, String sizeCode,
                             String routeCode, Boolean materialReady, Boolean programReady) {
            this(customerOrderNo, productionNo, productName, qty, dueAt, readyAt, sizeCode,
                    routeCode, materialReady, programReady, null, null, null, null, null, null, null);
        }
    }

    public record UpdateRequest(
            @Min(value = 1, message = "数量必须大于 0")
            int qty,

            @NotNull(message = "请选择交期")
            LocalDateTime dueAt,

            @Min(value = 0, message = "订单版本不正确")
            int version,

            @Size(max = 32, message = "产线编码过长")
            String lineCode,

            @NotBlank(message = "请填写本次修改原因")
            @Size(max = 500, message = "修改原因不能超过 500 个字符")
            String reason
    ) {
        public UpdateRequest(int qty, LocalDateTime dueAt, int version) {
            this(qty, dueAt, version, null, null);
        }

        public UpdateRequest(int qty, LocalDateTime dueAt, int version, String lineCode) {
            this(qty, dueAt, version, lineCode, null);
        }
    }

    public record CancelRequest(
            @NotBlank(message = "请填写客户确认取消的原因")
            @Size(max = 500, message = "取消原因不能超过 500 个字符")
            String reason,

            @Min(value = 0, message = "订单版本不正确")
            int version
    ) {
    }

    /** #22 计划员对单笔订单工序临时指定/取消指定机台；空白串表示取消指定。 */
    public record DesignatedEquipmentRequest(
            @Size(max = 32, message = "指定机台编码过长")
            String equipmentCode
    ) {
    }
}
