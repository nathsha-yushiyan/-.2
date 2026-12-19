package com.machining.aps.master;

import com.machining.aps.master.MasterViews.EquipmentEfficiencyRow;
import com.machining.aps.master.MasterViews.EquipmentLineLink;
import com.machining.aps.master.MasterViews.EquipmentRow;
import com.machining.aps.master.MasterViews.PersonEquipmentLink;
import com.machining.aps.master.MasterViews.PersonRow;
import com.machining.aps.master.MasterViews.RouteOperation;
import com.machining.aps.master.MasterViews.RouteSummary;
import com.machining.aps.master.MasterViews.WorkGroup;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface MasterMapper {
    @Select("""
            SELECT code, name, short_name, description, color, active
            FROM production_line
            WHERE active = 1
            ORDER BY code
            """)
    List<LineTemplate> findActiveLines();

    @Select("""
            SELECT code, name, short_name, description, color, active
            FROM production_line
            ORDER BY code
            """)
    List<LineTemplate> findAllLines();

    @Select("""
            SELECT code, name, short_name, description, color, active
            FROM production_line WHERE code = #{code}
            """)
    LineTemplate findLineByCode(@Param("code") String code);

    @Select("""
            SELECT code, line_code, product_name, label
            FROM process_route
            WHERE active = 1
              AND (#{lineCode} IS NULL OR line_code = #{lineCode})
            ORDER BY line_code, code
            """)
    List<RouteSummary> findActiveRoutes(@Param("lineCode") String lineCode);

    @Select("""
            SELECT code, line_code, product_name, label
            FROM process_route
            WHERE code = #{code} AND active = 1
            """)
    RouteSummary findActiveRouteByCode(@Param("code") String code);

    @Select("""
            SELECT seq_no, operation_name, operation_group,
                   designated_equipment_code AS designatedEquipmentCode,
                   setup_minutes, unit_minutes
            FROM route_operation
            WHERE route_code = #{routeCode}
            ORDER BY seq_no
            """)
    List<RouteOperation> findRouteOperations(@Param("routeCode") String routeCode);

    @Select("""
            SELECT code, name, machine_group, spec, max_size,
                   precision_level AS precisionLevel, parallel_capacity AS parallelCapacity, active
            FROM equipment
            WHERE active = 1
            ORDER BY code
            """)
    List<EquipmentRow> findActiveEquipment();

    @Select("""
            SELECT code, name, machine_group, spec, max_size,
                   precision_level AS precisionLevel, parallel_capacity AS parallelCapacity, active
            FROM equipment
            ORDER BY code
            """)
    List<EquipmentRow> findAllEquipment();

    @Select("""
            SELECT code, name, machine_group, spec, max_size,
                   precision_level AS precisionLevel, parallel_capacity AS parallelCapacity, active
            FROM equipment WHERE code = #{code}
            """)
    EquipmentRow findEquipmentByCode(@Param("code") String code);

    @Select("""
            SELECT el.equipment_code, el.line_code
            FROM equipment_line el
            JOIN equipment e ON e.code = el.equipment_code
            WHERE e.active = 1
            ORDER BY el.equipment_code, el.line_code
            """)
    List<EquipmentLineLink> findEquipmentLines();

    @Select("""
            SELECT equipment_code, line_code FROM equipment_line
            ORDER BY equipment_code, line_code
            """)
    List<EquipmentLineLink> findAllEquipmentLines();

    @Select("""
            SELECT code, name, skill_level, group_code, certificate_no,
                   certificate_valid_until AS certificateValidUntil,
                   independent_since AS independentSince, active
            FROM person
            WHERE active = 1
            ORDER BY code
            """)
    List<PersonRow> findActivePeople();

    @Select("""
            SELECT code, name, skill_level, group_code, certificate_no,
                   certificate_valid_until AS certificateValidUntil,
                   independent_since AS independentSince, active
            FROM person
            ORDER BY code
            """)
    List<PersonRow> findAllPeople();

    @Select("""
            SELECT code, name, skill_level, group_code, certificate_no,
                   certificate_valid_until AS certificateValidUntil,
                   independent_since AS independentSince, active
            FROM person WHERE code = #{code}
            """)
    PersonRow findPersonByCode(@Param("code") String code);

    @Select("""
            SELECT q.person_code, q.equipment_code
            FROM person_equipment_qualification q
            JOIN person p ON p.code = q.person_code
            WHERE p.active = 1
            ORDER BY q.person_code, q.equipment_code
            """)
    List<PersonEquipmentLink> findPersonEquipmentLinks();

    @Select("""
            SELECT person_code, equipment_code FROM person_equipment_qualification
            ORDER BY person_code, equipment_code
            """)
    List<PersonEquipmentLink> findAllPersonEquipmentLinks();

    @Select("""
            SELECT equipment_code AS equipmentCode, operation_group AS operationGroup,
                   efficiency, batch_capacity AS batchCapacity
            FROM equipment_group_efficiency
            WHERE active = 1
            ORDER BY equipment_code, operation_group
            """)
    List<EquipmentEfficiencyRow> findAllEfficiencies();

    @Select("SELECT code, name, line_code AS lineCode, active FROM work_group ORDER BY code")
    List<WorkGroup> findAllWorkGroups();

    @Select("SELECT code, name, line_code AS lineCode, active FROM work_group WHERE code = #{code}")
    WorkGroup findWorkGroupByCode(@Param("code") String code);

    @Select("SELECT COUNT(*) FROM equipment WHERE code = #{code}")
    int countEquipment(@Param("code") String code);

    @Select("SELECT COUNT(*) FROM person WHERE code = #{code}")
    int countPerson(@Param("code") String code);

    @Select("SELECT COUNT(*) FROM production_line WHERE code = #{code}")
    int countLine(@Param("code") String code);

    @Select("SELECT COUNT(*) FROM work_group WHERE code = #{code}")
    int countWorkGroup(@Param("code") String code);

    @Insert("""
            INSERT INTO production_line (code, name, short_name, description, color, active)
            VALUES (#{code}, #{name}, #{shortName}, #{description,jdbcType=VARCHAR}, #{color}, #{active})
            """)
    int insertLine(@Param("code") String code, @Param("name") String name,
                   @Param("shortName") String shortName, @Param("description") String description,
                   @Param("color") String color, @Param("active") boolean active);

    @Update("""
            UPDATE production_line SET name = #{name}, short_name = #{shortName},
                   description = #{description,jdbcType=VARCHAR}, color = #{color}, active = #{active}
            WHERE code = #{code}
            """)
    int updateLine(@Param("code") String code, @Param("name") String name,
                   @Param("shortName") String shortName, @Param("description") String description,
                   @Param("color") String color, @Param("active") boolean active);

    @Insert("""
            INSERT INTO equipment (code, name, machine_group, spec, max_size,
                                   precision_level, parallel_capacity, active)
            VALUES (#{code}, #{name}, #{machineGroup}, #{spec,jdbcType=VARCHAR}, #{maxSize},
                    #{precisionLevel}, #{parallelCapacity}, #{active})
            """)
    int insertEquipment(@Param("code") String code, @Param("name") String name,
                        @Param("machineGroup") String machineGroup, @Param("spec") String spec,
                        @Param("maxSize") String maxSize, @Param("precisionLevel") int precisionLevel,
                        @Param("parallelCapacity") int parallelCapacity, @Param("active") boolean active);

    @Update("""
            UPDATE equipment SET name = #{name}, machine_group = #{machineGroup},
                   spec = #{spec,jdbcType=VARCHAR}, max_size = #{maxSize},
                   precision_level = #{precisionLevel}, parallel_capacity = #{parallelCapacity},
                   active = #{active}
            WHERE code = #{code}
            """)
    int updateEquipment(@Param("code") String code, @Param("name") String name,
                        @Param("machineGroup") String machineGroup, @Param("spec") String spec,
                        @Param("maxSize") String maxSize, @Param("precisionLevel") int precisionLevel,
                        @Param("parallelCapacity") int parallelCapacity, @Param("active") boolean active);

    @Delete("DELETE FROM equipment_line WHERE equipment_code = #{equipmentCode}")
    int deleteEquipmentLines(@Param("equipmentCode") String equipmentCode);

    @Insert("INSERT INTO equipment_line (equipment_code, line_code) VALUES (#{equipmentCode}, #{lineCode})")
    int insertEquipmentLine(@Param("equipmentCode") String equipmentCode,
                             @Param("lineCode") String lineCode);

    @Delete("DELETE FROM equipment_group_efficiency WHERE equipment_code = #{equipmentCode}")
    int deleteEfficiencies(@Param("equipmentCode") String equipmentCode);

    @Insert("""
            INSERT INTO equipment_group_efficiency
                (equipment_code, operation_group, efficiency, batch_capacity, active)
            VALUES (#{equipmentCode}, #{operationGroup}, #{efficiency}, #{batchCapacity}, 1)
            """)
    int insertEfficiency(@Param("equipmentCode") String equipmentCode,
                         @Param("operationGroup") String operationGroup,
                         @Param("efficiency") double efficiency,
                         @Param("batchCapacity") int batchCapacity);

    @Insert("""
            INSERT INTO person (code, name, skill_level, group_code, certificate_no,
                                certificate_valid_until, independent_since, active)
            VALUES (#{code}, #{name}, #{skillLevel,jdbcType=VARCHAR},
                    #{groupCode,jdbcType=VARCHAR}, #{certificateNo,jdbcType=VARCHAR},
                    #{certificateValidUntil,jdbcType=DATE}, #{independentSince,jdbcType=DATE},
                    #{active})
            """)
    int insertPerson(@Param("code") String code, @Param("name") String name,
                     @Param("skillLevel") String skillLevel, @Param("groupCode") String groupCode,
                     @Param("certificateNo") String certificateNo,
                     @Param("certificateValidUntil") LocalDate certificateValidUntil,
                     @Param("independentSince") LocalDate independentSince,
                     @Param("active") boolean active);

    @Update("""
            UPDATE person SET name = #{name}, skill_level = #{skillLevel,jdbcType=VARCHAR},
                   group_code = #{groupCode,jdbcType=VARCHAR},
                   certificate_no = #{certificateNo,jdbcType=VARCHAR},
                   certificate_valid_until = #{certificateValidUntil,jdbcType=DATE},
                   independent_since = #{independentSince,jdbcType=DATE}, active = #{active}
            WHERE code = #{code}
            """)
    int updatePerson(@Param("code") String code, @Param("name") String name,
                     @Param("skillLevel") String skillLevel, @Param("groupCode") String groupCode,
                     @Param("certificateNo") String certificateNo,
                     @Param("certificateValidUntil") LocalDate certificateValidUntil,
                     @Param("independentSince") LocalDate independentSince,
                     @Param("active") boolean active);

    @Delete("DELETE FROM person_equipment_qualification WHERE person_code = #{personCode}")
    int deletePersonEquipment(@Param("personCode") String personCode);

    @Insert("""
            INSERT INTO person_equipment_qualification (person_code, equipment_code)
            VALUES (#{personCode}, #{equipmentCode})
            """)
    int insertPersonEquipment(@Param("personCode") String personCode,
                              @Param("equipmentCode") String equipmentCode);

    @Insert("""
            INSERT INTO work_group (code, name, line_code, active)
            VALUES (#{code}, #{name}, #{lineCode,jdbcType=VARCHAR}, #{active})
            """)
    int insertWorkGroup(@Param("code") String code, @Param("name") String name,
                        @Param("lineCode") String lineCode, @Param("active") boolean active);

    @Update("""
            UPDATE work_group SET name = #{name}, line_code = #{lineCode,jdbcType=VARCHAR},
                   active = #{active} WHERE code = #{code}
            """)
    int updateWorkGroup(@Param("code") String code, @Param("name") String name,
                        @Param("lineCode") String lineCode, @Param("active") boolean active);

    @Update("""
            UPDATE process_route
            SET line_code = #{lineCode}
            WHERE code = #{routeCode}
              AND active = 1
            """)
    int updateRouteLine(@Param("routeCode") String routeCode,
                        @Param("lineCode") String lineCode);

    @Update("""
            UPDATE route_operation
            SET setup_minutes = #{setupMinutes},
                unit_minutes = #{unitMinutes},
                designated_equipment_code = #{designatedEquipmentCode}
            WHERE route_code = #{routeCode}
              AND seq_no = #{seqNo}
            """)
    int updateOperationHours(
            @Param("routeCode") String routeCode,
            @Param("seqNo") int seqNo,
            @Param("setupMinutes") double setupMinutes,
            @Param("unitMinutes") double unitMinutes,
            @Param("designatedEquipmentCode") String designatedEquipmentCode
    );
}
