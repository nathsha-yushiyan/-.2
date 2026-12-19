package com.machining.aps.readiness;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ReadinessOrderScopeIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SqlSessionTemplate sqlSessionTemplate;

    @Autowired
    @Qualifier("appUserDetailsService")
    private UserDetailsService userDetailsService;

    @Test
    void orderIdDeepLinkIsExactAndDoesNotBypassLineScope() throws Exception {
        createLine("IT-RDY-A", "虚拟齐套 A 线");
        createLine("IT-RDY-B", "虚拟齐套 B 线");
        jdbcTemplate.update("""
                INSERT INTO process_route (code, line_code, product_name, label, active)
                VALUES ('IT-RDY-ROUTE', 'IT-RDY-A', '虚拟齐套产品', '虚拟齐套路线', 1)
                """);
        long visibleOrder = createOrder("IT-RDY-A", "IT-RDY-VISIBLE");
        long foreignOrder = createOrder("IT-RDY-B", "IT-RDY-FOREIGN");
        UserDetails scopedAdmin = adminWithLineScope("IT-RDY-A");

        mockMvc.perform(get("/api/readiness")
                        .with(user(scopedAdmin))
                        .param("orderId", String.valueOf(visibleOrder)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].orderId").value(visibleOrder))
                .andExpect(jsonPath("$.items[0].lineCode").value("IT-RDY-A"))
                .andExpect(jsonPath("$.summary.total").value(1));

        mockMvc.perform(get("/api/readiness")
                        .with(user(scopedAdmin))
                        .param("orderId", String.valueOf(foreignOrder)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.summary.total").value(0));

        mockMvc.perform(get("/api/readiness/orders")
                        .with(user(scopedAdmin))
                        .param("orderId", "999999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));

        mockMvc.perform(get("/api/readiness")
                        .with(user(scopedAdmin))
                        .param("orderId", String.valueOf(visibleOrder))
                        .param("lineCode", "IT-RDY-B"))
                .andExpect(status().isForbidden());

        assertThat(jdbcTemplate.queryForObject("SELECT line_code FROM sales_order WHERE id = ?",
                String.class, foreignOrder)).isEqualTo("IT-RDY-B");
    }

    private void createLine(String code, String name) {
        jdbcTemplate.update("""
                INSERT INTO production_line (code, name, short_name, color, active)
                VALUES (?, ?, ?, '#abcdef', 1)
                """, code, name, code);
    }

    private long createOrder(String lineCode, String productionNo) {
        LocalDateTime now = LocalDateTime.now();
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO sales_order
                        (customer_order_no, production_no, product_name, qty, due_at,
                         order_date, ready_at, route_code, line_code, status)
                    VALUES (?, ?, '虚拟齐套产品', 1, ?, ?, ?, 'IT-RDY-ROUTE', ?, 'OPEN')
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, "CUSTOMER-" + productionNo);
            statement.setString(2, productionNo);
            statement.setObject(3, now.plusDays(10));
            statement.setObject(4, now);
            statement.setObject(5, now);
            statement.setString(6, lineCode);
            return statement;
        }, keys);
        long orderId = keys.getKey().longValue();
        jdbcTemplate.update("INSERT INTO order_readiness(order_id) VALUES (?)", orderId);
        return orderId;
    }

    private UserDetails adminWithLineScope(String lineCode) {
        long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'admin'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'LINE' WHERE id = ?", adminId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", adminId);
        jdbcTemplate.update("INSERT INTO user_line_scope(user_id, line_code) VALUES (?, ?)",
                adminId, lineCode);
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername("admin");
    }
}
