package com.machining.aps.workflow;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface WorkflowMapper {
    @Select("""
            <script>
            SELECT r.id, r.request_no AS requestNo, r.request_type AS requestType,
                   r.entity_type AS entityType, r.entity_id AS entityId, r.title,
                   r.payload_json AS payloadJson, r.status,
                   r.requested_by AS requestedBy, requester.display_name AS requestedByName,
                   r.decided_by AS decidedBy, decider.display_name AS decidedByName,
                   r.decided_at AS decidedAt, r.decision_comment AS decisionComment,
                   r.created_at AS createdAt, r.updated_at AS updatedAt
            FROM workflow_request r
            JOIN app_user requester ON requester.id = r.requested_by
            LEFT JOIN app_user decider ON decider.id = r.decided_by
            <where>
                <if test="status != null">AND r.status = #{status}</if>
                <if test="requestType != null">AND r.request_type = #{requestType}</if>
                AND r.id &lt; #{beforeId}
            </where>
            ORDER BY r.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<RequestRow> selectRequests(@Param("status") String status,
                                    @Param("requestType") String requestType,
                                    @Param("limit") int limit,
                                    @Param("beforeId") long beforeId);

    @Select("""
            SELECT r.id, r.request_no AS requestNo, r.request_type AS requestType,
                   r.entity_type AS entityType, r.entity_id AS entityId, r.title,
                   r.payload_json AS payloadJson, r.status,
                   r.requested_by AS requestedBy, requester.display_name AS requestedByName,
                   r.decided_by AS decidedBy, decider.display_name AS decidedByName,
                   r.decided_at AS decidedAt, r.decision_comment AS decisionComment,
                   r.created_at AS createdAt, r.updated_at AS updatedAt
            FROM workflow_request r
            JOIN app_user requester ON requester.id = r.requested_by
            LEFT JOIN app_user decider ON decider.id = r.decided_by
            WHERE r.id = #{id}
            """)
    RequestRow selectRequest(@Param("id") long id);

    @Select("""
            SELECT r.id, r.request_no AS requestNo, r.request_type AS requestType,
                   r.entity_type AS entityType, r.entity_id AS entityId, r.title,
                   r.payload_json AS payloadJson, r.status,
                   r.requested_by AS requestedBy, requester.display_name AS requestedByName,
                   r.decided_by AS decidedBy, decider.display_name AS decidedByName,
                   r.decided_at AS decidedAt, r.decision_comment AS decisionComment,
                   r.created_at AS createdAt, r.updated_at AS updatedAt
            FROM workflow_request r
            JOIN app_user requester ON requester.id = r.requested_by
            LEFT JOIN app_user decider ON decider.id = r.decided_by
            WHERE r.id = #{id}
            FOR UPDATE
            """)
    RequestRow lockRequest(@Param("id") long id);

    @Select("""
            SELECT a.id, a.action, a.comment, a.detail_json AS detailJson,
                   a.actor_user_id AS actorUserId, u.display_name AS actorName,
                   a.created_at AS createdAt
            FROM workflow_action a
            LEFT JOIN app_user u ON u.id = a.actor_user_id
            WHERE a.request_id = #{requestId}
            ORDER BY a.id
            """)
    List<ActionRow> selectActions(@Param("requestId") long requestId);

    @Select("""
            SELECT id, request_hash AS requestHash
            FROM workflow_request
            WHERE requested_by = #{requestedBy} AND idempotency_key = #{requestKey}
            """)
    IdempotencyRow selectByIdempotencyKey(@Param("requestedBy") long requestedBy,
                                          @Param("requestKey") String requestKey);

    @Update("""
            INSERT INTO workflow_request
                (request_no, idempotency_key, request_type, entity_type, entity_id, title,
                 payload_json, request_hash, status, requested_by, created_at, updated_at)
            VALUES
                (#{requestNo}, #{requestKey}, #{requestType}, #{entityType}, #{entityId}, #{title},
                 #{payloadJson}, #{requestHash}, 'PENDING', #{requestedBy}, #{now}, #{now})
            """)
    int insertRequest(@Param("requestNo") String requestNo,
                      @Param("requestKey") String requestKey,
                      @Param("requestType") String requestType,
                      @Param("entityType") String entityType,
                      @Param("entityId") String entityId,
                      @Param("title") String title,
                      @Param("payloadJson") String payloadJson,
                      @Param("requestHash") String requestHash,
                      @Param("requestedBy") long requestedBy,
                      @Param("now") LocalDateTime now);

    @Update("""
            INSERT INTO workflow_action
                (request_id, action, comment, detail_json, actor_user_id, created_at)
            VALUES
                (#{requestId}, #{action}, #{comment}, #{detailJson}, #{actorUserId}, #{now})
            """)
    int insertAction(@Param("requestId") long requestId,
                     @Param("action") String action,
                     @Param("comment") String comment,
                     @Param("detailJson") String detailJson,
                     @Param("actorUserId") Long actorUserId,
                     @Param("now") LocalDateTime now);

    @Update("""
            UPDATE workflow_request
            SET status = #{status}, decided_by = #{decidedBy}, decided_at = #{now},
                decision_comment = #{comment}, updated_at = #{now}
            WHERE id = #{id} AND status = 'PENDING'
            """)
    int decideRequest(@Param("id") long id,
                      @Param("status") String status,
                      @Param("decidedBy") long decidedBy,
                      @Param("comment") String comment,
                      @Param("now") LocalDateTime now);

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    @Select("""
            SELECT id, production_no AS productionNo, line_code AS lineCode, status,
                   due_at AS dueAt, internal_due_at AS internalDueAt,
                   shipping_buffer_minutes AS shippingBufferMinutes,
                   urgent_level AS urgentLevel
            FROM sales_order WHERE id = #{id} FOR UPDATE
            """)
    WorkflowOrderRow lockOrder(@Param("id") long id);

    @Select("""
            SELECT id, order_id AS orderId, seq_no AS seqNo, operation_name AS operationName,
                   setup_minutes AS setupMinutes, unit_minutes AS unitMinutes
            FROM order_operation
            WHERE id = #{id} AND order_id = #{orderId}
            FOR UPDATE
            """)
    WorkflowOperationRow lockOperation(@Param("id") long id, @Param("orderId") long orderId);

    @Update("UPDATE sales_order SET urgent_level = #{urgentLevel} WHERE id = #{id}")
    int updateUrgentLevel(@Param("id") long id, @Param("urgentLevel") int urgentLevel);

    @Update("""
            UPDATE order_operation
            SET setup_minutes = #{setupMinutes}, unit_minutes = #{unitMinutes}
            WHERE id = #{id} AND order_id = #{orderId}
            """)
    int updateOperationMinutes(@Param("id") long id,
                               @Param("orderId") long orderId,
                               @Param("setupMinutes") double setupMinutes,
                               @Param("unitMinutes") double unitMinutes);

    @Update("""
            UPDATE sales_order
            SET due_at = #{dueAt}, internal_due_at = #{internalDueAt}
            WHERE id = #{id}
            """)
    int updateDueDates(@Param("id") long id,
                       @Param("dueAt") LocalDateTime dueAt,
                       @Param("internalDueAt") LocalDateTime internalDueAt);

    @Update("""
            INSERT INTO resource_calendar_window
                (window_type, resource_type, resource_code, start_at, end_at,
                 request_id, active, note, created_by, created_at)
            VALUES
                ('OVERTIME', #{resourceType}, #{resourceCode}, #{startAt}, #{endAt},
                 #{requestId}, 1, #{note}, #{createdBy}, #{now})
            """)
    int insertOvertimeWindow(@Param("requestId") long requestId,
                             @Param("resourceType") String resourceType,
                             @Param("resourceCode") String resourceCode,
                             @Param("startAt") LocalDateTime startAt,
                             @Param("endAt") LocalDateTime endAt,
                             @Param("note") String note,
                             @Param("createdBy") long createdBy,
                             @Param("now") LocalDateTime now);

    @Select("SELECT code FROM equipment WHERE code = #{code} AND active = 1")
    String activeEquipment(@Param("code") String code);

    @Select("SELECT code FROM person WHERE code = #{code} AND active = 1")
    String activePerson(@Param("code") String code);

    @Select("SELECT code FROM work_group WHERE code = #{code} AND active = 1")
    String activeGroup(@Param("code") String code);

    @Select("""
            SELECT el.line_code
            FROM equipment_line el
            JOIN production_line l ON l.code = el.line_code AND l.active = 1
            WHERE el.equipment_code = #{equipmentCode}
            ORDER BY el.line_code
            """)
    List<String> selectEquipmentLines(@Param("equipmentCode") String equipmentCode);

    @Select("""
            SELECT wg.line_code
            FROM person p
            LEFT JOIN work_group wg ON wg.code = p.group_code
            WHERE p.code = #{personCode} AND p.active = 1
            """)
    String selectPersonLine(@Param("personCode") String personCode);

    @Select("SELECT line_code FROM work_group WHERE code = #{groupCode} AND active = 1")
    String selectGroupLine(@Param("groupCode") String groupCode);

    @Select("""
            SELECT code FROM person
            WHERE group_code = #{groupCode} AND active = 1
            ORDER BY code
            """)
    List<String> selectGroupPersonCodes(@Param("groupCode") String groupCode);

    @Select("""
            <script>
            SELECT o.id, o.production_no AS productionNo,
                   o.customer_order_no AS customerOrderNo, o.product_name AS productName,
                   o.line_code AS lineCode, o.status, o.due_at AS dueAt,
                   o.internal_due_at AS internalDueAt, o.urgent_level AS urgentLevel
            FROM sales_order o
            WHERE o.status NOT IN ('COMPLETED', 'CANCELLED')
            <if test="keyword != null">
                AND (o.production_no LIKE CONCAT('%', #{keyword}, '%')
                     OR o.customer_order_no LIKE CONCAT('%', #{keyword}, '%')
                     OR o.product_name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="!allScopes">
                AND o.line_code IN
                <foreach collection="lineCodes" item="line" open="(" separator="," close=")">
                    #{line}
                </foreach>
            </if>
            ORDER BY o.due_at, o.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<OrderOptionRow> selectOrderOptions(@Param("keyword") String keyword,
                                            @Param("limit") int limit,
                                            @Param("allScopes") boolean allScopes,
                                            @Param("lineCodes") List<String> lineCodes);

    @Select("""
            SELECT id, seq_no AS seqNo, operation_name AS operationName,
                   setup_minutes AS setupMinutes, unit_minutes AS unitMinutes
            FROM order_operation
            WHERE order_id = #{orderId}
            ORDER BY seq_no, id
            """)
    List<OperationOptionRow> selectOperationOptions(@Param("orderId") long orderId);

    @Select("""
            SELECT e.code, e.name, el.line_code AS lineCode
            FROM equipment e
            LEFT JOIN equipment_line el ON el.equipment_code = e.code
            WHERE e.active = 1
            ORDER BY e.code, el.line_code
            """)
    List<EquipmentOptionRow> selectEquipmentOptions();

    @Select("""
            SELECT p.code, p.name, wg.line_code AS lineCode
            FROM person p
            LEFT JOIN work_group wg ON wg.code = p.group_code
            WHERE p.active = 1
            ORDER BY p.code
            """)
    List<PersonOptionRow> selectPersonOptions();

    @Select("""
            SELECT code, name, line_code AS lineCode
            FROM work_group
            WHERE active = 1
            ORDER BY code
            """)
    List<GroupOptionRow> selectGroupOptions();

    record OrderOptionRow(
            long id, String productionNo, String customerOrderNo, String productName,
            String lineCode, String status, LocalDateTime dueAt,
            LocalDateTime internalDueAt, int urgentLevel
    ) {
    }

    record OperationOptionRow(
            long id, int seqNo, String operationName,
            double setupMinutes, double unitMinutes
    ) {
    }

    record EquipmentOptionRow(String code, String name, String lineCode) {
    }

    record PersonOptionRow(String code, String name, String lineCode) {
    }

    record GroupOptionRow(String code, String name, String lineCode) {
    }

    record IdempotencyRow(long id, String requestHash) {
    }

    record RequestRow(
            long id, String requestNo, String requestType, String entityType, String entityId,
            String title, String payloadJson, String status, long requestedBy,
            String requestedByName, Long decidedBy, String decidedByName,
            LocalDateTime decidedAt, String decisionComment,
            LocalDateTime createdAt, LocalDateTime updatedAt
    ) {
    }

    record ActionRow(
            long id, String action, String comment, String detailJson, Long actorUserId,
            String actorName, LocalDateTime createdAt
    ) {
    }

    record WorkflowOrderRow(
            long id, String productionNo, String lineCode, String status,
            LocalDateTime dueAt, LocalDateTime internalDueAt, int shippingBufferMinutes,
            int urgentLevel
    ) {
    }

    record WorkflowOperationRow(
            long id, long orderId, int seqNo, String operationName,
            double setupMinutes, double unitMinutes
    ) {
    }
}
