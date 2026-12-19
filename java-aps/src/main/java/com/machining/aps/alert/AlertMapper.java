package com.machining.aps.alert;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AlertMapper {

    record EquipmentRow(String code, String name, String machineGroup) {
    }

    record EquipmentLineRow(String equipmentCode, String lineCode) {
    }

    record PersonLineRow(String personCode, String lineCode) {
    }

    record WorkGroupRow(String code, String name, String lineCode) {
    }

    record LineRow(String code, String name, String shortName) {
    }

    record DowntimeRow(long id, String equipmentCode, String equipmentName,
                       LocalDateTime startAt, LocalDateTime endAt, String reason, String kind) {
    }

    record LeaveRow(long id, String personCode, String personName, String groupCode,
                    LocalDateTime startAt, LocalDateTime endAt, String reason) {
    }

    record MaintenanceRow(long id, String equipmentCode, String equipmentName, String title,
                          int durationMinutes, LocalDateTime nextDueAt, LocalDateTime lastDoneAt) {
    }

    record OutsourcingRow(long id, String outsourcingNo, String vendorName, long orderId,
                          String productionNo, String customerOrderNo, String lineCode, String lineName,
                          int qty, LocalDateTime expectedReturnAt, LocalDateTime returnedAt, String status) {
    }

    record InspectionRow(long id, String productionNo, long orderId, String customerOrderNo,
                         String lineCode, String lineName, String inspectionType, String result,
                         LocalDateTime inspectedAt, String defectReason) {
    }

    record InspectionSlaRow(long id, String productionNo, long orderId, String customerOrderNo,
                            String lineCode, String lineName, String inspectionType,
                            LocalDateTime createdAt) {
    }

    record WorkflowRow(long id, String requestNo, String requestType, String entityType, String entityId,
                       String title, String payloadJson, LocalDateTime createdAt, long requestedBy,
                       Long decidedBy, String requestedByName, String currentLineCode) {
    }

    record PlanApprovalRow(long id, long runId, String node, String lineCode, String lineName,
                           LocalDateTime requestedAt, String requestedByName) {
    }

    record AckRow(String alertKey, LocalDateTime acknowledgedAt) {
    }

    @Select("SELECT code, name, short_name AS shortName FROM production_line ORDER BY code")
    List<LineRow> selectLines();

    @Select("SELECT code, name, machine_group AS machineGroup FROM equipment ORDER BY code")
    List<EquipmentRow> selectEquipment();

    @Select("SELECT equipment_code AS equipmentCode, line_code AS lineCode FROM equipment_line")
    List<EquipmentLineRow> selectEquipmentLines();

    @Select("SELECT code, name, line_code AS lineCode FROM work_group ORDER BY code")
    List<WorkGroupRow> selectWorkGroups();

    @Select("SELECT DISTINCT p.code AS personCode, wg.line_code AS lineCode "
            + "FROM person p JOIN work_group wg ON wg.code = p.group_code "
            + "WHERE wg.line_code IS NOT NULL "
            + "UNION "
            + "SELECT DISTINCT pq.person_code AS personCode, el.line_code AS lineCode "
            + "FROM person_equipment_qualification pq "
            + "JOIN equipment_line el ON el.equipment_code = pq.equipment_code")
    List<PersonLineRow> selectPersonLines();

    @Select("SELECT d.id, d.equipment_code AS equipmentCode, e.name AS equipmentName, "
            + "d.start_at AS startAt, d.end_at AS endAt, d.reason, d.kind "
            + "FROM equipment_downtime d JOIN equipment e ON e.code = d.equipment_code "
            + "WHERE d.cancelled = 0 AND d.end_at > #{now} AND d.start_at <= #{to} "
            + "ORDER BY d.start_at, d.id")
    List<DowntimeRow> selectActiveDowntime(@Param("now") LocalDateTime now, @Param("to") LocalDateTime to);

    @Select("SELECT l.id, l.person_code AS personCode, p.name AS personName, p.group_code AS groupCode, "
            + "l.start_at AS startAt, l.end_at AS endAt, l.reason "
            + "FROM person_leave l JOIN person p ON p.code = l.person_code "
            + "WHERE l.cancelled = 0 AND l.end_at > #{now} AND l.start_at <= #{to} "
            + "ORDER BY l.start_at, l.id")
    List<LeaveRow> selectActiveLeave(@Param("now") LocalDateTime now, @Param("to") LocalDateTime to);

    @Select("SELECT m.id, m.equipment_code AS equipmentCode, e.name AS equipmentName, m.title, "
            + "m.duration_minutes AS durationMinutes, m.next_due_at AS nextDueAt, m.last_done_at AS lastDoneAt "
            + "FROM maintenance_plan m JOIN equipment e ON e.code = m.equipment_code "
            + "WHERE m.active = 1 AND m.next_due_at <= #{to} "
            + "ORDER BY m.next_due_at, m.id")
    List<MaintenanceRow> selectDueMaintenance(@Param("to") LocalDateTime to);

    @Select("SELECT o.id, o.outsourcing_no AS outsourcingNo, o.vendor_name AS vendorName, "
            + "o.order_id AS orderId, so.production_no AS productionNo, so.customer_order_no AS customerOrderNo, "
            + "so.line_code AS lineCode, pl.name AS lineName, "
            + "o.qty, o.expected_return_at AS expectedReturnAt, o.returned_at AS returnedAt, o.status "
            + "FROM outsourcing_order o "
            + "JOIN sales_order so ON so.id = o.order_id "
            + "LEFT JOIN production_line pl ON pl.code = so.line_code "
            + "WHERE so.status IN ('OPEN', 'IN_PROGRESS') "
            + "AND ((o.status IN ('SENT', 'PARTIALLY_RETURNED') AND o.expected_return_at IS NOT NULL "
            + "AND o.expected_return_at <= #{to}) OR o.status = 'RETURNED') "
            + "ORDER BY o.expected_return_at, o.id")
    List<OutsourcingRow> selectOutsourcingAlerts(@Param("to") LocalDateTime to);

    @Select("SELECT r.id, r.production_no AS productionNo, r.order_id AS orderId, "
            + "so.customer_order_no AS customerOrderNo, so.line_code AS lineCode, pl.name AS lineName, "
            + "r.inspection_type AS inspectionType, r.result, r.inspected_at AS inspectedAt, "
            + "r.defect_reason AS defectReason "
            + "FROM inspection_record r "
            + "JOIN sales_order so ON so.id = r.order_id "
            + "LEFT JOIN production_line pl ON pl.code = so.line_code "
            + "WHERE so.status IN ('OPEN', 'IN_PROGRESS') "
            + "AND ((r.result IN ('FAIL', 'REJECT', 'NG') AND r.disposition IS NULL) OR r.result = 'PENDING') "
            + "ORDER BY r.inspected_at DESC, r.id DESC")
    List<InspectionRow> selectInspectionAlerts();

    @Select("SELECT r.id, r.production_no AS productionNo, r.order_id AS orderId, "
            + "so.customer_order_no AS customerOrderNo, so.line_code AS lineCode, pl.name AS lineName, "
            + "r.inspection_type AS inspectionType, r.created_at AS createdAt "
            + "FROM inspection_record r "
            + "JOIN sales_order so ON so.id = r.order_id "
            + "LEFT JOIN production_line pl ON pl.code = so.line_code "
            + "WHERE so.status IN ('OPEN', 'IN_PROGRESS') AND r.result = 'PENDING' "
            + "AND r.inspection_type IN ('FIRST_ARTICLE', 'IQC') "
            + "ORDER BY r.created_at, r.id")
    List<InspectionSlaRow> selectPendingInspectionSla();

    @Select("SELECT w.id, w.request_no AS requestNo, w.request_type AS requestType, "
            + "w.entity_type AS entityType, w.entity_id AS entityId, w.title, "
            + "w.payload_json AS payloadJson, w.created_at AS createdAt, "
            + "w.requested_by AS requestedBy, w.decided_by AS decidedBy, "
            + "u.display_name AS requestedByName, "
            + "o.line_code AS currentLineCode "
            + "FROM workflow_request w JOIN app_user u ON u.id = w.requested_by "
            + "LEFT JOIN sales_order o ON w.entity_type = 'ORDER' "
            + "AND o.id = CAST(w.entity_id AS UNSIGNED) "
            + "WHERE w.status = 'PENDING' AND w.request_type IN ('URGENT', 'OVERTIME', 'WORKTIME', 'DUE_CHANGE') "
            + "ORDER BY w.created_at, w.id")
    List<WorkflowRow> selectPendingWorkflows();

    @Select("SELECT pa.id, pa.run_id AS runId, pa.node, pa.line_code AS lineCode, pl.name AS lineName, "
            + "pa.requested_at AS requestedAt, u.display_name AS requestedByName "
            + "FROM plan_approval pa "
            + "LEFT JOIN production_line pl ON pl.code = pa.line_code "
            + "LEFT JOIN app_user u ON u.id = pa.requested_by "
            + "WHERE pa.status = 'PENDING' AND pa.node IN ('APPROVE', 'SIGN') "
            + "AND pa.run_id IN (SELECT id FROM schedule_run WHERE status = 'DRAFT') "
            + "ORDER BY pa.requested_at, pa.id")
    List<PlanApprovalRow> selectPendingPlanApprovals();

    @Select("SELECT DISTINCT o.line_code FROM schedule_task st "
            + "JOIN sales_order o ON o.id = st.order_id WHERE st.run_id = #{runId} "
            + "ORDER BY o.line_code")
    List<String> selectRunLineCodes(@Param("runId") long runId);

    @Select("SELECT alert_key AS alertKey, acknowledged_at AS acknowledgedAt "
            + "FROM alert_acknowledgement WHERE user_id = #{userId}")
    List<AckRow> selectAcknowledgements(@Param("userId") long userId);

    @Insert("INSERT INTO alert_acknowledgement (user_id, alert_key, acknowledged_at) "
            + "VALUES (#{userId}, #{alertKey}, #{acknowledgedAt}) "
            + "ON DUPLICATE KEY UPDATE alert_key = alert_key")
    int insertAcknowledgement(@Param("userId") long userId,
                              @Param("alertKey") String alertKey,
                              @Param("acknowledgedAt") LocalDateTime acknowledgedAt);

    @Select("SELECT acknowledged_at FROM alert_acknowledgement "
            + "WHERE user_id = #{userId} AND alert_key = #{alertKey}")
    LocalDateTime selectAcknowledgementAt(@Param("userId") long userId, @Param("alertKey") String alertKey);

    @Delete("DELETE FROM alert_acknowledgement WHERE user_id = #{userId} AND alert_key = #{alertKey}")
    int deleteAcknowledgement(@Param("userId") long userId, @Param("alertKey") String alertKey);
}
