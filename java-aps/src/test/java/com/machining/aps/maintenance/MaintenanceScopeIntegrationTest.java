package com.machining.aps.maintenance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.maintenance.MaintenanceDtos.PlanRequest;
import com.machining.aps.maintenance.MaintenanceDtos.PlanView;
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
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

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
@WithUserDetails(value = "admin", userDetailsServiceBeanName = "appUserDetailsService")
class MaintenanceScopeIntegrationTest {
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
    void cannotMoveAnotherLinesPlanToAnAccessibleEquipment() throws Exception {
        PlanRequest create = new PlanRequest("M09", "IT-跨线保养", 1, 1, 60,
                LocalDateTime.now().plusDays(7), null, true);
        String response = mockMvc.perform(post("/api/maintenance/plans")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(create)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.equipmentCode").value("M09"))
                .andReturn().getResponse().getContentAsString();
        long planId = objectMapper.readValue(response, PlanView.class).id();

        UserDetails flexPlanner = plannerWithLineScope("flex");
        PlanRequest moveToFlex = new PlanRequest("M02", "IT-跨线保养", 1, 1, 60,
                LocalDateTime.now().plusDays(7), null, true);
        mockMvc.perform(put("/api/maintenance/plans/{id}", planId)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(moveToFlex)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EQUIPMENT_LINE_SCOPE_DENIED"));

        org.assertj.core.api.Assertions.assertThat(jdbcTemplate.queryForObject(
                "SELECT equipment_code FROM maintenance_plan WHERE id = ?",
                String.class, planId)).isEqualTo("M09");

        mockMvc.perform(get("/api/maintenance/plans").with(user(flexPlanner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + planId + ")]").isEmpty());
    }

    private UserDetails plannerWithLineScope(String lineCode) {
        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'admin'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'LINE' WHERE id = ?", plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);
        jdbcTemplate.update("INSERT INTO user_line_scope(user_id, line_code) VALUES (?, ?)",
                plannerId, lineCode);
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername("admin");
    }
}
