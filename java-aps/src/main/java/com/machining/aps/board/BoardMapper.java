package com.machining.aps.board;

import com.machining.aps.board.BoardDtos.LineOption;
import com.machining.aps.board.BoardDtos.RunView;
import com.machining.aps.board.BoardDtos.SignatureView;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Mapper
public interface BoardMapper {
    @Select("""
            SELECT id, status, flow_status AS flowStatus, published_at AS publishedAt,
                   approved_at AS approvedAt, signed_at AS signedAt, note
            FROM schedule_run
            WHERE status = 'PUBLISHED'
            ORDER BY published_at DESC, id DESC
            LIMIT 1
            """)
    RunView selectPublishedRun();

    @Select("""
            <script>
            SELECT st.id,
                   st.order_id AS orderId,
                   o.production_no AS productionNo,
                   o.customer_order_no AS customerOrderNo,
                   o.product_name AS productName,
                   o.line_code AS lineCode,
                   pl.short_name AS lineName,
                   l.lot_no AS lotNo,
                   st.split_no AS splitNo,
                   st.order_operation_id AS orderOperationId,
                   oo.seq_no AS operationSeq,
                   oo.operation_name AS operationName,
                   st.equipment_code AS equipmentCode,
                   e.name AS equipmentName,
                   e.machine_group AS equipmentGroup,
                   st.person_code AS personCode,
                   p.name AS personName,
                   st.start_at AS startAt,
                   st.end_at AS endAt,
                   st.allocated_qty AS allocatedQty,
                   o.qty AS orderQty,
                   COALESCE(lo.planned_qty, oo.planned_qty) AS operationPlannedQty,
                   COALESCE(lo.completed_qty, 0) AS completedQty,
                   COALESCE(lo.scrap_qty, 0) AS scrapQty,
                   COALESCE(lo.status, oo.status) AS operationStatus,
                   COALESCE(lo.actual_start_at, oo.actual_start_at) AS actualStartAt,
                   COALESCE(lo.actual_end_at, oo.actual_end_at) AS actualEndAt,
                   st.alternative,
                   st.unassigned,
                   st.frozen,
                   o.due_at AS dueAt,
                   o.material_ready AS materialReady,
                   o.program_ready AS programReady,
                   COALESCE(r.incoming_inspection_required, 0) AS incomingInspectionRequired,
                   r.incoming_inspection_completed_at AS incomingInspectionCompletedAt
            FROM schedule_task st
            JOIN sales_order o ON o.id = st.order_id
            JOIN order_operation oo ON oo.id = st.order_operation_id
            JOIN production_lot l ON l.id = st.lot_id
            JOIN production_line pl ON pl.code = o.line_code
            LEFT JOIN lot_operation lo ON lo.lot_id = st.lot_id
                AND lo.order_operation_id = st.order_operation_id
            LEFT JOIN equipment e ON e.code = st.equipment_code
            LEFT JOIN person p ON p.code = st.person_code
            LEFT JOIN order_readiness r ON r.order_id = o.id
            WHERE st.run_id = #{runId}
              AND (st.start_at IS NULL OR
                   (st.start_at &lt; #{to} AND COALESCE(st.end_at, st.start_at) &gt; #{from}))
              <if test="lineCode != null and lineCode != ''">
                  AND o.line_code = #{lineCode}
              </if>
              <if test="equipmentCode != null and equipmentCode != ''">
                  AND st.equipment_code = #{equipmentCode}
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
            ORDER BY o.line_code,
                     COALESCE(st.equipment_code, 'ZZZ'),
                     COALESCE(st.start_at, '9999-12-31 23:59:59'),
                     o.due_at,
                     st.id
            </script>
            """)
    List<TaskRow> selectTasks(
            @Param("runId") long runId,
            @Param("lineCode") String lineCode,
            @Param("equipmentCode") String equipmentCode,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("allLines") boolean allLines,
            @Param("lineCodes") Set<String> lineCodes
    );

    @Select("""
            SELECT code, name, short_name AS shortName
            FROM production_line
            WHERE active = 1
            ORDER BY code
            """)
    List<LineOption> selectLines();

    @Select("""
            SELECT id, weekday, start_minute AS startMinute, end_minute AS endMinute, active
            FROM weekly_shift
            WHERE active = 1
            ORDER BY weekday, start_minute
            """)
    List<ShiftRow> selectShifts();

    @Select("""
            SELECT exception_date AS exceptionDate, working,
                   start_minute AS startMinute, end_minute AS endMinute, note
            FROM calendar_exception
            WHERE exception_date BETWEEN #{fromDate} AND #{toDate}
            """)
    List<ExceptionRow> selectExceptions(@Param("fromDate") LocalDate fromDate,
                                        @Param("toDate") LocalDate toDate);

    @Select("""
            <script>
            SELECT a.id, a.node, a.status, a.line_code AS lineCode,
                   u.display_name AS actedByName,
                   a.requested_at AS requestedAt, a.acted_at AS actedAt
            FROM plan_approval a
            LEFT JOIN app_user u ON u.id = a.acted_by
            WHERE a.run_id = #{runId}
              AND a.node = 'SIGN'
              <if test="lineCode != null and lineCode != ''">
                  AND (a.line_code = #{lineCode} OR a.line_code IS NULL)
              </if>
              <if test="!allLines">
                  <choose>
                      <when test="lineCodes != null and lineCodes.size() > 0">
                          AND a.line_code IN
                          <foreach collection="lineCodes" item="code" open="(" separator="," close=")">
                              #{code}
                          </foreach>
                      </when>
                      <otherwise>AND 1 = 0</otherwise>
                  </choose>
              </if>
            ORDER BY a.line_code, a.id
            </script>
            """)
    List<SignatureView> selectSignatures(@Param("runId") long runId,
                                         @Param("lineCode") String lineCode,
                                         @Param("allLines") boolean allLines,
                                         @Param("lineCodes") Set<String> lineCodes);

    record TaskRow(
            long id,
            long orderId,
            String productionNo,
            String customerOrderNo,
            String productName,
            String lineCode,
            String lineName,
            String lotNo,
            int splitNo,
            long orderOperationId,
            int operationSeq,
            String operationName,
            String equipmentCode,
            String equipmentName,
            String equipmentGroup,
            String personCode,
            String personName,
            LocalDateTime startAt,
            LocalDateTime endAt,
            int allocatedQty,
            int orderQty,
            int operationPlannedQty,
            int completedQty,
            int scrapQty,
            String operationStatus,
            LocalDateTime actualStartAt,
            LocalDateTime actualEndAt,
            boolean alternative,
            boolean unassigned,
            boolean frozen,
            LocalDateTime dueAt,
            boolean materialReady,
            boolean programReady,
            boolean incomingInspectionRequired,
            LocalDateTime incomingInspectionCompletedAt
    ) {
    }

    record ShiftRow(int weekday, int startMinute, int endMinute, boolean active) {
    }

    record ExceptionRow(LocalDate exceptionDate, boolean working,
                        Integer startMinute, Integer endMinute, String note) {
    }
}
