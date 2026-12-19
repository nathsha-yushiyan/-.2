package com.machining.aps.schedule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static com.machining.aps.support.TestRequests.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ScheduleFlowIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SqlSessionTemplate sqlSessionTemplate;

    @Test
    void previewsPersistsTaskSnapshotsPublishesAndCompares() throws Exception {
        MvcResult previewResult = mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"MANUAL","note":"integration test"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.run.status").value("DRAFT"))
                .andExpect(jsonPath("$.run.metrics.total").isNumber())
                .andExpect(jsonPath("$.validation.errorCount").value(0))
                .andExpect(jsonPath("$.validation.issues").isArray())
                .andExpect(jsonPath("$.tasks[0].orderOperationId").isNumber())
                .andReturn();

        JsonNode preview = body(previewResult);
        long firstRunId = preview.path("run").path("id").asLong();
        int totalTasks = preview.path("run").path("metrics").path("totalTasks").asInt();
        assertThat(firstRunId).isPositive();
        assertThat(totalTasks).isPositive();
        assertThat(preview.path("tasks")).hasSize(totalTasks);
        for (JsonNode task : preview.path("tasks")) {
            assertThat(task.path("orderOperationId").asLong()).isPositive();
            assertThat(task.has("opIndex")).isTrue();
        }

        mockMvc.perform(get("/api/schedule/runs/{id}", firstRunId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.id").value(firstRunId))
                .andExpect(jsonPath("$.orders[0].orderId").isNumber());

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", firstRunId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.run.publishedAt").isNotEmpty());

        mockMvc.perform(get("/api/schedule/current"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.id").value(firstRunId));

        mockMvc.perform(post("/api/schedule/runs/{id}/baseline", firstRunId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.baseline").value(true));

        MvcResult secondResult = mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"ORDER_CHANGE","note":"second preview"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.run.parentRunId").value(firstRunId))
                .andExpect(jsonPath("$.comparison").exists())
                .andReturn();
        long secondRunId = body(secondResult).path("run").path("id").asLong();

        mockMvc.perform(get("/api/schedule/compare")
                        .param("baseRunId", Long.toString(firstRunId))
                        .param("currentRunId", Long.toString(secondRunId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").isNumber())
                .andExpect(jsonPath("$.machineChanges").isNumber())
                .andExpect(jsonPath("$.impacts").isArray());

        mockMvc.perform(get("/api/schedule/runs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(secondRunId))
                .andExpect(jsonPath("$[1].id").value(firstRunId));

        // Once the second run is current but the first remains baseline, the
        // implicit parent must still be the explicit baseline.
        mockMvc.perform(post("/api/schedule/runs/{id}/publish", secondRunId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("PUBLISHED"));

        mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"MANUAL","note":"default baseline priority"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.run.parentRunId").value(firstRunId));

        // An explicit parent wins over both baseline and current published run.
        mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"triggerType":"MANUAL","note":"explicit parent","parentRunId":%d}
                                """.formatted(secondRunId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.run.parentRunId").value(secondRunId))
                .andExpect(jsonPath("$.comparison").exists());
    }

    @Test
    void refusesToPublishVersionWithStoredHardConflicts() throws Exception {
        long runId = createPreview("invalid validation test");
        overwriteValidation(runId,
                "{\"errorCount\":2,\"warningCount\":0,\"taskCount\":1,"
                        + "\"assignedCount\":1,\"issues\":[]}");

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", runId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SCHEDULE_CONFLICTS"));
    }

    @Test
    void requiresExplicitAcknowledgementBeforePublishingUnassignedTasks() throws Exception {
        long runId = createPreview("unassigned confirmation test");
        overwriteValidation(runId, unassignedReport());

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", runId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("UNASSIGNED_ACK_REQUIRED"));
    }

    @Test
    void allowsPublishingUnassignedTasksAfterExplicitAcknowledgement() throws Exception {
        long runId = createPreview("unassigned acknowledged test");
        overwriteValidation(runId, unassignedReport());

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"acknowledgeUnassigned":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("PUBLISHED"));

        String auditJson = jdbcTemplate.queryForObject("""
                SELECT detail_json FROM audit_log
                WHERE action = 'SCHEDULE_PUBLISHED' AND entity_id = ?
                ORDER BY id DESC LIMIT 1
                """, String.class, Long.toString(runId));
        JsonNode audit = objectMapper.readTree(auditJson);
        assertThat(audit.path("acknowledgeUnassigned").asBoolean()).isTrue();
        assertThat(audit.path("unassignedCount").asInt()).isEqualTo(1);
    }

    @Test
    void refusesToPublishLegacyRunWithoutValidationSnapshot() throws Exception {
        long runId = createPreview("legacy validation test");
        jdbcTemplate.update("UPDATE schedule_run SET validation_json = NULL WHERE id = ?", runId);
        sqlSessionTemplate.clearCache();

        mockMvc.perform(post("/api/schedule/runs/{id}/publish", runId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VALIDATION_MISSING"));
    }

    private long createPreview(String note) throws Exception {
        MvcResult previewResult = mockMvc.perform(post("/api/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                java.util.Map.of("triggerType", "MANUAL", "note", note))))
                .andExpect(status().isCreated())
                .andReturn();
        return body(previewResult).path("run").path("id").asLong();
    }

    private void overwriteValidation(long runId, String validationJson) {
        jdbcTemplate.update("UPDATE schedule_run SET validation_json = ? WHERE id = ?",
                validationJson, runId);
        sqlSessionTemplate.clearCache();
    }

    private static String unassignedReport() {
        return """
                {"errorCount":0,"warningCount":1,"taskCount":1,"assignedCount":0,
                 "issues":[{"severity":"WARNING","category":"工序","code":"UNASSIGNED",
                 "orderId":1,"orderKey":"DEMO-001","opIndex":0,"resourceCode":null,
                 "startAt":null,"endAt":null,"message":"未排出测试工序"}]}
                """;
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }
}
