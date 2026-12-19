package com.machining.aps.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.auth.AppUser;
import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.AppUserDetailsService;
import com.machining.aps.order.OrderService;
import com.machining.aps.report.ReportDtos.SubmitRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static com.machining.aps.support.TestRequests.post;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ReportApiIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SqlSessionTemplate sqlSessionTemplate;

    @Autowired
    private OrderService orderService;

    @Autowired
    private AppUserDetailsService userDetailsService;

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorPersonIsForcedAndDuplicateIdempotencyKeyDoesNotIncreaseProgress() throws Exception {
        DetailView order = createOrder(5);
        long operationId = operationId(order.id(), 1);
        String key = UUID.randomUUID().toString();
        SubmitRequest request = request(operationId, 2, 1, "M03", "P02", key);

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.report.personCode").value("P01"))
                .andExpect(jsonPath("$.report.reporterName").value("操作员 A"));

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(true))
                .andExpect(jsonPath("$.report.personCode").value("P01"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?", Integer.class, operationId))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT scrap_qty FROM order_operation WHERE id = ?", Integer.class, operationId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?", Integer.class, operationId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'WORK_REPORTED' AND entity_id = (
                    SELECT CAST(id AS CHAR) FROM work_report WHERE order_operation_id = ?
                ) COLLATE utf8mb4_unicode_ci AND actor_user_id IS NOT NULL
                """, Integer.class, operationId)).isEqualTo(1);

        mockMvc.perform(get("/api/reports").param("orderId", String.valueOf(order.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].orderId").value(order.id()))
                .andExpect(jsonPath("$[0].operationId").value(operationId))
                .andExpect(jsonPath("$[0].goodQty").value(2))
                .andExpect(jsonPath("$[0].scrapQty").value(1))
                .andExpect(jsonPath("$[0].personCode").value("P01"))
                .andExpect(jsonPath("$[0].reporterName").value("操作员 A"));

        mockMvc.perform(get("/api/reports/operations")
                        .param("orderId", String.valueOf(order.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].seqNo").value(1))
                .andExpect(jsonPath("$[0].completedQty").value(2))
                .andExpect(jsonPath("$[1].seqNo").value(2))
                .andExpect(jsonPath("$[?(@.seqNo == 3)]").isEmpty());
    }

    @Test
    void operationLimitSkipsOrdersWithoutMatchesAndReappliesKeywordAndLineScope() throws Exception {
        DetailView first = createOrder(2);
        DetailView second = createOrder(2);
        String marker = "CTE-" + UUID.randomUUID().toString().substring(0, 8);
        jdbcTemplate.update("""
                UPDATE sales_order
                SET production_no = CONCAT(?, id),
                    due_at = CASE id WHEN ? THEN ? ELSE ? END
                WHERE id IN (?, ?)
                """, marker + "-", first.id(), LocalDateTime.of(2026, 12, 21, 18, 0),
                LocalDateTime.of(2026, 12, 22, 18, 0), first.id(), second.id());
        jdbcTemplate.update("UPDATE order_operation SET status = 'COMPLETED' WHERE order_id = ?",
                first.id());
        String operationKeyword = "OPKEY-" + UUID.randomUUID().toString().substring(0, 8);
        jdbcTemplate.update("UPDATE order_operation SET operation_name = ? WHERE order_id = ? AND seq_no = 2",
                operationKeyword, second.id());

        mockMvc.perform(get("/api/reports/operations")
                        .param("keyword", marker)
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].orderId").value(second.id()))
                .andExpect(jsonPath("$[0].seqNo").value(1));

        mockMvc.perform(get("/api/reports/operations")
                        .param("keyword", marker)
                        .param("includeCompleted", "true")
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].orderId").value(first.id()))
                .andExpect(jsonPath("$[0].seqNo").value(1));

        mockMvc.perform(get("/api/reports/operations").param("keyword", operationKeyword))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].orderId").value(second.id()))
                .andExpect(jsonPath("$[0].seqNo").value(2));

        Long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'LINE' WHERE id = ?", plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);
        sqlSessionTemplate.clearCache();
        mockMvc.perform(get("/api/reports/operations").param("keyword", marker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void equipmentOptionsUseBoundPersonEvenWhenRequestClaimsAnotherPerson() throws Exception {
        DetailView order = createOrder(2);
        long operationId = operationId(order.id(), 1);

        mockMvc.perform(get("/api/reports/equipment")
                        .param("operationId", String.valueOf(operationId))
                        .param("personCode", "P07"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'M03')].code").isNotEmpty())
                .andExpect(jsonPath("$[?(@.code == 'M01')].code").isNotEmpty())
                .andExpect(jsonPath("$[?(@.code == 'QC1')]").isEmpty());
    }

    @Test
    void operatorReportsAreFilteredByBoundPersonEvenWithOrderAndPersonQuery() throws Exception {
        DetailView ownOrder = createOrder(3);
        DetailView otherOrder = createOrder(3);
        long ownOperation = operationId(ownOrder.id(), 1);
        long otherOperation = operationId(otherOrder.id(), 1);

        mockMvc.perform(post("/api/reports")
                        .with(user(userDetailsService.loadUserByUsername("operator")))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request(
                                ownOperation, 1, 0, "M03", "P02", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.report.personCode").value("P01"));

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request(
                                otherOperation, 1, 0, "M03", "P02", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.report.personCode").value("P02"));

        mockMvc.perform(get("/api/reports")
                        .with(user(userDetailsService.loadUserByUsername("operator")))
                        .param("personCode", "P02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].orderId").value(ownOrder.id()))
                .andExpect(jsonPath("$[0].personCode").value("P01"));

        mockMvc.perform(get("/api/reports")
                        .with(user(userDetailsService.loadUserByUsername("operator")))
                        .param("orderId", String.valueOf(otherOrder.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorCannotSubmitIncompatibleEquipmentOrOperationOutsideTaskPool() throws Exception {
        DetailView longOrder = createOrder(2, "long", "long");
        long longOperation = operationId(longOrder.id(), 1);
        assertReportRejected(request(longOperation, 1, 0, "M03", "P02",
                UUID.randomUUID().toString()), "EQUIPMENT_NOT_IN_TASK_POOL");

        DetailView housingOrder = createOrder(2);
        long inspectionOperation = operationId(housingOrder.id(), 3);
        assertReportRejected(request(inspectionOperation, 1, 0, "QC1", "P01",
                UUID.randomUUID().toString()), "EQUIPMENT_NOT_IN_TASK_POOL");

        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM work_report WHERE order_operation_id IN (?, ?)
                """, Integer.class, longOperation, inspectionOperation)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?",
                Integer.class, longOperation)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?",
                Integer.class, inspectionOperation)).isZero();
    }

    @Test
    void plannerAlsoCannotSubmitEquipmentIncompatibleWithOperation() throws Exception {
        DetailView longOrder = createOrder(2, "long", "long");
        long operationId = operationId(longOrder.id(), 1);

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request(
                                operationId, 1, 0, "M03", "P01", UUID.randomUUID().toString()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?",
                Integer.class, operationId)).isZero();
    }

    @Test
    void unboundOrInactiveOperatorPersonFailsClosedForReadsAndSubmit() throws Exception {
        jdbcTemplate.update("UPDATE app_user SET person_code = NULL WHERE username = 'operator'");
        AppUserDetails unbound = operatorWithPerson(null);
        mockMvc.perform(get("/api/reports/operations").with(user(unbound)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_PERSON_MISSING"));
        mockMvc.perform(get("/api/reports").with(user(unbound)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_PERSON_MISSING"));
        mockMvc.perform(get("/api/reports/equipment")
                        .with(user(unbound))
                        .param("operationId", "1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_PERSON_MISSING"));

        DetailView order = createOrder(2);
        long operationId = operationId(order.id(), 1);
        jdbcTemplate.update("UPDATE app_user SET person_code = 'P01' WHERE username = 'operator'");
        jdbcTemplate.update("UPDATE person SET active = 0 WHERE code = 'P01'");
        AppUserDetails inactive = operatorWithPerson("P01");

        mockMvc.perform(get("/api/reports/operations").with(user(inactive)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_PERSON_UNAVAILABLE"));
        mockMvc.perform(post("/api/reports")
                        .with(user(inactive))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request(
                                operationId, 1, 0, "M03", "P02", UUID.randomUUID().toString()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_PERSON_UNAVAILABLE"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?",
                Integer.class, operationId)).isZero();
    }

    @Test
    void rejectsGoodQuantityAboveRemainingWithoutWritingReport() throws Exception {
        DetailView order = createOrder(3);
        long operationId = operationId(order.id(), 1);

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                request(operationId, 4, 0, "M03", "P01", UUID.randomUUID().toString()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_QTY_EXCEEDED"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?", Integer.class, operationId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?", Integer.class, operationId)).isZero();
    }

    @Test
    void rejectsReusingIdempotencyKeyWithDifferentQuantities() throws Exception {
        DetailView order = createOrder(6);
        long operationId = operationId(order.id(), 1);
        String key = UUID.randomUUID().toString();

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                request(operationId, 1, 0, "M03", "P01", key))))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                request(operationId, 2, 0, "M03", "P01", key))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSE"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?", Integer.class, operationId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM work_report WHERE order_operation_id = ?", Integer.class, operationId))
                .isEqualTo(1);
    }

    @Test
    void lastOperationCompletionSetsOrderCompletedAndDoesNotSumOperationQuantities() throws Exception {
        DetailView order = createOrder(3);
        for (int seq = 1; seq <= 3; seq++) {
            long operationId = operationId(order.id(), seq);
            String equipment = seq == 3 ? "QC1" : seq == 2 ? "M01" : "M03";
            String person = seq == 3 ? "P07" : "P01";
            mockMvc.perform(post("/api/reports")
                            .contentType(APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(request(
                                    operationId, 3, 0, equipment, person, UUID.randomUUID().toString()))))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/orders/{id}", order.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.completedQty").value(3))
                .andExpect(jsonPath("$.operations[0].status").value("COMPLETED"))
                .andExpect(jsonPath("$.operations[2].status").value("COMPLETED"));
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorCannotWriteOrdersOrReadAudit() throws Exception {
        CreateRequest orderRequest = new CreateRequest("IT-AUTH-" + UUID.randomUUID().toString().substring(0, 8),
                "IT-AUTH-PROD-" + UUID.randomUUID().toString().substring(0, 8), "虚拟权限产品",
                1, LocalDateTime.of(2026, 12, 20, 18, 0), null,
                "small", "housing", true, true);

        mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(orderRequest)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/audit"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isForbidden());
        // 安全规则收敛到方法层后，启用中的资源是排产参考数据，任何登录账号可读；
        // 但 includeInactive=true 仍需 master:edit，操作员被拒。
        mockMvc.perform(get("/api/master/resources"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/master/resources").param("includeInactive", "true"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/resources/downtime"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/reports/operations"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/dashboard.html"))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .redirectedUrl("/reports.html"));
        mockMvc.perform(get("/reports.html"))
                .andExpect(status().isOk());
    }

    @Test
    void plannerKeepsProductionReadAccessButAdminApisStayDenied() throws Exception {
        mockMvc.perform(get("/api/orders")).andExpect(status().isOk());
        mockMvc.perform(get("/api/master/resources")).andExpect(status().isOk());
        mockMvc.perform(get("/api/resources/downtime")).andExpect(status().isOk());
        mockMvc.perform(get("/api/reports/operations")).andExpect(status().isOk());
        mockMvc.perform(get("/dashboard.html")).andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/users")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/audit")).andExpect(status().isForbidden());
        // 路径层收敛后，已登录用户访问不存在的 /api 地址得到标准 404（而非 403）；
        // 未登录访问仍由 .requestMatchers("/api/**").authenticated() 拦成 401。
        mockMvc.perform(get("/api/future/unclassified")).andExpect(status().isNotFound());
    }

    @Test
    @WithAnonymousUser
    void anonymousApiRequestGetsJsonUnauthorized() throws Exception {
        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void reportCanTargetSecondLotAndPersistsTimesReasonAndLotProgress() throws Exception {
        DetailView order = createOrder(4);
        long operationId = operationId(order.id(), 1);
        long defaultLotId = jdbcTemplate.queryForObject(
                "SELECT id FROM production_lot WHERE order_id = ? AND lot_no = 'L01'",
                Long.class, order.id());

        mockMvc.perform(post("/api/batches/orders/{orderId}/split", order.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new com.machining.aps.batch.BatchDtos.SplitLotRequest(
                                        2, defaultLotId, "L02"))))
                .andExpect(status().isOk());
        long secondLotId = jdbcTemplate.queryForObject(
                "SELECT id FROM production_lot WHERE order_id = ? AND lot_no = 'L02'",
                Long.class, order.id());

        mockMvc.perform(get("/api/reports/operations/{operationId}/lots", operationId)
                        .with(user(userDetailsService.loadUserByUsername("operator"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.lotNo == 'L02')].plannedQty").isNotEmpty());

        LocalDateTime startedAt = LocalDateTime.of(2026, 12, 16, 8, 0);
        LocalDateTime endedAt = LocalDateTime.of(2026, 12, 16, 9, 30);
        SubmitRequest request = new SubmitRequest(operationId, 2, 1, null,
                "M03", "P02", UUID.randomUUID().toString(), secondLotId,
                startedAt, endedAt, "虚拟缺陷原因");

        mockMvc.perform(post("/api/reports")
                        .with(user(userDetailsService.loadUserByUsername("operator")))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.report.personCode").value("P01"))
                .andExpect(jsonPath("$.report.lotId").value(secondLotId))
                .andExpect(jsonPath("$.report.lotNo").value("L02"))
                .andExpect(jsonPath("$.report.defectReason").value("虚拟缺陷原因"));

        assertThat(jdbcTemplate.queryForObject("""
                SELECT completed_qty FROM lot_operation
                WHERE lot_id = ? AND order_operation_id = ?
                """, Integer.class, secondLotId, operationId)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT completed_qty FROM lot_operation
                WHERE lot_id = ? AND order_operation_id = ?
                """, Integer.class, defaultLotId, operationId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_qty FROM order_operation WHERE id = ?",
                Integer.class, operationId)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT started_at FROM work_report WHERE order_operation_id = ?",
                LocalDateTime.class, operationId)).isEqualTo(startedAt);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT ended_at FROM work_report WHERE order_operation_id = ?",
                LocalDateTime.class, operationId)).isEqualTo(endedAt);

        SubmitRequest overLotRemaining = new SubmitRequest(operationId, 1, 0, null,
                "M03", "P01", UUID.randomUUID().toString(), secondLotId,
                null, null, null);
        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(overLotRemaining)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_QTY_EXCEEDED"));
    }

    @Test
    void lineScopeFiltersReportListsAndBlocksForeignOrderSubmitBatchAndDeliveryActions()
            throws Exception {
        DetailView allowedOrder = createOrder(2);
        DetailView deniedOrder = createOrder(2);
        long allowedOperation = operationId(allowedOrder.id(), 1);
        long deniedOperation = operationId(deniedOrder.id(), 1);

        for (long operation : new long[]{allowedOperation, deniedOperation}) {
            mockMvc.perform(post("/api/reports")
                            .contentType(APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(request(
                                    operation, 1, 0, "M03", "P01", UUID.randomUUID().toString()))))
                    .andExpect(status().isCreated());
        }
        for (DetailView order : new DetailView[]{allowedOrder, deniedOrder}) {
            mockMvc.perform(post("/api/deliveries/orders/{orderId}", order.id())
                            .contentType(APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(
                                    new com.machining.aps.batch.BatchDtos.CreateDeliveryRequest(
                                            null, 1, null, "虚拟交付"))))
                    .andExpect(status().isOk());
        }
        long deniedDeliveryId = jdbcTemplate.queryForObject(
                "SELECT id FROM delivery_batch WHERE order_id = ?",
                Long.class, deniedOrder.id());

        jdbcTemplate.update("INSERT INTO production_line (code, name, short_name, color, active) "
                + "VALUES ('IT-LINE-A', '虚拟 A 线', 'A', '#aaa', 1)");
        jdbcTemplate.update("INSERT INTO production_line (code, name, short_name, color, active) "
                + "VALUES ('IT-LINE-B', '虚拟 B 线', 'B', '#bbb', 1)");
        jdbcTemplate.update("UPDATE sales_order SET line_code = 'IT-LINE-A' WHERE id = ?",
                allowedOrder.id());
        jdbcTemplate.update("UPDATE sales_order SET line_code = 'IT-LINE-B' WHERE id = ?",
                deniedOrder.id());
        Long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'LINE', person_code = NULL WHERE id = ?",
                plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);
        jdbcTemplate.update("INSERT INTO user_line_scope (user_id, line_code) VALUES (?, 'IT-LINE-A')",
                plannerId);

        mockMvc.perform(get("/api/reports")
                        .param("orderId", String.valueOf(allowedOrder.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].orderId").value(allowedOrder.id()));
        mockMvc.perform(get("/api/reports")
                        .param("orderId", String.valueOf(deniedOrder.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/reports/operations")
                        .param("orderId", String.valueOf(deniedOrder.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request(
                                deniedOperation, 1, 0, "M03", "P01",
                                UUID.randomUUID().toString()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
        mockMvc.perform(get("/api/batches").param("orderId", String.valueOf(deniedOrder.id())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
        mockMvc.perform(get("/api/deliveries")
                        .param("orderId", String.valueOf(deniedOrder.id())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/deliveries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.orderId == " + deniedOrder.id() + ")]").isEmpty())
                .andExpect(jsonPath("$[?(@.orderId == " + allowedOrder.id() + ")].orderId").isNotEmpty());
        mockMvc.perform(post("/api/deliveries/{id}/ship", deniedDeliveryId)
                        .contentType(APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DELIVERY_DATA_SCOPE_DENIED"));
    }

    @Test
    void selfScopeOnNonOperatorStillConstrainsReportsAndDeniesUnownedBatches() throws Exception {
        DetailView order = createOrder(2);
        long operationId = operationId(order.id(), 1);
        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request(
                                operationId, 1, 0, "M03", "P01", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request(
                                operationId, 1, 0, "M03", "P02", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated());

        Long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'SELF', person_code = 'P01' WHERE id = ?",
                plannerId);

        mockMvc.perform(get("/api/reports").param("orderId", String.valueOf(order.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].personCode").value("P01"));
        mockMvc.perform(get("/api/batches").param("orderId", String.valueOf(order.id())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
    }

    private DetailView createOrder(int qty) {
        return createOrder(qty, "housing", "small");
    }

    private DetailView createOrder(int qty, String routeCode, String sizeCode) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        var admin = userDetailsService.loadUserByUsername("admin");
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        admin, null, admin.getAuthorities()));
        try {
            return orderService.create(new CreateRequest("IT-REPORT-" + suffix,
                    "IT-RP-" + suffix, "虚拟报工产品", qty,
                    LocalDateTime.of(2026, 12, 20, 18, 0), null,
                    sizeCode, routeCode, true, true));
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    private void assertReportRejected(SubmitRequest request, String code) throws Exception {
        mockMvc.perform(post("/api/reports")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(code));
    }

    private AppUserDetails operatorWithPerson(String personCode) {
        AppUserDetails current = (AppUserDetails) userDetailsService.loadUserByUsername("operator");
        AppUser user = current.user();
        return new AppUserDetails(new AppUser(user.id(), user.username(), user.passwordHash(),
                user.displayName(), user.role(), personCode, user.active(),
                user.mustChangePassword(), user.createdAt(), user.updatedAt()));
    }

    private long operationId(long orderId, int seqNo) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM order_operation WHERE order_id = ? AND seq_no = ?",
                Long.class, orderId, seqNo);
    }

    private static SubmitRequest request(long operationId, int goodQty, int scrapQty,
                                         String equipmentCode, String personCode, String key) {
        return new SubmitRequest(operationId, goodQty, scrapQty, null,
                equipmentCode, personCode, key);
    }
}
