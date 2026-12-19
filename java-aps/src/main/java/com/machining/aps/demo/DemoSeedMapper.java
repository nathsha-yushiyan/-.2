package com.machining.aps.demo;

import com.machining.aps.master.LineTemplate;
import com.machining.aps.master.RouteTemplate;
import com.machining.aps.schedule.ScheduleModels.Machine;
import com.machining.aps.schedule.ScheduleModels.Person;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface DemoSeedMapper {
    @Select("SELECT COUNT(*) FROM production_line")
    int countLines();

    @Select("SELECT COUNT(*) FROM process_route")
    int countRoutes();

    @Select("SELECT COUNT(*) FROM sales_order")
    int countOrders();

    @Insert("""
            INSERT INTO production_line (code, name, short_name, description, color, active)
            VALUES (#{line.code}, #{line.name}, #{line.shortName}, #{line.description},
                    #{line.color}, 1)
            """)
    int insertLine(@Param("line") LineTemplate line);

    @Insert("""
            INSERT INTO equipment (code, name, machine_group, spec, max_size, active)
            VALUES (#{machine.code}, #{machine.name}, #{machine.group}, #{machine.spec},
                    #{machine.maxSize}, 1)
            """)
    int insertEquipment(@Param("machine") Machine machine);

    @Insert("""
            INSERT INTO equipment_line (equipment_code, line_code)
            VALUES (#{equipmentCode}, #{lineCode})
            """)
    int insertEquipmentLine(@Param("equipmentCode") String equipmentCode,
                            @Param("lineCode") String lineCode);

    @Insert("""
            INSERT INTO person (code, name, skill_level, active)
            VALUES (#{person.code}, #{person.name}, NULL, 1)
            """)
    int insertPerson(@Param("person") Person person);

    @Insert("""
            INSERT INTO person_equipment_qualification (person_code, equipment_code)
            VALUES (#{personCode}, #{equipmentCode})
            """)
    int insertQualification(@Param("personCode") String personCode,
                            @Param("equipmentCode") String equipmentCode);

    @Insert("""
            INSERT INTO substitution_rule (from_group, to_group, priority, active)
            VALUES (#{fromGroup}, #{toGroup}, #{priority}, 1)
            """)
    int insertSubstitution(@Param("fromGroup") String fromGroup,
                           @Param("toGroup") String toGroup,
                           @Param("priority") int priority);

    @Insert("""
            INSERT INTO process_route (code, line_code, product_name, label, active)
            VALUES (#{route.code}, #{route.lineCode}, #{route.productName}, #{route.label}, 1)
            """)
    int insertRoute(@Param("route") RouteTemplate route);

    @Insert("""
            INSERT INTO route_operation (
                route_code, seq_no, operation_name, operation_group, setup_minutes, unit_minutes
            ) VALUES (
                #{routeCode}, #{op.seq} + 1, #{op.name}, #{op.group},
                #{op.setupMinutes}, #{op.unitMinutes}
            )
            """)
    int insertRouteOperation(@Param("routeCode") String routeCode,
                             @Param("op") RouteTemplate.OperationTemplate op);

    @Insert("""
            INSERT INTO production_lot (order_id, lot_no, qty, status)
            VALUES (#{orderId}, #{lotNo}, #{qty}, #{status})
            """)
    int insertLot(@Param("orderId") long orderId,
                  @Param("lotNo") String lotNo,
                  @Param("qty") int qty,
                  @Param("status") String status);

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    @Insert("""
            INSERT INTO lot_operation (
                lot_id, order_operation_id, planned_qty, completed_qty, scrap_qty,
                status, locked, actual_start_at, actual_end_at,
                actual_equipment_code, actual_person_code
            )
            SELECT #{lotId}, oo.id, oo.planned_qty, oo.completed_qty, oo.scrap_qty,
                   oo.status, oo.locked, oo.actual_start_at, oo.actual_end_at,
                   oo.actual_equipment_code, oo.actual_person_code
            FROM order_operation oo
            WHERE oo.order_id = #{orderId}
            ORDER BY oo.seq_no, oo.id
            """)
    int copyOrderOperationsToLot(@Param("lotId") long lotId,
                                  @Param("orderId") long orderId);

    @Insert("""
            INSERT INTO weekly_shift (weekday, start_minute, end_minute, active)
            VALUES (#{weekday}, 480, 1680, 1)
            """)
    int insertDailyShift(@Param("weekday") int weekday);
}
