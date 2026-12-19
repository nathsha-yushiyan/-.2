package com.machining.aps.schedule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.auth.AppUserDetailsService;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;

import static com.machining.aps.support.TestRequests.post;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@org.springframework.security.test.context.support.WithUserDetails(
        value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ScheduleTaskLockIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AppUserDetailsService userDetailsService;

    @Autowired
    private SqlSessionTemplate sqlSessionTemplate;

    @Test
    void lotAndOrderLocksAreAuditedAndFrozenIntoExplicitParentPreview() throws Exception {
        JsonNode first = preview(null);
        long firstRunId = first.path("run").path("id").asLong();
        JsonNode task = findFirstSchedulableFirstOperation(first);
        assertThat(task).isNotNull();

        long taskId = task.path("id").asLong();
        long orderId = task.path("orderId").asLong();
        long orderOperationId = task.path("orderOperationId").asLong();
        long lotId = task.path("lotId").asLong();
        int splitNo = task.path("splitNo").asInt();
        int opIndex = task.path("opIndex").asInt();

        jdbcTemplate.update("UPDATE lot_operation SET locked = 0 WHERE lot_id = ? AND order_operation_id = ?",
                lotId, orderOperationId);
        jdbcTemplate.update("UPDATE order_operation SET locked = 0 WHERE id = ?", orderOperationId);
        int lotVersionBefore = lotVersion(lotId, orderOperationId);
        int orderVersionBefore = orderVersion(orderOperationId);
        int historicalLocked = jdbcTemplate.queryForObject(
                "SELECT locked FROM schedule_task WHERE id = ?", Integer.class, taskId);
        int historicalFrozen = jdbcTemplate.queryForObject(
                "SELECT frozen FROM schedule_task WHERE id = ?", Integer.class, taskId);

        mockMvc.perform(post("/api/schedule/tasks/{taskId}/lock", taskId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"   "}
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/schedule/tasks/{taskId}/lock-state", taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lotLocked").value(false))
                .andExpect(jsonPath("$.orderLocked").value(false))
                .andExpect(jsonPath("$.locked").value(false));

        mockMvc.perform(post("/api/schedule/tasks/{taskId}/lock", taskId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"  固定这道工序的设备和开始时间  ","scope":"LOT"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskId").value(taskId))
                .andExpect(jsonPath("$.scope").value("LOT"))
                .andExpect(jsonPath("$.lotLocked").value(true))
                .andExpect(jsonPath("$.orderLocked").value(false))
                .andExpect(jsonPath("$.locked").value(true));

        assertThat(lotVersion(lotId, orderOperationId)).isEqualTo(lotVersionBefore + 1);
        assertThat(orderVersion(orderOperationId)).isEqualTo(orderVersionBefore);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT locked FROM schedule_task WHERE id = ?", Integer.class, taskId))
                .isEqualTo(historicalLocked);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT frozen FROM schedule_task WHERE id = ?", Integer.class, taskId))
                .isEqualTo(historicalFrozen);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'SCHEDULE_TASK_LOCKED' AND entity_type = 'SCHEDULE_TASK'
                  AND entity_id = ?
                """, Integer.class, Long.toString(taskId))).isEqualTo(1);
        String auditJson = jdbcTemplate.queryForObject("""
                SELECT detail_json FROM audit_log
                WHERE action = 'SCHEDULE_TASK_LOCKED' AND entity_id = ?
                ORDER BY id DESC LIMIT 1
                """, String.class, Long.toString(taskId));
        assertThat(objectMapper.readTree(auditJson).path("reason").asText())
                .isEqualTo("固定这道工序的设备和开始时间");

        // Repeating the same state is audited but does not increment the optimistic version.
        mockMvc.perform(post("/api/schedule/tasks/{taskId}/lock", taskId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"重复锁定","scope":"LOT"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lotLocked").value(true));
        assertThat(lotVersion(lotId, orderOperationId)).isEqualTo(lotVersionBefore + 1);

        JsonNode second = preview(firstRunId);
        long secondRunId = second.path("run").path("id").asLong();
        assertThat(second.path("run").path("parentRunId").asLong()).isEqualTo(firstRunId);
        JsonNode frozen = findTask(second, orderId, lotId, opIndex, splitNo);
        assertThat(frozen).isNotNull();
        assertThat(frozen.path("frozen").asBoolean()).isTrue();
        assertThat(frozen.path("locked").asBoolean()).isTrue();
        assertThat(frozen.path("equipmentCode").asText()).isEqualTo(task.path("equipmentCode").asText());
        assertThat(frozen.path("personCode").asText()).isEqualTo(task.path("personCode").asText());
        assertThat(frozen.path("startAt").asText()).isEqualTo(task.path("startAt").asText());
        assertThat(frozen.path("allocatedQty").asInt()).isEqualTo(task.path("allocatedQty").asInt());

        mockMvc.perform(post("/api/schedule/tasks/{taskId}/lock", taskId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"同时锁定订单工序","scope":"ORDER"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lotLocked").value(true))
                .andExpect(jsonPath("$.orderLocked").value(true));
        assertThat(orderVersion(orderOperationId)).isEqualTo(orderVersionBefore + 1);

        long otherLotId = insertOtherLot(orderId, task.path("orderQty").asInt());
        jdbcTemplate.update("""
                INSERT INTO lot_operation (lot_id, order_operation_id, planned_qty)
                VALUES (?, ?, ?)
                """, otherLotId, orderOperationId, task.path("orderQty").asInt());

        mockMvc.perform(post("/api/schedule/tasks/{taskId}/unlock", taskId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"只解除本批次锁","scope":"LOT"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lotLocked").value(false))
                .andExpect(jsonPath("$.orderLocked").value(true))
                .andExpect(jsonPath("$.locked").value(true));
        assertThat(lotVersion(lotId, orderOperationId)).isEqualTo(lotVersionBefore + 2);
        assertThat(effectiveLocked(otherLotId, orderOperationId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT locked FROM lot_operation WHERE lot_id = ? AND order_operation_id = ?
                """, Integer.class, otherLotId, orderOperationId)).isZero();

        mockMvc.perform(post("/api/schedule/tasks/{taskId}/unlock", taskId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"解除订单工序锁","scope":"ORDER"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lotLocked").value(false))
                .andExpect(jsonPath("$.orderLocked").value(false))
                .andExpect(jsonPath("$.locked").value(false));
        assertThat(orderVersion(orderOperationId)).isEqualTo(orderVersionBefore + 2);
        assertThat(effectiveLocked(otherLotId, orderOperationId)).isZero();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'SCHEDULE_TASK_UNLOCKED' AND entity_id = ?
                """, Integer.class, Long.toString(taskId))).isEqualTo(2);
    }

    @Test
    void downtimeAtLockedStartReturnsExplicitFrozenConflict() throws Exception {
        JsonNode first = preview(null);
        long firstRunId = first.path("run").path("id").asLong();
        JsonNode task = findFirstSchedulableFirstOperation(first);
        assertThat(task).isNotNull();
        long taskId = task.path("id").asLong();

        mockMvc.perform(post("/api/schedule/tasks/{taskId}/lock", taskId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"冻结后制造资源冲突","scope":"LOT"}
                                """))
                .andExpect(status().isOk());

        jdbcTemplate.update("""
                INSERT INTO equipment_downtime
                    (equipment_code, start_at, end_at, reason, kind)
                VALUES (?, ?, DATE_ADD(?, INTERVAL 4 HOUR), 'integration frozen conflict', 'failure')
                """, task.path("equipmentCode").asText(), task.path("startAt").asText().replace('T', ' '),
                task.path("startAt").asText().replace('T', ' '));

        mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"EQUIPMENT_FAILURE","note":"must not move frozen task","parentRunId":%d}
                                """.formatted(firstRunId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FROZEN_PLAN_CONFLICT"));
    }

    @Test
    void lineAndSelfScopesFailClosedBeforeLockWrites() throws Exception {
        JsonNode first = preview(null);
        JsonNode task = findFirstSchedulableFirstOperation(first);
        assertThat(task).isNotNull();
        long taskId = task.path("id").asLong();
        long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);

        jdbcTemplate.update("UPDATE app_user SET data_scope = 'LINE' WHERE id = ?", userId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", userId);
        UserDetails lineUser = reloadPlanner();

        mockMvc.perform(get("/api/schedule/tasks/{taskId}/lock-state", taskId)
                        .with(user(lineUser)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));

        jdbcTemplate.update("UPDATE app_user SET data_scope = 'SELF' WHERE id = ?", userId);
        UserDetails selfUser = reloadPlanner();
        mockMvc.perform(post("/api/schedule/tasks/{taskId}/lock", taskId)
                        .with(user(selfUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"SELF without order owner must not lock","scope":"LOT"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
    }

    private JsonNode preview(Long parentRunId) throws Exception {
        String body = parentRunId == null
                ? "{\"triggerType\":\"MANUAL\",\"note\":\"lock integration\"}"
                : "{\"triggerType\":\"MANUAL\",\"note\":\"frozen parent\",\"parentRunId\":"
                        + parentRunId + "}";
        MvcResult result = mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private UserDetails reloadPlanner() {
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername("planner");
    }

    private int lotVersion(long lotId, long orderOperationId) {
        return jdbcTemplate.queryForObject("""
                SELECT version FROM lot_operation
                WHERE lot_id = ? AND order_operation_id = ?
                """, Integer.class, lotId, orderOperationId);
    }

    private int orderVersion(long orderOperationId) {
        return jdbcTemplate.queryForObject(
                "SELECT version FROM order_operation WHERE id = ?",
                Integer.class, orderOperationId);
    }

    private int effectiveLocked(long lotId, long orderOperationId) {
        return jdbcTemplate.queryForObject("""
                SELECT (lo.locked = 1 OR oo.locked = 1)
                FROM lot_operation lo
                JOIN order_operation oo ON oo.id = lo.order_operation_id
                WHERE lo.lot_id = ? AND lo.order_operation_id = ?
                """, Integer.class, lotId, orderOperationId);
    }

    private long insertOtherLot(long orderId, int qty) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO production_lot (order_id, lot_no, qty, status)
                    VALUES (?, 'TEST-LOCK-OTHER', ?, 'PENDING')
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, orderId);
            statement.setInt(2, Math.max(1, qty));
            return statement;
        }, keys);
        return keys.getKey().longValue();
    }

    private static JsonNode findFirstSchedulableFirstOperation(JsonNode detail) {
        for (JsonNode task : detail.path("tasks")) {
            if (task.path("opIndex").asInt() == 0
                    && !task.path("unassigned").asBoolean()
                    && !task.path("startAt").isMissingNode()
                    && !task.path("startAt").isNull()
                    && !task.path("equipmentCode").isNull()
                    && !task.path("personCode").isNull()) {
                return task;
            }
        }
        return null;
    }

    private static JsonNode findTask(JsonNode detail, long orderId, long lotId,
                                     int opIndex, int splitNo) {
        for (JsonNode task : detail.path("tasks")) {
            if (task.path("orderId").asLong() == orderId
                    && task.path("lotId").asLong() == lotId
                    && task.path("opIndex").asInt() == opIndex
                    && task.path("splitNo").asInt() == splitNo) {
                return task;
            }
        }
        return null;
    }
}
