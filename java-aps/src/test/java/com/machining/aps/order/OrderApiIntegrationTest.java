package com.machining.aps.order;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import com.machining.aps.order.OrderDtos.OperationView;
import com.machining.aps.order.OrderDtos.UpdateRequest;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static com.machining.aps.support.TestRequests.post;
import static com.machining.aps.support.TestRequests.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class OrderApiIntegrationTest {
    private static final LocalDateTime DUE = LocalDateTime.of(2026, 12, 20, 18, 0);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SqlSessionTemplate sqlSessionTemplate;

    @Autowired
    @Qualifier("appUserDetailsService")
    private UserDetailsService userDetailsService;

    @Test
    void createsOrderWithRouteSnapshotAndFindsItBySameKeywordInListAndCount() throws Exception {
        String suffix = suffix();
        CreateRequest request = request(suffix, "IT-PROD-" + suffix, 10);

        MvcResult result = mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.productionNo").value("IT-PROD-" + suffix))
                .andExpect(jsonPath("$.lineCode").value("flex"))
                .andExpect(jsonPath("$.operations.length()").value(3))
                .andReturn();
        DetailView created = objectMapper.readValue(
                result.getResponse().getContentAsByteArray(), DetailView.class);
        assertThat(created.operations()).extracting(op -> op.seqNo()).containsExactly(1, 2, 3);
        assertThat(created.operations()).allSatisfy(op -> {
            assertThat(op.plannedQty()).isEqualTo(10);
            assertThat(op.completedQty()).isZero();
        });

        mockMvc.perform(get("/api/orders")
                        .param("keyword", "IT-PROD-" + suffix)
                        .param("page", "1")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(created.id()))
                .andExpect(jsonPath("$.items[0].operationCount").value(3))
                .andExpect(jsonPath("$.items[0].completedQty").value(0));
    }

    @Test
    void copiesRouteDesignatedEquipmentIntoOrderSnapshotAndKeepsItDuringDeliveryUpdate() throws Exception {
        jdbcTemplate.update("UPDATE route_operation SET designated_equipment_code = 'M01' "
                + "WHERE route_code = 'housing' AND seq_no = 1");
        jdbcTemplate.update("UPDATE route_operation SET designated_equipment_code = NULL "
                + "WHERE route_code = 'housing' AND seq_no = 2");

        MvcResult formResult = mockMvc.perform(get("/api/master/order-form").param("lineCode", "flex"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode form = objectMapper.readTree(formResult.getResponse().getContentAsByteArray());
        JsonNode operations = null;
        for (JsonNode route : form.path("routes")) {
            if ("housing".equals(route.path("code").asText())) {
                operations = route.path("operations");
                break;
            }
        }
        assertThat(operations).isNotNull();
        assertThat(operations.get(0).path("designatedEquipmentCode").asText()).isEqualTo("M01");
        assertThat(operations.get(1).path("designatedEquipmentCode").isNull()).isTrue();

        String suffix = suffix();
        CreateRequest request = request(suffix, "IT-EQ-" + suffix, 10);
        DetailView created = create(request);
        assertThat(created.operations())
                .extracting(OperationView::designatedEquipmentCode)
                .containsExactly("M01", null, null);
        assertThat(jdbcTemplate.queryForList("""
                SELECT designated_equipment_code
                FROM order_operation
                WHERE order_id = ?
                ORDER BY seq_no
                """, String.class, created.id())).containsExactly("M01", null, null);

        jdbcTemplate.update("UPDATE route_operation SET designated_equipment_code = 'M02' "
                + "WHERE route_code = 'housing' AND seq_no = 1");
        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(10, DUE, created.version(), null, "验证路线快照不变"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[0].designatedEquipmentCode").value("M01"));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT designated_equipment_code
                FROM order_operation
                WHERE order_id = ? AND seq_no = 1
                """, String.class, created.id())).isEqualTo("M01");
    }

    @Test
    void plannerCanTemporarilyDesignateEquipmentForOrderOperationAndClearIt() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-DM-" + suffix, 8));

        // 已开工 → 冲突（放在首次 selectOperations 之前，避免测试事务内 MyBatis 一级缓存读到旧行）
        jdbcTemplate.update("UPDATE order_operation SET completed_qty = 3 WHERE order_id = ? AND seq_no = 1",
                created.id());
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 1)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M01"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPERATION_STARTED"));
        jdbcTemplate.update("UPDATE order_operation SET completed_qty = 0 WHERE order_id = ? AND seq_no = 1",
                created.id());

        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M02"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[1].designatedEquipmentCode").value("M02"));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT designated_equipment_code FROM order_operation
                WHERE order_id = ? AND seq_no = 2
                """, String.class, created.id())).isEqualTo("M02");

        // 未知机台 → 400
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("NO-SUCH"))))
                .andExpect(status().isBadRequest());

        // 空串 = 取消指定
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("  "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[1].designatedEquipmentCode")
                        .value(org.hamcrest.Matchers.nullValue()));

        // 工序不存在
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 99)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M02"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void operatorCannotDesignateEquipment() throws Exception {
        String suffix = suffix();
        // 由有建单权限的 planner 准备数据，再验证 operator 无 schedule:edit。
        DetailView created = create(request(suffix, "IT-DMO-" + suffix, 8));
        UserDetails operator = userDetailsService.loadUserByUsername("operator");
        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 1)
                        .with(user(operator))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M01"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void generatesDistinctProductionNumbersWhenLeftBlank() throws Exception {
        String suffix = suffix();
        DetailView first = create(request(suffix + "A", " ", 6));
        DetailView second = create(request(suffix + "B", null, 7));

        assertThat(first.productionNo()).startsWith("YM-DEMO-");
        assertThat(second.productionNo()).startsWith("YM-DEMO-");
        assertThat(first.productionNo()).isNotEqualTo(second.productionNo());
    }

    @Test
    void rejectsStaleVersion() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-PROD-" + suffix, 20));
        UpdateRequest update = new UpdateRequest(20, DUE.plusDays(1), 0, null, "验证版本冲突");

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(update)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }

    @Test
    void rejectsQuantityBelowReportedProgress() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-QTY-" + suffix, 20));
        jdbcTemplate.update("UPDATE order_operation SET completed_qty = 8 WHERE order_id = ?",
                created.id());

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(5, DUE, 0, null, "验证数量不能低于报工"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QTY_BEFORE_REPORTED"));
    }

    @Test
    void changesOrderLineWithoutRewritingRouteOrOperationSnapshot() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-LINE-" + suffix, 12));
        String routeCode = created.routeCode();
        String routeLine = jdbcTemplate.queryForObject(
                "SELECT line_code FROM process_route WHERE code = ?", String.class, routeCode);
        List<String> operationGroups = created.operations().stream()
                .map(OperationView::operationGroup).toList();

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(12, DUE.plusDays(1), 0, "long", "   "))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(12, DUE.plusDays(1), 0, "long", "产线平衡测试调整"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineCode").value("long"))
                .andExpect(jsonPath("$.routeCode").value(routeCode))
                .andExpect(jsonPath("$.version").value(1));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT line_code FROM sales_order WHERE id = ?", String.class, created.id()))
                .isEqualTo("long");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT route_code FROM sales_order WHERE id = ?", String.class, created.id()))
                .isEqualTo(routeCode);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT line_code FROM process_route WHERE code = ?", String.class, routeCode))
                .isEqualTo(routeLine);
        DetailView reloaded = objectMapper.readValue(
                mockMvc.perform(get("/api/orders/{id}", created.id()))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsByteArray(), DetailView.class);
        assertThat(reloaded.operations()).extracting(OperationView::operationGroup)
                .containsExactlyElementsOf(operationGroups);
    }

    @Test
    void nullLineKeepsCurrentLineAndRejectsBlankUnknownOrInactiveTarget() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-LINE-VALID-" + suffix, 8));

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(8, DUE, 0, null, "保持当前产线的测试修改"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineCode").value("flex"));

        jdbcTemplate.update("INSERT INTO production_line "
                + "(code, name, short_name, description, color, active) "
                + "VALUES ('IT-STOPPED', '测试停用线', '停用线', NULL, '#64748b', 0)");

        for (String target : new String[] {" ", "NO-SUCH-LINE", "IT-STOPPED"}) {
            mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                            .contentType(APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(
                                    new UpdateRequest(8, DUE, 1, target, "验证非法目标产线"))))
                    .andExpect(status().isBadRequest());
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT line_code FROM sales_order WHERE id = ?", String.class, created.id()))
                .isEqualTo("flex");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT version FROM sales_order WHERE id = ?", Integer.class, created.id()))
                .isEqualTo(1);
    }

    @Test
    void lineScopedPlannerCanOnlyCreateOrderFromAccessibleRouteLine() throws Exception {
        String suffix = suffix();
        String productionNo = "IT-CREATE-SCOPE-" + suffix;
        CreateRequest request = request(suffix, productionNo, 8);
        byte[] payload = objectMapper.writeValueAsBytes(request);

        mockMvc.perform(post("/api/orders")
                        .with(user(plannerWithLineScope("long")))
                        .contentType(APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sales_order WHERE production_no = ?",
                Integer.class, productionNo)).isZero();

        mockMvc.perform(post("/api/orders")
                        .with(user(plannerWithLineScope("flex")))
                        .contentType(APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.productionNo").value(productionNo))
                .andExpect(jsonPath("$.lineCode").value("flex"));
    }

    @Test
    void lineScopedPlannerCannotAccessSourceOrTargetOrderLine() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-LINE-SCOPE-" + suffix, 8));
        UpdateRequest toLong = new UpdateRequest(8, DUE, 0, "long", "验证产线数据范围");

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .with(user(plannerWithLineScope("long")))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(toLong)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));

        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .with(user(plannerWithLineScope("flex")))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(toLong)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT line_code FROM sales_order WHERE id = ?", String.class, created.id()))
                .isEqualTo("flex");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT version FROM sales_order WHERE id = ?", Integer.class, created.id()))
                .isZero();
    }

    @Test
    void orderListAndDetailAreFilteredByLineAndFailClosedForSelfOrEmptyLines() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-READ-SCOPE-" + suffix, 8));
        String keyword = created.productionNo();

        UserDetails longPlanner = plannerWithLineScope("long");
        mockMvc.perform(get("/api/orders").with(user(longPlanner))
                        .param("keyword", keyword))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));
        mockMvc.perform(get("/api/orders/{id}", created.id()).with(user(longPlanner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
        mockMvc.perform(get("/api/orders/{id}", 999999999L).with(user(longPlanner)))
                .andExpect(status().isNotFound());

        UserDetails flexPlanner = plannerWithLineScope("flex");
        mockMvc.perform(get("/api/orders").with(user(flexPlanner))
                        .param("keyword", keyword))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(created.id()));
        mockMvc.perform(get("/api/orders/{id}", created.id()).with(user(flexPlanner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(created.id()));

        UserDetails selfPlanner = plannerWithScope("SELF");
        mockMvc.perform(get("/api/orders").with(user(selfPlanner))
                        .param("keyword", keyword))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        mockMvc.perform(get("/api/orders/{id}", created.id()).with(user(selfPlanner)))
                .andExpect(status().isForbidden());

        UserDetails emptyLinePlanner = plannerWithScope("LINE");
        mockMvc.perform(get("/api/orders").with(user(emptyLinePlanner))
                        .param("keyword", keyword))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        mockMvc.perform(get("/api/orders/{id}", created.id()).with(user(emptyLinePlanner)))
                .andExpect(status().isForbidden());
    }

    @Test
    void designatedEquipmentChecksBothSourceOrderAndTargetEquipmentLines() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-DM-SCOPE-" + suffix, 8));
        String before = jdbcTemplate.queryForObject("""
                SELECT designated_equipment_code FROM order_operation
                WHERE order_id = ? AND seq_no = 2
                """, String.class, created.id());

        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .with(user(plannerWithLineScope("long")))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M02"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));

        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .with(user(plannerWithLineScope("flex")))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M09"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EQUIPMENT_LINE_SCOPE_DENIED"));

        assertThat(jdbcTemplate.queryForObject("""
                SELECT designated_equipment_code FROM order_operation
                WHERE order_id = ? AND seq_no = 2
                """, String.class, created.id())).isEqualTo(before);

        mockMvc.perform(put("/api/orders/{id}/operations/{seqNo}/designated-equipment",
                        created.id(), 2)
                        .with(user(plannerWithLineScope("flex")))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.DesignatedEquipmentRequest("M02"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[1].designatedEquipmentCode").value("M02"));
    }

    @Test
    void validatesQuantityAndExposesOrderFormMasterData() throws Exception {
        CreateRequest invalid = request(suffix(), "IT-INVALID", 0);
        mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(invalid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.qty").exists());

        mockMvc.perform(get("/api/master/order-form").param("lineCode", "flex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.routes.length()").value(5))
                .andExpect(jsonPath("$.routes[0].operations.length()").isNumber());

        mockMvc.perform(get("/api/master/resources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment.length()").value(12))
                .andExpect(jsonPath("$.people.length()").value(8));
    }

    @Test
    void overdueFilterOnlyReturnsActivePastDueOrdersIncludingMatchingCount() throws Exception {
        String suffix = suffix();
        DetailView active = create(request(suffix + "A", "IT-OD-" + suffix + "A", 6));
        DetailView completed = create(request(suffix + "B", "IT-OD-" + suffix + "B", 6));
        DetailView cancelled = create(request(suffix + "C", "IT-OD-" + suffix + "C", 6));
        DetailView future = create(request(suffix + "D", "IT-OD-" + suffix + "D", 6));

        jdbcTemplate.update("UPDATE sales_order SET due_at = '2020-01-02 18:00:00' WHERE id IN (?, ?, ?)",
                active.id(), completed.id(), cancelled.id());
        jdbcTemplate.update("UPDATE sales_order SET status = 'COMPLETED' WHERE id = ?", completed.id());
        jdbcTemplate.update("UPDATE sales_order SET status = 'CANCELLED' WHERE id = ?", cancelled.id());
        jdbcTemplate.update("UPDATE sales_order SET due_at = '2099-01-02 18:00:00' WHERE id = ?", future.id());
        sqlSessionTemplate.clearCache();

        mockMvc.perform(get("/api/orders")
                        .param("keyword", "IT-OD-" + suffix + "A")
                        .param("overdue", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(active.id()));

        for (DetailView closed : List.of(completed, cancelled)) {
            mockMvc.perform(get("/api/orders")
                            .param("keyword", closed.productionNo())
                            .param("overdue", "true"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(0))
                    .andExpect(jsonPath("$.items.length()").value(0));
        }
        mockMvc.perform(get("/api/orders")
                        .param("keyword", future.productionNo())
                        .param("overdue", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void overdueReviewShowsActualProgressPlanAndPendingChangeAndPersistsFactSnapshot() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-OR-" + suffix, 10));
        LocalDateTime customerDue = LocalDateTime.of(2020, 1, 2, 18, 0);
        LocalDateTime plannedDue = LocalDateTime.of(2020, 1, 1, 12, 0);
        jdbcTemplate.update("""
                        UPDATE sales_order
                        SET due_at = ?, shipping_buffer_minutes = 120,
                            internal_due_at = DATE_SUB(?, INTERVAL 120 MINUTE), planned_due_at = ?
                        WHERE id = ?
                        """, customerDue, customerDue, plannedDue, created.id());
        jdbcTemplate.update("""
                        UPDATE order_operation
                        SET actual_start_at = '2020-01-01 08:30:00',
                            actual_end_at = '2020-01-01 10:00:00',
                            actual_equipment_code = 'M01', actual_person_code = 'P01'
                        WHERE order_id = ? AND seq_no = 1
                        """, created.id());
        long operationId = jdbcTemplate.queryForObject(
                "SELECT id FROM order_operation WHERE order_id = ? AND seq_no = 1",
                Long.class, created.id());
        long lotId = jdbcTemplate.queryForObject(
                "SELECT id FROM production_lot WHERE order_id = ? AND lot_no = 'L01'",
                Long.class, created.id());
        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        String runNote = "IT-OR-RUN-" + suffix;
        jdbcTemplate.update("""
                        INSERT INTO schedule_run(trigger_type, status, note, created_by, published_at)
                        VALUES ('MANUAL', 'PUBLISHED', ?, ?, '2099-01-03 09:00:00')
                        """, runNote, plannerId);
        long runId = jdbcTemplate.queryForObject(
                "SELECT id FROM schedule_run WHERE note = ?", Long.class, runNote);
        jdbcTemplate.update("""
                        INSERT INTO schedule_task(run_id, order_id, order_operation_id, lot_id,
                            start_at, end_at, standard_minutes, scheduled_minutes,
                            order_qty, unassigned, locked, frozen)
                        VALUES (?, ?, ?, ?, '2020-01-02 08:00:00', '2020-01-04 18:00:00',
                            60, 60, 10, 0, 1, 1)
                        """, runId, created.id(), operationId, lotId);
        sqlSessionTemplate.clearCache();

        mockMvc.perform(get("/api/orders/{id}/overdue-review", created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdue").value(true))
                .andExpect(jsonPath("$.shippingBufferMinutes").value(120))
                .andExpect(jsonPath("$.customerDueAt").exists())
                .andExpect(jsonPath("$.internalDueAt").exists())
                .andExpect(jsonPath("$.plannedDueAt").exists())
                .andExpect(jsonPath("$.operations[0].actualStartAt").exists())
                .andExpect(jsonPath("$.operations[0].actualEndAt").exists())
                .andExpect(jsonPath("$.operations[0].actualEquipmentCode").value("M01"))
                .andExpect(jsonPath("$.publishedPlan.runId").value(runId))
                .andExpect(jsonPath("$.publishedPlan.taskCount").value(1))
                .andExpect(jsonPath("$.publishedPlan.unassignedCount").value(0))
                .andExpect(jsonPath("$.publishedPlan.lockedCount").value(1))
                .andExpect(jsonPath("$.publishedPlan.frozenCount").value(1))
                .andExpect(jsonPath("$.suggestedAction").value("CAPACITY_ACTION"));

        String requestNo = "IT-OR-WF-" + suffix;
        jdbcTemplate.update("""
                        INSERT INTO workflow_request(request_no, request_type, entity_type, entity_id,
                            title, status, requested_by)
                        VALUES (?, 'DUE_CHANGE', 'ORDER', ?, '虚拟交期变更', 'PENDING', ?)
                        """, requestNo, String.valueOf(created.id()), plannerId);
        sqlSessionTemplate.clearCache();
        mockMvc.perform(get("/api/orders/{id}/overdue-review", created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingDueChangeRequests").value(1))
                .andExpect(jsonPath("$.suggestedAction").value("WAIT_DUE_CHANGE"));

        OverdueDtos.ReviewRequest invalidDecision =
                new OverdueDtos.ReviewRequest("DELETE_PLAN", "不应接受的结论");
        mockMvc.perform(post("/api/orders/{id}/overdue-reviews", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(invalidDecision)))
                .andExpect(status().isBadRequest());
        OverdueDtos.ReviewRequest blankNote =
                new OverdueDtos.ReviewRequest("FOLLOW_UP", " ");
        mockMvc.perform(post("/api/orders/{id}/overdue-reviews", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(blankNote)))
                .andExpect(status().isBadRequest());

        OverdueDtos.ReviewRequest review =
                new OverdueDtos.ReviewRequest("FOLLOW_UP", "已核对虚拟进度，等待客户确认");
        mockMvc.perform(post("/api/orders/{id}/overdue-reviews", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(review)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.history.length()").value(1))
                .andExpect(jsonPath("$.history[0].decision").value("FOLLOW_UP"))
                .andExpect(jsonPath("$.history[0].decisionLabel").value("已核查，待进一步跟进"))
                .andExpect(jsonPath("$.history[0].reviewerId").isNumber())
                .andExpect(jsonPath("$.history[0].facts.orderId").value(created.id()))
                .andExpect(jsonPath("$.history[0].facts.publishedPlan.taskCount").value(1));

        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM order_overdue_review WHERE order_id = ? AND decision = ?
                """, Integer.class, created.id(), "FOLLOW_UP")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'ORDER_OVERDUE_REVIEWED' AND entity_id = ?
                """, Integer.class, String.valueOf(created.id()))).isEqualTo(1);

        UserDetails longPlanner = plannerWithLineScope("long");
        mockMvc.perform(get("/api/orders/{id}/overdue-review", created.id())
                        .with(user(longPlanner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
        mockMvc.perform(post("/api/orders/{id}/overdue-reviews", created.id())
                        .with(user(longPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(review)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM order_overdue_review WHERE order_id = ?",
                Integer.class, created.id())).isEqualTo(1);
    }

    @Test
    void cancellationRequiresPermissionReasonVersionAndKeepsPlanAndOperations() throws Exception {
        String suffix = suffix();
        DetailView created = create(request(suffix, "IT-CX-" + suffix, 8));
        long operationId = jdbcTemplate.queryForObject(
                "SELECT id FROM order_operation WHERE order_id = ? AND seq_no = 1",
                Long.class, created.id());
        long lotId = jdbcTemplate.queryForObject(
                "SELECT id FROM production_lot WHERE order_id = ? AND lot_no = 'L01'",
                Long.class, created.id());
        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        String runNote = "IT-CX-RUN-" + suffix;
        jdbcTemplate.update("""
                        INSERT INTO schedule_run(trigger_type, status, note, created_by, published_at)
                        VALUES ('MANUAL', 'PUBLISHED', ?, ?, CURRENT_TIMESTAMP)
                        """, runNote, plannerId);
        long runId = jdbcTemplate.queryForObject(
                "SELECT id FROM schedule_run WHERE note = ?", Long.class, runNote);
        jdbcTemplate.update("""
                        INSERT INTO schedule_task(run_id, order_id, order_operation_id, lot_id,
                            start_at, end_at, standard_minutes, scheduled_minutes, order_qty)
                        VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 30, 30, 8)
                        """, runId, created.id(), operationId, lotId);

        UserDetails operator = userDetailsService.loadUserByUsername("operator");
        mockMvc.perform(post("/api/orders/{id}/cancel", created.id())
                        .with(user(operator))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.CancelRequest("无权限不应取消", created.version()))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders/{id}/cancel", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.CancelRequest(" ", created.version()))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/orders/{id}/cancel", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.CancelRequest("旧版本", 999))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        mockMvc.perform(post("/api/orders/{id}/cancel", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.CancelRequest("虚拟客户确认取消", created.version()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.version").value(created.version() + 1));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_task WHERE run_id = ? AND order_id = ?",
                Integer.class, runId, created.id())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM order_operation WHERE order_id = ?",
                Integer.class, created.id())).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'ORDER_CANCELLED' AND entity_id = ?
                  AND JSON_UNQUOTE(JSON_EXTRACT(detail_json, '$.reason')) = ?
                """, Integer.class, String.valueOf(created.id()), "虚拟客户确认取消"))
                .isEqualTo(1);

        sqlSessionTemplate.clearCache();
        mockMvc.perform(get("/api/orders/{id}/overdue-review", created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestedAction").value("CANCELLED"));
        mockMvc.perform(post("/api/orders/{id}/overdue-reviews", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OverdueDtos.ReviewRequest("FOLLOW_UP", "关闭后不应再记录"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_CLOSED"));
        mockMvc.perform(put("/api/orders/{id}/delivery", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(8, DUE, created.version() + 1, null, "关闭后禁止修改"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_CLOSED"));
        mockMvc.perform(post("/api/orders/{id}/cancel", created.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.CancelRequest("重复取消", created.version() + 1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_CLOSED"));
    }

    @Test
    void completedOrFullyReportedOrdersCannotBeCancelledOrReopenedByDeliveryEdit() throws Exception {
        DetailView reported = create(request(suffix(), "IT-CF-" + suffix(), 6));
        jdbcTemplate.update("""
                UPDATE order_operation SET completed_qty = 6
                WHERE order_id = ? AND seq_no = 3
                """, reported.id());
        sqlSessionTemplate.clearCache();

        mockMvc.perform(post("/api/orders/{id}/cancel", reported.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new OrderDtos.CancelRequest("不应抹掉报工", reported.version()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FINAL_OPERATION_REPORTED"));

        DetailView completed = create(request(suffix(), "IT-CF-" + suffix(), 6));
        jdbcTemplate.update("UPDATE sales_order SET status = 'COMPLETED' WHERE id = ?", completed.id());
        sqlSessionTemplate.clearCache();
        mockMvc.perform(put("/api/orders/{id}/delivery", completed.id())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new UpdateRequest(6, DUE.plusDays(2), completed.version(), null, "完成后禁止修改"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_CLOSED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT due_at FROM sales_order WHERE id = ?", LocalDateTime.class, completed.id()))
                .isEqualTo(DUE);
    }

    private UserDetails plannerWithLineScope(String lineCode) {
        return plannerWithScope("LINE", lineCode);
    }

    private UserDetails plannerWithScope(String dataScope, String... lineCodes) {
        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = ? WHERE id = ?",
                dataScope, plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);
        for (String lineCode : lineCodes) {
            jdbcTemplate.update("INSERT INTO user_line_scope(user_id, line_code) VALUES (?, ?)",
                    plannerId, lineCode);
        }
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername("planner");
    }

    private DetailView create(CreateRequest request) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsByteArray(), DetailView.class);
    }

    private static CreateRequest request(String suffix, String productionNo, int qty) {
        return new CreateRequest("IT-CUST-" + suffix, productionNo, "虚拟测试产品",
                qty, DUE, null, "small", "housing", true, true);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
