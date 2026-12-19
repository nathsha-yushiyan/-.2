package com.machining.aps.readiness;

import com.machining.aps.readiness.ReadinessDtos.LineOption;
import com.machining.aps.readiness.ReadinessDtos.PersonOption;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Mapper
public interface ReadinessMapper {
    String ORDER_SELECT = """
            SELECT o.id AS orderId,
                   o.production_no AS productionNo,
                   o.customer_order_no AS customerOrderNo,
                   o.product_name AS productName,
                   o.qty,
                   o.status AS orderStatus,
                   o.line_code AS lineCode,
                   l.short_name AS lineName,
                   o.order_date AS orderDate,
                   o.due_at AS dueAt,
                   o.ready_at AS orderReadyAt,
                   r.material_required_at AS materialRequiredAt,
                   COALESCE(r.material_completed_at,
                            CASE WHEN o.material_ready = 1 THEN o.ready_at END) AS materialCompletedAt,
                   r.program_required_at AS programRequiredAt,
                   COALESCE(r.program_completed_at,
                            CASE WHEN o.program_ready = 1 THEN o.ready_at END) AS programCompletedAt,
                   COALESCE(r.incoming_inspection_required, 0) AS incomingInspectionRequired,
                   r.incoming_inspection_completed_at AS incomingInspectionCompletedAt,
                   r.owner_person_code AS ownerPersonCode,
                   p.name AS ownerPersonName,
                   r.missing_reason AS missingReason,
                   r.updated_at AS updatedAt,
                   o.material_ready AS legacyMaterialReady,
                   o.program_ready AS legacyProgramReady
            FROM sales_order o
            JOIN production_line l ON l.code = o.line_code
            LEFT JOIN order_readiness r ON r.order_id = o.id
            LEFT JOIN person p ON p.code = r.owner_person_code
            """;

    @Select("""
            <script>
            """ + ORDER_SELECT + """
            <where>
                <choose>
                    <when test="status == 'ACTIVE'">
                        o.status IN ('OPEN', 'IN_PROGRESS')
                    </when>
                    <when test="status != 'ALL'">o.status = #{status}</when>
                </choose>
                <if test="keyword != null and keyword != ''">
                    AND (o.production_no LIKE CONCAT('%', #{keyword}, '%')
                         OR o.customer_order_no LIKE CONCAT('%', #{keyword}, '%')
                         OR o.product_name LIKE CONCAT('%', #{keyword}, '%'))
                </if>
                <if test="orderId != null">
                    AND o.id = #{orderId}
                </if>
                <if test="lineCode != null and lineCode != ''">
                    AND o.line_code = #{lineCode}
                </if>
                <if test="!allLines">
                    <choose>
                        <when test="lineCodes != null and lineCodes.size() > 0">
                            AND o.line_code IN
                            <foreach collection="lineCodes" item="code" open="(" separator="," close=")">
                                #{code}
                            </foreach>
                        </when>
                        <otherwise>AND 1 = 0</otherwise>
                    </choose>
                </if>
            </where>
            ORDER BY
                CASE o.status WHEN 'COMPLETED' THEN 1 WHEN 'CANCELLED' THEN 2 ELSE 0 END,
                o.due_at ASC,
                o.id ASC
            </script>
            """)
    List<ReadinessRow> selectOrders(
            @Param("keyword") String keyword,
            @Param("orderId") Long orderId,
            @Param("lineCode") String lineCode,
            @Param("status") String status,
            @Param("allLines") boolean allLines,
            @Param("lineCodes") Set<String> lineCodes
    );

    @Select(ORDER_SELECT + " WHERE o.id = #{orderId}")
    ReadinessRow selectOrder(@Param("orderId") long orderId);

    @Select("""
            SELECT code, name, short_name AS shortName
            FROM production_line
            WHERE active = 1
            ORDER BY code
            """)
    List<LineOption> selectLines();

    @Select("""
            SELECT code, name, active
            FROM person
            WHERE active = 1
            ORDER BY code
            """)
    List<PersonOption> selectPeople();

    @Select("SELECT code, name, active FROM person WHERE code = #{code}")
    PersonOption selectPerson(@Param("code") String code);

    @Insert("""
            INSERT INTO order_readiness
                (order_id, material_required_at, program_required_at,
                 material_completed_at, program_completed_at,
                 incoming_inspection_required, incoming_inspection_completed_at,
                 owner_person_code, missing_reason, updated_by)
            VALUES
                (#{orderId}, #{materialRequiredAt}, #{programRequiredAt},
                 #{materialCompletedAt}, #{programCompletedAt},
                 #{incomingInspectionRequired}, #{incomingInspectionCompletedAt},
                 #{ownerPersonCode}, #{missingReason}, #{userId})
            ON DUPLICATE KEY UPDATE
                material_required_at = VALUES(material_required_at),
                program_required_at = VALUES(program_required_at),
                material_completed_at = VALUES(material_completed_at),
                program_completed_at = VALUES(program_completed_at),
                incoming_inspection_required = VALUES(incoming_inspection_required),
                incoming_inspection_completed_at = VALUES(incoming_inspection_completed_at),
                owner_person_code = VALUES(owner_person_code),
                missing_reason = VALUES(missing_reason),
                updated_by = VALUES(updated_by)
            """)
    int upsert(
            @Param("orderId") long orderId,
            @Param("materialRequiredAt") LocalDateTime materialRequiredAt,
            @Param("programRequiredAt") LocalDateTime programRequiredAt,
            @Param("materialCompletedAt") LocalDateTime materialCompletedAt,
            @Param("programCompletedAt") LocalDateTime programCompletedAt,
            @Param("incomingInspectionRequired") boolean incomingInspectionRequired,
            @Param("incomingInspectionCompletedAt") LocalDateTime incomingInspectionCompletedAt,
            @Param("ownerPersonCode") String ownerPersonCode,
            @Param("missingReason") String missingReason,
            @Param("userId") Long userId
    );

    @Update("""
            UPDATE sales_order
            SET material_ready = #{materialReady},
                program_ready = #{programReady}
            WHERE id = #{orderId}
            """)
    int updateOrderReadyFlags(
            @Param("orderId") long orderId,
            @Param("materialReady") boolean materialReady,
            @Param("programReady") boolean programReady
    );

    record ReadinessRow(
            long orderId,
            String productionNo,
            String customerOrderNo,
            String productName,
            int qty,
            String orderStatus,
            String lineCode,
            String lineName,
            LocalDateTime orderDate,
            LocalDateTime dueAt,
            LocalDateTime orderReadyAt,
            LocalDateTime materialRequiredAt,
            LocalDateTime materialCompletedAt,
            LocalDateTime programRequiredAt,
            LocalDateTime programCompletedAt,
            boolean incomingInspectionRequired,
            LocalDateTime incomingInspectionCompletedAt,
            String ownerPersonCode,
            String ownerPersonName,
            String missingReason,
            LocalDateTime updatedAt,
            boolean legacyMaterialReady,
            boolean legacyProgramReady
    ) {
    }
}
