package com.machining.aps.order;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderDtos.DetailView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static com.machining.aps.support.TestRequests.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L1 学习任务：先阅读任务卡，再修改 OrderMapper.xml 和 index.html。
 * 测试数据全部是虚拟的，并随测试事务回滚。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class L1OrderQueryLearningTest {
    private static final LocalDateTime DUE_START = LocalDateTime.of(2026, 12, 20, 0, 0);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void filtersByDueRangeWithInclusiveStartAndExclusiveEndInListAndTotal() throws Exception {
        String keyword = "L1-DUE-" + suffix();
        DetailView atStart = create(keyword + "-A", DUE_START);
        DetailView inside = create(keyword + "-B", DUE_START.plusDays(1));
        DetailView atEnd = create(keyword + "-C", DUE_START.plusDays(2));

        JsonNode page = getOrders(keyword, DUE_START, DUE_START.plusDays(2), null, 1, 20);

        assertThat(page.get("total").asInt())
                .as("total 必须和列表使用相同的交期过滤条件，且排除正好落在 dueTo 的订单")
                .isEqualTo(2);
        assertThat(page.get("items").size()).isEqualTo(2);
        assertThat(ids(page.get("items")))
                .containsExactlyInAnyOrder(atStart.id(), inside.id())
                .doesNotContain(atEnd.id());
    }

    @Test
    void pagesStayInUniqueIdOrderWhenDueAndOrderDateAreTied() throws Exception {
        String keyword = "L1-SORT-" + suffix();
        LocalDateTime due = DUE_START.plusDays(4);
        DetailView first = create(keyword + "-A", due);
        DetailView second = create(keyword + "-B", due);
        DetailView third = create(keyword + "-C", due);
        LocalDateTime sameOrderDate = LocalDateTime.of(2026, 12, 10, 9, 30);
        jdbcTemplate.update("UPDATE sales_order SET order_date = ? WHERE id IN (?, ?, ?)",
                sameOrderDate, first.id(), second.id(), third.id());
        jdbcTemplate.update("""
                UPDATE order_operation
                SET completed_qty = 1, status = 'COMPLETED'
                WHERE order_id = ? AND seq_no = 3
                """, third.id());

        List<Long> observedIds = new ArrayList<>();
        for (int pageNumber = 1; pageNumber <= 3; pageNumber++) {
            JsonNode page = getOrders(keyword, null, null, null, pageNumber, 1);
            assertThat(page.get("total").asInt()).isEqualTo(3);
            assertThat(page.get("items").size()).isEqualTo(1);
            JsonNode item = page.get("items").get(0);
            observedIds.add(item.get("id").asLong());
            assertThat(item.get("operationCount").asInt()).isEqualTo(3);
            assertThat(item.get("completedOperationCount").asInt())
                    .isEqualTo(pageNumber == 3 ? 1 : 0);
            assertThat(item.get("completedQty").asInt())
                    .isEqualTo(pageNumber == 3 ? 1 : 0);
        }

        assertThat(observedIds)
                .as("交期和下单时间相同时，最后必须有唯一排序键；这里按 id 升序核对三页")
                .containsExactly(first.id(), second.id(), third.id());
    }

    @Test
    void statusFilterAndEmptyPageKeepTotalAndPagedSummariesConsistent() throws Exception {
        String keyword = "L1-STATUS-" + suffix();
        LocalDateTime due = DUE_START.plusDays(6);
        DetailView first = create(keyword + "-A", due);
        DetailView second = create(keyword + "-B", due.plusHours(1));
        DetailView third = create(keyword + "-C", due.plusHours(2));
        jdbcTemplate.update("UPDATE sales_order SET status = 'IN_PROGRESS' WHERE id = ?", second.id());
        jdbcTemplate.update("""
                UPDATE order_operation
                SET completed_qty = 1, status = 'COMPLETED'
                WHERE order_id = ? AND seq_no IN (1, 3)
                """, second.id());

        JsonNode open = getOrders(keyword, null, null, "OPEN", 1, 20);
        assertThat(open.get("total").asInt()).isEqualTo(2);
        assertThat(ids(open.get("items"))).containsExactly(first.id(), third.id());

        JsonNode inProgress = getOrders(keyword, null, null, "IN_PROGRESS", 1, 20);
        assertThat(inProgress.get("total").asInt()).isEqualTo(1);
        assertThat(inProgress.get("items").size()).isEqualTo(1);
        JsonNode item = inProgress.get("items").get(0);
        assertThat(item.get("id").asLong()).isEqualTo(second.id());
        assertThat(item.get("operationCount").asInt()).isEqualTo(3);
        assertThat(item.get("completedOperationCount").asInt()).isEqualTo(2);
        assertThat(item.get("completedQty").asInt()).isEqualTo(1);

        JsonNode empty = getOrders(keyword, null, null, "IN_PROGRESS", 2, 1);
        assertThat(empty.get("total").asInt()).isEqualTo(1);
        assertThat(empty.get("items").size()).isZero();
    }

    private JsonNode getOrders(String keyword, LocalDateTime dueFrom, LocalDateTime dueTo,
                               String status, int pageNumber, int size) throws Exception {
        var request = get("/api/orders")
                .param("keyword", keyword)
                .param("page", String.valueOf(pageNumber))
                .param("size", String.valueOf(size));
        if (dueFrom != null) request.param("dueFrom", dueFrom.toString());
        if (dueTo != null) request.param("dueTo", dueTo.toString());
        if (status != null) request.param("status", status);

        MvcResult result = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private DetailView create(String customerOrderNo, LocalDateTime dueAt) throws Exception {
        CreateRequest request = new CreateRequest(
                customerOrderNo, null, "L1 虚拟学习产品", 1, dueAt,
                null, "small", "housing", true, true);
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(
                result.getResponse().getContentAsByteArray(), DetailView.class);
    }

    private static List<Long> ids(JsonNode items) {
        List<Long> ids = new ArrayList<>();
        items.forEach(item -> ids.add(item.get("id").asLong()));
        return ids;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
