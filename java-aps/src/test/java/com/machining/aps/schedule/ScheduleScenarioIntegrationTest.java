package com.machining.aps.schedule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.machining.aps.support.TestRequests.post;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@org.springframework.security.test.context.support.WithUserDetails(
        value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ScheduleScenarioIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void simulatesExplicitChangesWithoutWritingBusinessDataOrCreatingRun() throws Exception {
        JsonNode options = scenarioOptions();
        JsonNode order = firstOrderWithOperation(options);
        JsonNode operation = order.path("operations").get(0);
        long orderId = order.path("id").asLong();
        long operationId = operation.path("id").asLong();
        int oldUrgentLevel = order.path("urgentLevel").asInt();
        int newUrgentLevel = oldUrgentLevel == 10 ? 9 : 10;
        double oldSetup = operation.path("setupMinutes").asDouble();
        double oldUnit = operation.path("unitMinutes").asDouble();
        LocalDateTime newDueAt = LocalDateTime.parse(order.path("dueAt").asText()).plusDays(2);
        LocalDateTime now = LocalDateTime.parse(options.path("now").asText());
        String equipmentCode = options.path("equipment").get(0).path("code").asText();
        String personCode = options.path("people").get(0).path("code").asText();

        jdbcTemplate.update("UPDATE sales_order SET shipping_buffer_minutes = 30 WHERE id = ?", orderId);
        String dueBefore = dueText(orderId);
        Integer urgentBefore = jdbcTemplate.queryForObject(
                "SELECT urgent_level FROM sales_order WHERE id = ?", Integer.class, orderId);
        Double setupBefore = jdbcTemplate.queryForObject(
                "SELECT setup_minutes FROM order_operation WHERE id = ?", Double.class, operationId);
        Double unitBefore = jdbcTemplate.queryForObject(
                "SELECT unit_minutes FROM order_operation WHERE id = ?", Double.class, operationId);
        int runsBefore = runCount();
        int tasksBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_task", Integer.class);

        List<Map<String, Object>> changes = new ArrayList<>();
        changes.add(change("DUE_DATE", "orderId", orderId, "dueAt", newDueAt));
        changes.add(change("URGENT", "orderId", orderId, "urgentLevel", newUrgentLevel));
        changes.add(worktimeChange(orderId, operationId, oldSetup + 5, oldUnit + 1));
        Map<String, Object> overtime = change("EQUIPMENT_OVERTIME",
                "resourceCode", equipmentCode,
                "startAt", now.plusDays(2),
                "endAt", now.plusDays(2).plusHours(4));
        changes.add(overtime);
        changes.add(change("EQUIPMENT_DOWN",
                "resourceCode", equipmentCode,
                "startAt", now.plusDays(4),
                "endAt", now.plusDays(4).plusHours(2)));
        changes.add(change("PERSON_LEAVE",
                "resourceCode", personCode,
                "startAt", now.plusDays(4).plusHours(2),
                "endAt", now.plusDays(4).plusHours(4)));
        changes.add(change("PERSON_OVERTIME",
                "resourceCode", personCode,
                "startAt", now.plusDays(2),
                "endAt", now.plusDays(2).plusHours(4)));

        mockMvc.perform(post("/api/schedule/scenario")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("changes", changes))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.persisted").value(false))
                .andExpect(jsonPath("$.appliedChanges.length()").value(7))
                .andExpect(jsonPath("$.before.totalTasks").isNumber())
                .andExpect(jsonPath("$.after.totalTasks").isNumber())
                .andExpect(jsonPath("$.comparison.changed").isNumber())
                .andExpect(jsonPath("$.comparison.startChanges").isNumber())
                .andExpect(jsonPath("$.comparison.machineChanges").isNumber())
                .andExpect(jsonPath("$.comparison.personChanges").isNumber())
                .andExpect(jsonPath("$.comparison.impacts").isArray())
                .andExpect(jsonPath("$.lateOrders").isArray())
                .andExpect(jsonPath("$.warnings").isArray())
                .andExpect(jsonPath("$.appliedChanges[0].description")
                        .value(org.hamcrest.Matchers.containsString("30 分钟")));

        assertThat(dueText(orderId)).isEqualTo(dueBefore);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT urgent_level FROM sales_order WHERE id = ?", Integer.class, orderId))
                .isEqualTo(urgentBefore);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT setup_minutes FROM order_operation WHERE id = ?", Double.class, operationId))
                .isEqualTo(setupBefore);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT unit_minutes FROM order_operation WHERE id = ?", Double.class, operationId))
                .isEqualTo(unitBefore);
        assertThat(runCount()).isEqualTo(runsBefore);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_task", Integer.class)).isEqualTo(tasksBefore);
    }

    @Test
    void rejectsOperationFromAnotherOrderBeforeScheduling() throws Exception {
        JsonNode options = scenarioOptions();
        List<JsonNode> orders = new ArrayList<>();
        options.path("orders").forEach(node -> {
            if (!node.path("operations").isEmpty()) {
                orders.add(node);
            }
        });
        assertThat(orders.size()).isGreaterThanOrEqualTo(2);
        long firstOperationId = orders.get(0).path("operations").get(0).path("id").asLong();
        long secondOrderId = orders.get(1).path("id").asLong();

        Map<String, Object> change = worktimeChange(
                secondOrderId, firstOperationId, 25.0, 5.0);
        mockMvc.perform(post("/api/schedule/scenario")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                Map.of("changes", List.of(change)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void rejectsUnchangedDueDate() throws Exception {
        JsonNode options = scenarioOptions();
        JsonNode order = firstOrderWithOperation(options);
        Map<String, Object> change = change("DUE_DATE",
                "orderId", order.path("id").asLong(),
                "dueAt", LocalDateTime.parse(order.path("dueAt").asText()));

        mockMvc.perform(post("/api/schedule/scenario")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                Map.of("changes", List.of(change)))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SCENARIO_NO_CHANGE"));
    }

    @Test
    void rejectsResourceWindowWithNonPositiveDuration() throws Exception {
        JsonNode options = scenarioOptions();
        String equipmentCode = options.path("equipment").get(0).path("code").asText();
        LocalDateTime start = LocalDateTime.parse(options.path("now").asText()).plusDays(1);
        Map<String, Object> change = change("EQUIPMENT_DOWN",
                "resourceCode", equipmentCode,
                "startAt", start,
                "endAt", start);

        mockMvc.perform(post("/api/schedule/scenario")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                Map.of("changes", List.of(change)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    private JsonNode scenarioOptions() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/schedule/scenario/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.now").isString())
                .andExpect(jsonPath("$.orders").isArray())
                .andExpect(jsonPath("$.equipment").isArray())
                .andExpect(jsonPath("$.people").isArray())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private JsonNode firstOrderWithOperation(JsonNode options) {
        for (JsonNode order : options.path("orders")) {
            if (!order.path("operations").isEmpty()) {
                assertThat(order.path("dueAt").isTextual()).isTrue();
                return order;
            }
        }
        throw new AssertionError("No schedulable order operation in scenario options");
    }

    private Map<String, Object> change(String type, Object... keyValues) {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("Change fields must be key/value pairs");
        }
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("type", type);
        for (int i = 0; i < keyValues.length; i += 2) {
            change.put((String) keyValues[i], keyValues[i + 1]);
        }
        return change;
    }

    private Map<String, Object> worktimeChange(long orderId, long operationId,
                                               double setup, double unit) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("type", "WORKTIME");
        change.put("orderId", orderId);
        change.put("orderOperationId", operationId);
        change.put("setupMinutes", setup);
        change.put("unitMinutes", unit);
        return change;
    }

    private String dueText(long orderId) {
        return jdbcTemplate.queryForObject("""
                SELECT DATE_FORMAT(due_at, '%Y-%m-%dT%H:%i:%s')
                FROM sales_order WHERE id = ?
                """, String.class, orderId);
    }

    private int runCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM schedule_run", Integer.class);
    }
}
