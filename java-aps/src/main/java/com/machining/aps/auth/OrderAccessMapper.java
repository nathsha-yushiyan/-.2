package com.machining.aps.auth;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

@Mapper
public interface OrderAccessMapper {
    @Select("""
            SELECT id, production_no AS productionNo, line_code AS lineCode
            FROM sales_order
            WHERE id = #{orderId}
            """)
    OrderScope findOrderScope(@Param("orderId") long orderId);

    @Select("""
            <script>
            SELECT id, production_no AS productionNo, line_code AS lineCode
            FROM sales_order
            WHERE id IN
            <foreach collection="orderIds" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<OrderScope> findOrderScopesByIds(@Param("orderIds") Collection<Long> orderIds);

    record OrderScope(long id, String productionNo, String lineCode) {
    }
}
