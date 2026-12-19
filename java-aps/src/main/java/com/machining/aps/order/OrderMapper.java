package com.machining.aps.order;

import com.machining.aps.auth.OrderDataScope;
import com.machining.aps.order.OrderDtos.OperationView;
import com.machining.aps.order.OrderDtos.SummaryRow;
import com.machining.aps.order.OrderPersistence.NewOrderOperation;
import com.machining.aps.order.OrderPersistence.NewSalesOrder;
import com.machining.aps.order.OrderPersistence.OrderOperation;
import com.machining.aps.order.OrderPersistence.SalesOrder;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OrderMapper {
    List<SummaryRow> selectPage(
            @Param("query") OrderQuery query,
            @Param("scope") OrderDataScope.LineFilter scope,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    long count(@Param("query") OrderQuery query,
               @Param("scope") OrderDataScope.LineFilter scope);

    SalesOrder selectById(@Param("id") long id);

    SalesOrder selectByProductionNo(@Param("productionNo") String productionNo);

    SummaryRow selectSummaryById(@Param("id") long id);

    int insert(@Param("order") NewSalesOrder order);

    int insertOperation(@Param("operation") NewOrderOperation operation);

    List<OrderOperation> selectOperations(@Param("orderId") long orderId);

    List<OperationView> selectOperationViews(@Param("orderId") long orderId);

    int maxCompletedQty(@Param("orderId") long orderId);

    int updateDelivery(
            @Param("id") long id,
            @Param("qty") int qty,
            @Param("dueAt") LocalDateTime dueAt,
            @Param("version") int version,
            @Param("lineCode") String lineCode
    );

    int cancel(
            @Param("id") long id,
            @Param("version") int version
    );

    int updateOperationPlannedQty(
            @Param("orderId") long orderId,
            @Param("qty") int qty
    );

    @org.apache.ibatis.annotations.Update("""
            UPDATE order_operation
            SET designated_equipment_code = #{equipmentCode}
            WHERE order_id = #{orderId}
              AND seq_no = #{seqNo}
            """)
    int updateOperationDesignatedEquipment(@Param("orderId") long orderId,
                                           @Param("seqNo") int seqNo,
                                           @Param("equipmentCode") String equipmentCode);

    @Insert("""
            INSERT INTO order_readiness
                (order_id, material_required_at, program_required_at,
                 material_completed_at, program_completed_at, updated_by)
            VALUES
                (#{orderId}, DATE_ADD(#{now}, INTERVAL #{preparationDays} DAY),
                 DATE_ADD(#{now}, INTERVAL #{preparationDays} DAY),
                 CASE WHEN #{materialReady} THEN #{now} ELSE NULL END,
                 CASE WHEN #{programReady} THEN #{now} ELSE NULL END,
                 #{userId})
            """)
    int insertReadiness(@Param("orderId") long orderId,
                        @Param("now") LocalDateTime now,
                        @Param("preparationDays") int preparationDays,
                        @Param("materialReady") boolean materialReady,
                        @Param("programReady") boolean programReady,
                        @Param("userId") Long userId);
}
