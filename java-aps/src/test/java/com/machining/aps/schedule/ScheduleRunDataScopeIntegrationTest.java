package com.machining.aps.schedule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.machining.aps.auth.AppUserDetailsService;
import com.machining.aps.schedule.ScheduleDtos.OrderOutcomeView;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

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
class ScheduleRunDataScopeIntegrationTest {
    private static final String LINE = "flex";
    private static final String OTHER_LINE = "long";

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
    void lineAndSelfViewsFilterDetailsMetricsAndComparisonsWithoutOpeningGlobalWrites() throws Exception {
        JsonNode first = preview();
        long firstRunId = first.path("run").path("id").asLong();
        Map<Long, String> orderLines = orderLines();
        long lineOrderId = first.path("tasks").findValues("orderId").stream()
                .map(JsonNode::asLong)
                .filter(id -> LINE.equals(orderLines.get(id)))
                .findFirst().orElseThrow();
        long otherOrderId = first.path("tasks").findValues("orderId").stream()
                .map(JsonNode::asLong)
                .filter(id -> OTHER_LINE.equals(orderLines.get(id)))
                .findFirst().orElseThrow();
        assertThat(lineOrderId).isNotEqualTo(otherOrderId);

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", firstRunId))
                .andExpect(status().isOk());

        JsonNode second = preview();
        long secondRunId = second.path("run").path("id").asLong();
        changeOtherLinesTaskAndOutcome(secondRunId, otherOrderId);

        long userId = userId();
        UserDetails lineUser = reloadUserWithScope(userId, "LINE", null, LINE);

        JsonNode detail = getBody(get("/api/schedule/runs/{id}", firstRunId).with(user(lineUser)));
        assertScopedDetail(detail, orderLines, LINE, null);
        assertThat(detail.path("run").path("scopeFiltered").asBoolean()).isTrue();

        JsonNode latest = getBody(get("/api/schedule/runs/latest").with(user(lineUser)));
        assertThat(latest.path("run").path("id").asLong()).isEqualTo(secondRunId);
        assertScopedDetail(latest, orderLines, LINE, null);

        JsonNode current = getBody(get("/api/schedule/current").with(user(lineUser)));
        assertThat(current.path("run").path("id").asLong()).isEqualTo(firstRunId);
        assertScopedDetail(current, orderLines, LINE, null);

        JsonNode runs = getBody(get("/api/schedule/runs").with(user(lineUser)));
        JsonNode runListItem = null;
        for (JsonNode run : runs) {
            if (run.path("id").asLong() == firstRunId) {
                runListItem = run;
            }
        }
        assertThat(runListItem).isNotNull();
        assertThat(runListItem.path("scopeFiltered").asBoolean()).isTrue();
        assertThat(runListItem.path("metrics").isNull()).isTrue();

        sqlSessionTemplate.clearCache();
        JsonNode comparison = getBody(get("/api/schedule/compare")
                .param("baseRunId", Long.toString(firstRunId))
                .param("currentRunId", Long.toString(secondRunId))
                .with(user(lineUser)));
        assertThat(comparison.path("changed").asInt()).isZero();
        assertThat(comparison.path("machineChanges").asInt()).isZero();
        assertThat(comparison.path("startChanges").asInt()).isZero();
        assertThat(comparison.path("personChanges").asInt()).isZero();
        assertThat(comparison.path("impacts")).isEmpty();

        String personCode = jdbcTemplate.queryForObject("""
                SELECT person_code FROM schedule_task
                WHERE run_id = ? AND person_code IS NOT NULL
                GROUP BY person_code ORDER BY COUNT(*) DESC LIMIT 1
                """, String.class, firstRunId);
        UserDetails selfUser = reloadUserWithScope(userId, "SELF", personCode, null);
        JsonNode selfDetail = getBody(get("/api/schedule/runs/{id}", firstRunId).with(user(selfUser)));
        assertScopedDetail(selfDetail, orderLines, null, personCode);
        assertThat(selfDetail.path("tasks")).isNotEmpty();

        UserDetails lineSelfUser = reloadUserWithScope(userId, "LINE_SELF", personCode, LINE);
        JsonNode lineSelfDetail = getBody(get("/api/schedule/runs/{id}", firstRunId)
                .with(user(lineSelfUser)));
        assertScopedDetail(lineSelfDetail, orderLines, LINE, personCode);

        mockMvc.perform(post("/api/schedule/preview")
                        .with(user(lineSelfUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"MANUAL","note":"scoped global preview must fail"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHEDULE_GLOBAL_SCOPE_REQUIRED"));
        mockMvc.perform(post("/api/schedule/runs/{id}/publish", secondRunId).with(user(lineSelfUser)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHEDULE_GLOBAL_SCOPE_REQUIRED"));
        mockMvc.perform(post("/api/schedule/runs/{id}/baseline", firstRunId).with(user(lineSelfUser)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHEDULE_GLOBAL_SCOPE_REQUIRED"));
        mockMvc.perform(get("/api/schedule/scenario/options").with(user(lineSelfUser)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHEDULE_GLOBAL_SCOPE_REQUIRED"));
        mockMvc.perform(post("/api/schedule/scenario")
                        .with(user(lineSelfUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"changes":[{"type":"URGENT","orderId":1,"urgentLevel":10}]}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHEDULE_GLOBAL_SCOPE_REQUIRED"));
    }

    @Test
    void preservesPlanLineSnapshotAndMarksLegacyCurrentOrderBackfill() throws Exception {
        JsonNode preview = preview();
        long runId = preview.path("run").path("id").asLong();
        Map<Long, String> orderLines = orderLines();
        assertThat(preview.path("orders")).isNotEmpty();
        for (JsonNode order : preview.path("orders")) {
            long orderId = order.path("orderId").asLong();
            assertThat(order.path("lineCode").asText()).isEqualTo(orderLines.get(orderId));
            assertThat(order.path("lineSource").asText()).isEqualTo("PLAN_SNAPSHOT");
        }

        String json = jdbcTemplate.queryForObject(
                "SELECT order_results_json FROM schedule_run WHERE id = ?", String.class, runId);
        ArrayNode outcomes = (ArrayNode) objectMapper.readTree(json);
        ObjectNode legacy = (ObjectNode) outcomes.get(0);
        long legacyOrderId = legacy.path("orderId").asLong();
        legacy.remove("lineCode");
        legacy.remove("lineSource");
        jdbcTemplate.update("UPDATE schedule_run SET order_results_json = ? WHERE id = ?",
                objectMapper.writeValueAsString(outcomes), runId);
        sqlSessionTemplate.clearCache();

        JsonNode detail = getBody(get("/api/schedule/runs/{id}", runId));
        JsonNode legacyDetail = null;
        for (JsonNode order : detail.path("orders")) {
            if (order.path("orderId").asLong() == legacyOrderId) {
                legacyDetail = order;
            } else {
                assertThat(order.path("lineSource").asText()).isEqualTo("PLAN_SNAPSHOT");
            }
        }
        assertThat(legacyDetail).isNotNull();
        assertThat(legacyDetail.path("lineCode").asText()).isEqualTo(orderLines.get(legacyOrderId));
        assertThat(legacyDetail.path("lineSource").asText()).isEqualTo("CURRENT_ORDER");

        OrderOutcomeView unmatched = objectMapper.treeToValue(legacy, OrderOutcomeView.class)
                .withCurrentOrderLine(null);
        assertThat(unmatched.lineCode()).isNull();
        assertThat(unmatched.lineSource()).isEqualTo("UNRECORDED");

        UserDetails lineUser = reloadUserWithScope(userId(), "LINE", null, LINE);
        JsonNode lineDetail = getBody(get("/api/schedule/runs/{id}", runId).with(user(lineUser)));
        assertScopedDetail(lineDetail, orderLines, LINE, null);
        for (JsonNode order : lineDetail.path("orders")) {
            assertThat(order.path("lineCode").asText()).isEqualTo(LINE);
        }
    }

    private JsonNode preview() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"MANUAL","note":"scope integration test"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        return body(result);
    }

    private void assertScopedDetail(JsonNode detail, Map<Long, String> orderLines,
                                    String line, String personCode) {
        Set<Long> taskOrderIds = new HashSet<>();
        int scheduledMinutes = 0;
        int altTasks = 0;
        Set<String> machineCodes = new HashSet<>();
        Set<String> peopleCodes = new HashSet<>();
        for (JsonNode task : detail.path("tasks")) {
            long orderId = task.path("orderId").asLong();
            taskOrderIds.add(orderId);
            if (line != null) {
                assertThat(orderLines.get(orderId)).isEqualTo(line);
            }
            if (personCode != null) {
                assertThat(task.path("personCode").asText()).isEqualTo(personCode);
            }
            scheduledMinutes += task.path("scheduledMinutes").asInt();
            if (task.path("alternative").asBoolean()) {
                altTasks++;
            }
            if (!task.path("equipmentCode").isNull()) {
                machineCodes.add(task.path("equipmentCode").asText());
            }
            if (!task.path("personCode").isNull()) {
                peopleCodes.add(task.path("personCode").asText());
            }
        }
        for (JsonNode order : detail.path("orders")) {
            long orderId = order.path("orderId").asLong();
            if (line != null) {
                assertThat(orderLines.get(orderId)).isEqualTo(line);
            }
            if (personCode != null) {
                assertThat(taskOrderIds).contains(orderId);
            }
        }
        JsonNode metrics = detail.path("run").path("metrics");
        assertThat(metrics.path("totalTasks").asInt()).isEqualTo(detail.path("tasks").size());
        assertThat(metrics.path("total").asInt()).isEqualTo(detail.path("orders").size());
        assertThat(metrics.path("altTasks").asInt()).isEqualTo(altTasks);
        assertThat(metrics.path("totalScheduledMinutes").asLong()).isEqualTo(scheduledMinutes);
        for (JsonNode load : metrics.path("machineLoads")) {
            assertThat(machineCodes).contains(load.path("code").asText());
        }
        for (JsonNode load : metrics.path("peopleLoads")) {
            assertThat(peopleCodes).contains(load.path("code").asText());
        }
    }

    private void changeOtherLinesTaskAndOutcome(long runId, long orderId) throws Exception {
        Map<String, Object> task = jdbcTemplate.queryForMap("""
                SELECT id, start_at FROM schedule_task
                WHERE run_id = ? AND order_id = ? AND start_at IS NOT NULL
                LIMIT 1
                """, runId, orderId);
        LocalDateTime start = task.get("start_at") instanceof LocalDateTime time
                ? time : ((Timestamp) task.get("start_at")).toLocalDateTime();
        jdbcTemplate.update("UPDATE schedule_task SET start_at = ? WHERE id = ?",
                Timestamp.valueOf(start.plusMinutes(60)), ((Number) task.get("id")).longValue());

        String json = jdbcTemplate.queryForObject(
                "SELECT order_results_json FROM schedule_run WHERE id = ?", String.class, runId);
        ArrayNode outcomes = (ArrayNode) objectMapper.readTree(json);
        boolean changed = false;
        for (JsonNode outcome : outcomes) {
            if (outcome.path("orderId").asLong() == orderId) {
                ((ObjectNode) outcome).put("completionAt", "2027-01-15T08:00:00");
                changed = true;
            }
        }
        assertThat(changed).isTrue();
        jdbcTemplate.update("UPDATE schedule_run SET order_results_json = ? WHERE id = ?",
                objectMapper.writeValueAsString(outcomes), runId);
        sqlSessionTemplate.clearCache();
    }

    private Map<Long, String> orderLines() {
        Map<Long, String> result = new HashMap<>();
        jdbcTemplate.query("SELECT id, line_code FROM sales_order", row -> {
            result.put(row.getLong("id"), row.getString("line_code"));
        });
        return result;
    }

    private long userId() {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
    }

    private UserDetails reloadUserWithScope(long userId, String scope, String personCode, String line) {
        jdbcTemplate.update("UPDATE app_user SET data_scope = ?, person_code = ? WHERE id = ?",
                scope, personCode, userId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", userId);
        if (line != null) {
            jdbcTemplate.update("INSERT INTO user_line_scope(user_id, line_code) VALUES (?, ?)",
                    userId, line);
        }
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername("planner");
    }

    private JsonNode getBody(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder)
            throws Exception {
        return body(mockMvc.perform(builder).andExpect(status().isOk()).andReturn());
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }
}
