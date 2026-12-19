package com.machining.aps.report;

import com.machining.aps.report.ReportDtos.EquipmentOption;
import com.machining.aps.report.ReportDtos.OperationView;
import com.machining.aps.report.ReportPersistence.LockedLotOperation;
import com.machining.aps.report.ReportPersistence.LockedOperation;
import com.machining.aps.report.ReportPersistence.ReportRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ReportMapper {
    /**
     * Shared by the task-pool list, equipment options and submit validation.
     * Requires aliases oo (order_operation), o (sales_order) and e (equipment).
     */
    String COMPATIBLE_EQUIPMENT_CONDITIONS = """
            AND (
                e.machine_group = oo.operation_group
                OR EXISTS (
                    SELECT 1 FROM substitution_rule sr
                    WHERE sr.from_group = oo.operation_group
                      AND sr.to_group = e.machine_group
                      AND sr.active = 1
                )
            )
            AND (
                e.machine_group = 'qc'
                OR EXISTS (
                    SELECT 1 FROM equipment_line el
                    WHERE el.equipment_code = e.code
                      AND el.line_code = o.line_code
                )
            )
            AND CASE e.max_size
                    WHEN 'small' THEN 1 WHEN 'medium' THEN 2 WHEN 'long' THEN 3 ELSE 2
                END >= CASE o.size_code
                    WHEN 'small' THEN 1 WHEN 'medium' THEN 2 WHEN 'long' THEN 3 ELSE 2
                END
            """;

    @Select("""
            SELECT oo.id, oo.order_id AS orderId, oo.seq_no AS seqNo,
                   oo.planned_qty AS plannedQty, oo.completed_qty AS completedQty,
                   oo.scrap_qty AS scrapQty, oo.status, o.status AS orderStatus,
                   oo.first_article_required AS firstArticleRequired,
                   oo.execution_mode AS executionMode,
                   (SELECT MAX(oo2.seq_no) FROM order_operation oo2 WHERE oo2.order_id = oo.order_id)
                       AS lastSeqNo
            FROM order_operation oo
            JOIN sales_order o ON o.id = oo.order_id
            WHERE oo.id = #{operationId}
            FOR UPDATE
            """)
    LockedOperation lockOperation(@Param("operationId") long operationId);

    @Select("""
            SELECT lo.id, lo.lot_id AS lotId, l.lot_no AS lotNo,
                   lo.planned_qty AS plannedQty, lo.completed_qty AS completedQty,
                   lo.scrap_qty AS scrapQty, lo.status
            FROM lot_operation lo
            JOIN production_lot l ON l.id = lo.lot_id
            WHERE lo.order_operation_id = #{operationId}
              AND (#{lotId,jdbcType=BIGINT} IS NULL OR lo.lot_id = #{lotId,jdbcType=BIGINT})
            ORDER BY CASE WHEN #{lotId,jdbcType=BIGINT} IS NULL AND l.lot_no = 'L01' THEN 0 ELSE 1 END,
                     l.id
            LIMIT 1
            FOR UPDATE
            """)
    LockedLotOperation lockLotOperation(@Param("operationId") long operationId,
                                        @Param("lotId") Long lotId);

    @Select("SELECT order_id FROM order_operation WHERE id = #{operationId}")
    Long selectOrderId(@Param("operationId") long operationId);

    @Select("""
            SELECT l.id AS lotId, l.lot_no AS lotNo,
                   lo.planned_qty AS plannedQty, lo.completed_qty AS completedQty,
                   lo.scrap_qty AS scrapQty,
                   lo.planned_qty - lo.completed_qty AS remainingQty, lo.status
            FROM lot_operation lo
            JOIN production_lot l ON l.id = lo.lot_id
            WHERE lo.order_operation_id = #{operationId}
            ORDER BY l.lot_no, l.id
            """)
    List<ReportDtos.LotOption> selectLotOptions(@Param("operationId") long operationId);

    @Select("""
            SELECT COUNT(*)
            FROM order_operation oo
            JOIN sales_order o ON o.id = oo.order_id
            WHERE oo.id = #{operationId}
              AND EXISTS (
                  SELECT 1
                  FROM person_equipment_qualification pq
                  JOIN person p ON p.code = pq.person_code AND p.active = 1
                  JOIN equipment e ON e.code = pq.equipment_code AND e.active = 1
                  WHERE pq.person_code = #{personCode}
            """ + COMPATIBLE_EQUIPMENT_CONDITIONS + """
              )
            """)
    int countTaskPoolOperation(@Param("operationId") long operationId,
                               @Param("personCode") String personCode);

    @Select("""
            SELECT id, order_operation_id AS operationId, lot_id AS lotId,
                   good_qty AS goodQty,
                   scrap_qty AS scrapQty, actual_minutes AS actualMinutes,
                   equipment_code AS equipmentCode, person_code AS personCode,
                   reporter_user_id AS reporterUserId, reported_at AS reportedAt,
                   idempotency_key AS idempotencyKey, started_at AS startedAt,
                   ended_at AS endedAt, defect_reason AS defectReason
            FROM work_report
            WHERE idempotency_key = #{key}
            """)
    ExistingReport findIdempotency(@Param("key") String key);

    @Insert("""
            INSERT INTO work_report
                (order_operation_id, lot_id, lot_operation_id, good_qty, scrap_qty,
                 defect_reason, actual_minutes, equipment_code, person_code,
                 reporter_user_id, idempotency_key, reported_at, started_at, ended_at)
            VALUES
                (#{operationId}, #{lotId}, #{lotOperationId}, #{goodQty}, #{scrapQty},
                 #{defectReason}, #{actualMinutes}, #{equipmentCode}, #{personCode},
                 #{reporterUserId}, #{idempotencyKey}, #{reportedAt}, #{startedAt}, #{endedAt})
            """)
    int insertReport(@Param("operationId") long operationId,
                     @Param("lotId") long lotId,
                     @Param("lotOperationId") long lotOperationId,
                     @Param("goodQty") int goodQty,
                     @Param("scrapQty") int scrapQty,
                     @Param("defectReason") String defectReason,
                     @Param("actualMinutes") java.math.BigDecimal actualMinutes,
                     @Param("equipmentCode") String equipmentCode,
                     @Param("personCode") String personCode,
                     @Param("reporterUserId") long reporterUserId,
                     @Param("idempotencyKey") String idempotencyKey,
                     @Param("reportedAt") LocalDateTime reportedAt,
                     @Param("startedAt") LocalDateTime startedAt,
                     @Param("endedAt") LocalDateTime endedAt);

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    @Update("""
            UPDATE order_operation
            SET completed_qty = completed_qty + #{goodQty},
                scrap_qty = scrap_qty + #{scrapQty},
                status = #{status},
                actual_start_at = COALESCE(actual_start_at, #{now}),
                actual_end_at = #{actualEndAt},
                actual_equipment_code = COALESCE(actual_equipment_code, #{equipmentCode}),
                actual_person_code = COALESCE(actual_person_code, #{personCode}),
                version = version + 1
            WHERE id = #{operationId}
            """)
    int updateProgress(@Param("operationId") long operationId,
                       @Param("goodQty") int goodQty,
                       @Param("scrapQty") int scrapQty,
                       @Param("status") String status,
                       @Param("actualEndAt") LocalDateTime actualEndAt,
                       @Param("equipmentCode") String equipmentCode,
                       @Param("personCode") String personCode,
                       @Param("now") LocalDateTime now);

    @Update("""
            UPDATE lot_operation
            SET completed_qty = completed_qty + #{goodQty},
                scrap_qty = scrap_qty + #{scrapQty},
                status = #{status},
                actual_start_at = COALESCE(actual_start_at, #{startedAt}),
                actual_end_at = #{actualEndAt},
                actual_equipment_code = COALESCE(actual_equipment_code, #{equipmentCode}),
                actual_person_code = COALESCE(actual_person_code, #{personCode}),
                version = version + 1
            WHERE id = #{lotOperationId}
            """)
    int updateLotProgress(@Param("lotOperationId") long lotOperationId,
                          @Param("goodQty") int goodQty,
                          @Param("scrapQty") int scrapQty,
                          @Param("status") String status,
                          @Param("actualEndAt") LocalDateTime actualEndAt,
                          @Param("equipmentCode") String equipmentCode,
                          @Param("personCode") String personCode,
                          @Param("startedAt") LocalDateTime startedAt);

    @Update("""
            UPDATE production_lot l
            SET l.completed_qty = COALESCE((
                    SELECT lo.completed_qty
                    FROM lot_operation lo
                    JOIN order_operation oo ON oo.id = lo.order_operation_id
                    WHERE lo.lot_id = l.id
                    ORDER BY oo.seq_no DESC, oo.id DESC
                    LIMIT 1
                ), 0),
                l.scrap_qty = COALESCE((
                    SELECT lo.scrap_qty
                    FROM lot_operation lo
                    JOIN order_operation oo ON oo.id = lo.order_operation_id
                    WHERE lo.lot_id = l.id
                    ORDER BY oo.seq_no DESC, oo.id DESC
                    LIMIT 1
                ), 0),
                l.actual_start_at = COALESCE(l.actual_start_at, #{startedAt}),
                l.status = CASE WHEN EXISTS (
                    SELECT 1 FROM lot_operation lo
                    WHERE lo.lot_id = l.id AND lo.status <> 'COMPLETED'
                ) THEN 'IN_PROGRESS' ELSE 'COMPLETED' END,
                l.actual_end_at = CASE WHEN EXISTS (
                    SELECT 1 FROM lot_operation lo
                    WHERE lo.lot_id = l.id AND lo.status <> 'COMPLETED'
                ) THEN NULL ELSE COALESCE(l.actual_end_at, #{now}) END
            WHERE l.id = #{lotId}
            """)
    int refreshLotSummary(@Param("lotId") long lotId,
                          @Param("startedAt") LocalDateTime startedAt,
                          @Param("now") LocalDateTime now);

    @Update("""
            UPDATE sales_order
            SET status = #{status}, version = version + 1
            WHERE id = #{orderId}
            """)
    int updateOrderStatus(@Param("orderId") long orderId, @Param("status") String status);

    @Select("""
            SELECT COUNT(*) FROM equipment WHERE code = #{code} AND active = 1
            """)
    int activeEquipment(@Param("code") String code);

    @Select("""
            SELECT COUNT(*) FROM person
            WHERE code = #{personCode} AND active = 1
            """)
    int activePerson(@Param("personCode") String personCode);

    @Select("""
            SELECT COUNT(*)
            FROM order_operation oo
            JOIN sales_order o ON o.id = oo.order_id
            WHERE oo.id = #{operationId}
              AND EXISTS (
                  SELECT 1
                  FROM person_equipment_qualification pq
                  JOIN person p ON p.code = pq.person_code AND p.active = 1
                  JOIN equipment e ON e.code = pq.equipment_code AND e.active = 1
                  WHERE pq.person_code = #{personCode}
                    AND e.code = #{equipmentCode}
            """ + COMPATIBLE_EQUIPMENT_CONDITIONS + """
              )
            """)
    int countUsableEquipment(@Param("operationId") long operationId,
                             @Param("personCode") String personCode,
                             @Param("equipmentCode") String equipmentCode);

    @Select("""
            SELECT e.code, e.name, e.machine_group AS machineGroup
            FROM order_operation oo
            JOIN sales_order o ON o.id = oo.order_id
            JOIN equipment e ON e.active = 1
            JOIN person_equipment_qualification pq ON pq.equipment_code = e.code
            JOIN person p ON p.code = pq.person_code AND p.active = 1
            WHERE oo.id = #{operationId}
              AND pq.person_code = #{personCode}
            """ + COMPATIBLE_EQUIPMENT_CONDITIONS + """
            ORDER BY CASE WHEN e.machine_group = oo.operation_group THEN 0 ELSE 1 END,
                     e.code
            """)
    List<EquipmentOption> selectCompatibleEquipment(@Param("operationId") long operationId,
                                                    @Param("personCode") String personCode);

    String ORDER_SCOPE_FILTERS = """
            <if test="orderId != null">AND o.id = #{orderId}</if>
            <if test="restrictLines">
                <choose>
                    <when test="lineCodes != null and lineCodes.size() > 0">
                        AND o.line_code IN
                        <foreach collection="lineCodes" item="lineCode" open="(" separator="," close=")">
                            #{lineCode}
                        </foreach>
                    </when>
                    <otherwise>AND 1 = 0</otherwise>
                </choose>
            </if>
            """;

    /**
     * Requires aliases oo and o. Used both to find orders with a matching operation
     * and to filter the final operation projection.
     */
    String OPERATION_MATCH_FILTERS = """
            AND COALESCE(oo.execution_mode, 'INTERNAL') &lt;&gt; 'OUTSOURCING'
            <if test="personCode != null">
                AND EXISTS (
                    SELECT 1
                    FROM person_equipment_qualification pq
                    JOIN person p ON p.code = pq.person_code AND p.active = 1
                    JOIN equipment e ON e.code = pq.equipment_code AND e.active = 1
                    WHERE pq.person_code = #{personCode}
            """ + COMPATIBLE_EQUIPMENT_CONDITIONS + """
                )
            </if>
            <if test="!includeCompleted">AND oo.status &lt;&gt; 'COMPLETED'</if>
            <if test="keyword != null and keyword != ''">
                AND (o.production_no LIKE CONCAT('%', #{keyword}, '%')
                     OR o.customer_order_no LIKE CONCAT('%', #{keyword}, '%')
                     OR o.product_name LIKE CONCAT('%', #{keyword}, '%')
                     OR oo.operation_name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            """;

    @Select("""
            <script>
            WITH eligible_order AS (
                SELECT o.id, o.due_at
                FROM sales_order o
                WHERE o.status &lt;&gt; 'CANCELLED'
            """ + ORDER_SCOPE_FILTERS + """
                  AND (
                      SELECT COUNT(*)
                      FROM order_operation oo
                      WHERE oo.order_id = o.id
            """ + OPERATION_MATCH_FILTERS + """
                  ) &gt; 0
                ORDER BY o.due_at, o.id
                LIMIT #{limit}
            )
            SELECT oo.id, oo.order_id AS orderId, o.production_no AS productionNo,
                   o.customer_order_no AS customerOrderNo, o.product_name AS productName,
                   oo.seq_no AS seqNo,
                   (SELECT MAX(oo2.seq_no) FROM order_operation oo2
                    WHERE oo2.order_id = oo.order_id) AS lastSeqNo,
                   oo.operation_name AS operationName, oo.operation_group AS operationGroup,
                   oo.planned_qty AS plannedQty, oo.completed_qty AS completedQty,
                   oo.scrap_qty AS scrapQty, oo.planned_qty - oo.completed_qty AS remainingQty,
                   oo.status, o.status AS orderStatus, o.due_at AS dueAt,
                   oo.actual_start_at AS actualStartAt, oo.actual_end_at AS actualEndAt,
                   oo.actual_equipment_code AS actualEquipmentCode,
                   oo.actual_person_code AS actualPersonCode
            FROM eligible_order eo
            JOIN sales_order o ON o.id = eo.id
            JOIN order_operation oo ON oo.order_id = o.id
            WHERE o.status &lt;&gt; 'CANCELLED'
            """ + ORDER_SCOPE_FILTERS + OPERATION_MATCH_FILTERS + """
            ORDER BY eo.due_at, eo.id, oo.seq_no
            LIMIT #{limit}
            </script>
            """)
    List<OperationView> selectOperations(@Param("orderId") Long orderId,
                                         @Param("keyword") String keyword,
                                         @Param("includeCompleted") boolean includeCompleted,
                                         @Param("personCode") String personCode,
                                         @Param("restrictLines") boolean restrictLines,
                                         @Param("lineCodes") java.util.Set<String> lineCodes,
                                         @Param("limit") int limit);

    @Select("""
            <script>
            SELECT wr.id, wr.order_operation_id AS operationId, oo.order_id AS orderId,
                   o.production_no AS productionNo, o.customer_order_no AS customerOrderNo,
                   oo.seq_no AS seqNo, oo.operation_name AS operationName,
                   wr.good_qty AS goodQty, wr.scrap_qty AS scrapQty,
                   wr.actual_minutes AS actualMinutes,
                   wr.equipment_code AS equipmentCode, e.name AS equipmentName,
                   wr.person_code AS personCode, p.name AS personName,
                   wr.reporter_user_id AS reporterUserId, u.display_name AS reporterName,
                   wr.reported_at AS reportedAt, wr.idempotency_key AS idempotencyKey,
                   wr.lot_id AS lotId, l.lot_no AS lotNo, wr.started_at AS startedAt,
                   wr.ended_at AS endedAt, wr.defect_reason AS defectReason
            FROM work_report wr
            JOIN order_operation oo ON oo.id = wr.order_operation_id
            JOIN sales_order o ON o.id = oo.order_id
            LEFT JOIN equipment e ON e.code = wr.equipment_code
            LEFT JOIN person p ON p.code = wr.person_code
            LEFT JOIN app_user u ON u.id = wr.reporter_user_id
            LEFT JOIN production_lot l ON l.id = wr.lot_id
            <where>
                <if test="personCode != null">AND wr.person_code = #{personCode}</if>
                <if test="orderId != null">AND oo.order_id = #{orderId}</if>
                <if test="restrictLines">
                    <choose>
                        <when test="lineCodes != null and lineCodes.size() > 0">
                            AND o.line_code IN
                            <foreach collection="lineCodes" item="lineCode" open="(" separator="," close=")">
                                #{lineCode}
                            </foreach>
                        </when>
                        <otherwise>AND 1 = 0</otherwise>
                    </choose>
                </if>
            </where>
            ORDER BY wr.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<ReportRow> selectReports(@Param("orderId") Long orderId,
                                  @Param("personCode") String personCode,
                                  @Param("restrictLines") boolean restrictLines,
                                  @Param("lineCodes") java.util.Set<String> lineCodes,
                                  @Param("limit") int limit);

    @Select("""
            SELECT wr.id, wr.order_operation_id AS operationId, oo.order_id AS orderId,
                   o.production_no AS productionNo, o.customer_order_no AS customerOrderNo,
                   oo.seq_no AS seqNo, oo.operation_name AS operationName,
                   wr.good_qty AS goodQty, wr.scrap_qty AS scrapQty,
                   wr.actual_minutes AS actualMinutes,
                   wr.equipment_code AS equipmentCode, e.name AS equipmentName,
                   wr.person_code AS personCode, p.name AS personName,
                   wr.reporter_user_id AS reporterUserId, u.display_name AS reporterName,
                   wr.reported_at AS reportedAt, wr.idempotency_key AS idempotencyKey,
                   wr.lot_id AS lotId, l.lot_no AS lotNo, wr.started_at AS startedAt,
                   wr.ended_at AS endedAt, wr.defect_reason AS defectReason
            FROM work_report wr
            JOIN order_operation oo ON oo.id = wr.order_operation_id
            JOIN sales_order o ON o.id = oo.order_id
            LEFT JOIN equipment e ON e.code = wr.equipment_code
            LEFT JOIN person p ON p.code = wr.person_code
            LEFT JOIN app_user u ON u.id = wr.reporter_user_id
            LEFT JOIN production_lot l ON l.id = wr.lot_id
            WHERE wr.id = #{id}
            """)
    ReportRow selectReport(@Param("id") long id);

    record ExistingReport(long id, long operationId, Long lotId, int goodQty, int scrapQty,
                          java.math.BigDecimal actualMinutes, String equipmentCode,
                          String personCode, Long reporterUserId, String idempotencyKey,
                          LocalDateTime startedAt, LocalDateTime endedAt, String defectReason) {
    }
}
