package com.machining.aps.quality;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderService;
import com.machining.aps.report.ReportDtos.SubmitRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.machining.aps.support.TestRequests.post;
import static com.machining.aps.support.TestRequests.put;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #60/#94：首件与 IQC 的 SLA 预警，以及首件 SLA 超时阻断批产的可配置开关（默认只预警）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "admin", userDetailsServiceBeanName = "appUserDetailsService")
class InspectionSlaIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private OrderService orderService;
    @Autowired
    @Qualifier("appUserDetailsService")
    private UserDetailsService userDetailsService;

    @Test
    void pendingFirstArticleAndIqcRaiseSlaWarningsAndSettingsControlThem() throws Exception {
        DetailView order = createOrder(3);
        long operationId = firstOperation(order.id());
        long lotId = firstLot(order.id());

        long overdueFirstArticle = createInspection(Map.of(
                "orderId", order.id(),
                "lotId", lotId,
                "orderOperationId", operationId,
                "inspectionType", "FIRST_ARTICLE",
                "result", "PENDING"));
        backdate(overdueFirstArticle, 90);

        long recentFirstArticle = createInspection(Map.of(
                "orderId", order.id(),
                "lotId", lotId,
                "orderOperationId", operationId,
                "inspectionType", "FIRST_ARTICLE",
                "result", "PENDING"));

        long overdueIqc = createInspection(Map.of(
                "orderId", order.id(),
                "inspectionType", "IQC",
                "result", "PENDING"));
        backdate(overdueIqc, 500);

        mockMvc.perform(get("/api/alerts").param("category", "quality").param("limit", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.alertKey == 'INSP_SLA:" + overdueFirstArticle
                        + "')].severity").value(org.hamcrest.Matchers.hasItem("WARNING")))
                .andExpect(jsonPath("$.items[?(@.alertKey == 'INSP_SLA:" + overdueFirstArticle
                        + "')].type").value(org.hamcrest.Matchers.hasItem("FIRST_ARTICLE_SLA_OVERDUE")))
                .andExpect(jsonPath("$.items[?(@.alertKey == 'INSP_SLA:" + overdueIqc
                        + "')].type").value(org.hamcrest.Matchers.hasItem("IQC_SLA_OVERDUE")))
                .andExpect(jsonPath("$.items[?(@.alertKey == 'INSP_SLA:" + recentFirstArticle
                        + "')]").isEmpty());

        updateSetting("quality.first_article_sla_minutes", "120");
        mockMvc.perform(get("/api/alerts").param("category", "quality").param("limit", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.alertKey == 'INSP_SLA:" + overdueFirstArticle
                        + "')]").isEmpty())
                .andExpect(jsonPath("$.items[?(@.alertKey == 'INSP_SLA:" + overdueIqc
                        + "')]").isNotEmpty());

        updateSetting("quality.iqc_sla_minutes", "0");
        mockMvc.perform(get("/api/alerts").param("category", "quality").param("limit", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.alertKey == 'INSP_SLA:" + overdueIqc
                        + "')]").isEmpty());
    }

    @Test
    void lateFirstArticlePassWarnsByDefaultButBlockingSettingForcesReInspection() throws Exception {
        // 默认（quality.first_article_sla_block=false）：超时 PASS 的首件只产生管理影响，
        // 批产不被阻断；开启阻断后，同一晚到 PASS 立即失效，必须有 SLA 内的 PASS 才放行。
        DetailView lateOrder = createOrder(3);
        long lateOperation = firstOperation(lateOrder.id());
        long lateLot = firstLot(lateOrder.id());
        requireFirstArticle(lateOperation);

        long latePass = createInspection(Map.of(
                "orderId", lateOrder.id(),
                "lotId", lateLot,
                "orderOperationId", lateOperation,
                "inspectionType", "FIRST_ARTICLE",
                "result", "PASS"));
        backdate(latePass, 90);

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(report(lateOperation, lateLot, 1))))
                .andExpect(status().isCreated());

        updateSetting("quality.first_article_sla_block", "true");
        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(report(lateOperation, lateLot, 1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FIRST_ARTICLE_SLA_OVERDUE"));

        // 重新首件并在 SLA 内判定 PASS（created_at 与 inspected_at 均为当前时间）后放行。
        long freshPass = createInspection(Map.of(
                "orderId", lateOrder.id(),
                "lotId", lateLot,
                "orderOperationId", lateOperation,
                "inspectionType", "FIRST_ARTICLE",
                "result", "PASS"));
        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(report(lateOperation, lateLot, 1))))
                .andExpect(status().isCreated());

        // 开关关闭后，晚到 PASS 重新可用。
        updateSetting("quality.first_article_sla_block", "false");
        DetailView onlyLateOrder = createOrder(2);
        long onlyLateOperation = firstOperation(onlyLateOrder.id());
        long onlyLateLot = firstLot(onlyLateOrder.id());
        requireFirstArticle(onlyLateOperation);
        long onlyLatePass = createInspection(Map.of(
                "orderId", onlyLateOrder.id(),
                "lotId", onlyLateLot,
                "orderOperationId", onlyLateOperation,
                "inspectionType", "FIRST_ARTICLE",
                "result", "PASS"));
        backdate(onlyLatePass, 90);
        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(report(onlyLateOperation, onlyLateLot, 1))))
                .andExpect(status().isCreated());
    }

    private DetailView createOrder(int qty) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        var admin = userDetailsService.loadUserByUsername("admin");
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        admin, null, admin.getAuthorities()));
        try {
            return orderService.create(new CreateRequest("IT-SLA-" + suffix,
                    "IT-SLA-PROD-" + suffix, "虚拟 SLA 产品", qty,
                    LocalDateTime.of(2026, 12, 20, 18, 0), null,
                    "small", "housing", true, true));
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    private long firstOperation(long orderId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM order_operation WHERE order_id = ? AND seq_no = 1",
                Long.class, orderId);
    }

    private long firstLot(long orderId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM production_lot WHERE order_id = ? AND lot_no = 'L01'",
                Long.class, orderId);
    }

    private void requireFirstArticle(long operationId) {
        jdbcTemplate.update(
                "UPDATE order_operation SET first_article_required = 1 WHERE id = ?", operationId);
    }

    private long createInspection(Map<String, Object> overrides) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(overrides);
        String response = mockMvc.perform(post("/api/quality/inspections")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(body)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    private void backdate(long inspectionId, long minutesAgo) {
        jdbcTemplate.update(
                "UPDATE inspection_record SET created_at = ? WHERE id = ?",
                LocalDateTime.now().minusMinutes(minutesAgo), inspectionId);
    }

    private void updateSetting(String key, String value) throws Exception {
        mockMvc.perform(put("/api/settings")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(key, value))))
                .andExpect(status().isOk());
    }

    private static SubmitRequest report(long operationId, long lotId, int goodQty) {
        return new SubmitRequest(operationId, goodQty, 0, null,
                "M03", "P01", UUID.randomUUID().toString(), lotId,
                null, null, null);
    }
}
