package com.machining.aps.board;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class BoardSignatureScopeIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserDetailsService userDetailsService;

    @Test
    void signaturesAreFilteredByLineAndEmptyGrantsFailClosed() throws Exception {
        jdbcTemplate.update("INSERT INTO production_line (code, name, short_name, color, active) "
                + "VALUES ('IT-BOARD-A', '虚拟看板 A 线', 'A', '#aaa', 1)");
        jdbcTemplate.update("INSERT INTO production_line (code, name, short_name, color, active) "
                + "VALUES ('IT-BOARD-B', '虚拟看板 B 线', 'B', '#bbb', 1)");
        long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'admin'", Long.class);
        long runId = createPublishedRun(adminId);
        insertSignature(runId, "IT-BOARD-A", adminId);
        insertSignature(runId, "IT-BOARD-B", adminId);
        insertSignature(runId, null, adminId);

        createSupervisor("it_board_a", "IT-BOARD-A");
        createSupervisor("it_board_empty", null);

        mockMvc.perform(get("/api/board").param("mode", "TODAY")
                        .with(user(principal("it_board_a"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(1))
                .andExpect(jsonPath("$.lines[0].code").value("IT-BOARD-A"))
                .andExpect(jsonPath("$.signatures.length()").value(1))
                .andExpect(jsonPath("$.signatures[0].lineCode").value("IT-BOARD-A"))
                .andExpect(jsonPath("$.signatures[0].actedByName").isNotEmpty())
                .andExpect(jsonPath("$.signatures[0].actedAt").isNotEmpty());

        mockMvc.perform(get("/api/board").param("mode", "TODAY")
                        .with(user(principal("it_board_a")))
                        .param("lineCode", "IT-BOARD-B"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/board").param("mode", "TODAY")
                        .with(user(principal("it_board_empty"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(0))
                .andExpect(jsonPath("$.tasks.length()").value(0))
                .andExpect(jsonPath("$.signatures.length()").value(0));

        mockMvc.perform(get("/api/board").param("mode", "TODAY")
                        .with(user(principal("admin"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signatures.length()").value(3));
    }

    private long createPublishedRun(long adminId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO schedule_run
                        (trigger_type, status, flow_status, published_at, created_by)
                    VALUES ('MANUAL', 'PUBLISHED', 'PUBLISHED', '2099-01-01 00:00:00', ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, adminId);
            return statement;
        }, keys);
        return keys.getKey().longValue();
    }

    private void insertSignature(long runId, String lineCode, long actorId) {
        jdbcTemplate.update("""
                INSERT INTO plan_approval
                    (run_id, node, status, line_code, acted_by, requested_at, acted_at)
                VALUES (?, 'SIGN', 'SIGNED', ?, ?, NOW(3), NOW(3))
                """, runId, lineCode, actorId);
    }

    private void createSupervisor(String username, String lineCode) {
        jdbcTemplate.update("""
                INSERT INTO app_user (username, password_hash, display_name, role, data_scope, active)
                VALUES (?, 'NOT_USED_BY_MOCK_LOGIN', ?, 'OPERATOR', 'LINE', 1)
                """, username, username);
        long userId = jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = ?",
                Long.class, username);
        jdbcTemplate.update("""
                INSERT INTO user_position (user_id, position_code)
                VALUES (?, 'WORKSHOP_SUPERVISOR')
                """, userId);
        if (lineCode != null) {
            jdbcTemplate.update("INSERT INTO user_line_scope (user_id, line_code) VALUES (?, ?)",
                    userId, lineCode);
        }
    }

    private UserDetails principal(String username) {
        return userDetailsService.loadUserByUsername(username);
    }
}
