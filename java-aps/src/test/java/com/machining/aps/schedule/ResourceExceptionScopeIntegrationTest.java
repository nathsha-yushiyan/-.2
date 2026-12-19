package com.machining.aps.schedule;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.schedule.ResourceDtos.DowntimeRequest;
import com.machining.aps.schedule.ResourceDtos.DowntimeView;
import com.machining.aps.schedule.ResourceDtos.LeaveRequest;
import com.machining.aps.schedule.ResourceDtos.LeaveView;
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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static com.machining.aps.support.TestRequests.post;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ResourceExceptionScopeIntegrationTest {
    private static final TypeReference<List<DowntimeView>> DOWNTIME_LIST = new TypeReference<>() {};
    private static final TypeReference<List<LeaveView>> LEAVE_LIST = new TypeReference<>() {};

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
    void downtimeListCreateAndReleaseUseEquipmentLineRelations() throws Exception {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = start.plusHours(2);
        DowntimeView outside = createDowntime("M09", "IT-DT-OUTSIDE", start, end);
        DowntimeView inside = createDowntime("M02", "IT-DT-INSIDE", start, end);

        UserDetails flexPlanner = plannerWithScope("LINE", null, "flex");
        List<DowntimeView> visible = listDowntime(flexPlanner);
        assertThat(visible).anyMatch(row -> row.id() == inside.id());
        assertThat(visible).noneMatch(row -> row.id() == outside.id());

        mockMvc.perform(post("/api/resources/downtime")
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(bytes(new DowntimeRequest("M09", start, end,
                                "IT-DT-DENIED", "failure"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EQUIPMENT_LINE_SCOPE_DENIED"));
        assertThat(countDowntimeReason("IT-DT-DENIED")).isZero();

        mockMvc.perform(post("/api/resources/downtime/{id}/release", outside.id())
                        .with(user(flexPlanner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EQUIPMENT_LINE_SCOPE_DENIED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT cancelled FROM equipment_downtime WHERE id = ?",
                Boolean.class, outside.id())).isFalse();

        mockMvc.perform(post("/api/resources/downtime/{id}/release", inside.id())
                        .with(user(flexPlanner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelled").value(true));
    }

    @Test
    void leaveUsesQualificationAndGroupLinesButLineScopeDoesNotImplySelf() throws Exception {
        jdbcTemplate.update("INSERT INTO person(code, name, skill_level, active) " +
                "VALUES ('ITP9', 'IT无范围人员', '初级', 1)");
        LeaveView turnOnly = createLeave("P06", "IT-LEAVE-P06");
        LeaveView flexPerson = createLeave("P01", "IT-LEAVE-P01");
        LeaveView unmapped = createLeave("ITP9", "IT-LEAVE-UNMAPPED");

        UserDetails flexLinePlanner = plannerWithScope("LINE", "P06", "flex");
        List<LeaveView> visible = listLeave(flexLinePlanner);
        assertThat(visible).anyMatch(row -> row.id() == flexPerson.id());
        assertThat(visible).noneMatch(row -> row.id() == turnOnly.id());
        assertThat(visible).noneMatch(row -> row.id() == unmapped.id());

        mockMvc.perform(post("/api/resources/leave")
                        .with(user(flexLinePlanner))
                        .contentType(APPLICATION_JSON)
                        .content(bytes(new LeaveRequest("P06",
                                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(2),
                                "IT-LEAVE-DENIED"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERSON_LINE_SCOPE_DENIED"));
        mockMvc.perform(post("/api/resources/leave/{id}/release", turnOnly.id())
                        .with(user(flexLinePlanner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERSON_LINE_SCOPE_DENIED"));

        jdbcTemplate.update("INSERT INTO work_group(code, name, line_code, active) " +
                "VALUES ('ITG1', 'IT产线班组', 'flex', 1)");
        jdbcTemplate.update("UPDATE person SET group_code = 'ITG1' WHERE code = 'P06'");
        sqlSessionTemplate.clearCache();

        visible = listLeave(flexLinePlanner);
        assertThat(visible).anyMatch(row -> row.id() == turnOnly.id());
        mockMvc.perform(post("/api/resources/leave/{id}/release", turnOnly.id())
                        .with(user(flexLinePlanner)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/resources/leave")
                        .with(user(flexLinePlanner))
                        .contentType(APPLICATION_JSON)
                        .content(bytes(new LeaveRequest("ITP9",
                                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(2),
                                "IT-LEAVE-UNMAPPED-DENIED"))))
                .andExpect(status().isForbidden());
        assertThat(countLeaveReason("IT-LEAVE-UNMAPPED-DENIED")).isZero();
    }

    @Test
    void selfSeesOnlyOwnLeaveAndLineSelfAddsOwnRecordToLineVisibility() throws Exception {
        LeaveView own = createLeave("P06", "IT-LEAVE-OWN");
        LeaveView other = createLeave("P01", "IT-LEAVE-OTHER");

        UserDetails selfPlanner = plannerWithScope("SELF", "P06");
        List<LeaveView> visible = listLeave(selfPlanner);
        assertThat(visible).anyMatch(row -> row.id() == own.id());
        assertThat(visible).noneMatch(row -> row.id() == other.id());

        mockMvc.perform(post("/api/resources/leave/{id}/release", other.id())
                        .with(user(selfPlanner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERSON_LINE_SCOPE_DENIED"));
        mockMvc.perform(post("/api/resources/leave")
                        .with(user(selfPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(bytes(new LeaveRequest("P01",
                                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(2),
                                "IT-LEAVE-SELF-DENIED"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/resources/leave/{id}/release", own.id())
                        .with(user(selfPlanner)))
                .andExpect(status().isOk());

        UserDetails lineSelfPlanner = plannerWithScope("LINE_SELF", "P06", "flex");
        visible = listLeave(lineSelfPlanner);
        assertThat(visible).anyMatch(row -> row.id() == other.id());
        assertThat(visible).anyMatch(row -> row.id() == own.id());
        mockMvc.perform(post("/api/resources/leave")
                        .with(user(lineSelfPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(bytes(new LeaveRequest("P06",
                                LocalDateTime.now().plusDays(3), LocalDateTime.now().plusDays(4),
                                "IT-LEAVE-LINE-SELF-OWN"))))
                .andExpect(status().isCreated());
    }

    private DowntimeView createDowntime(String equipmentCode, String reason,
                                         LocalDateTime start, LocalDateTime end) throws Exception {
        String response = mockMvc.perform(post("/api/resources/downtime")
                        .contentType(APPLICATION_JSON)
                        .content(bytes(new DowntimeRequest(equipmentCode, start, end,
                                reason, "failure"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readValue(response, DowntimeView.class);
    }

    private LeaveView createLeave(String personCode, String reason) throws Exception {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        String response = mockMvc.perform(post("/api/resources/leave")
                        .contentType(APPLICATION_JSON)
                        .content(bytes(new LeaveRequest(personCode, start, start.plusDays(1), reason))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readValue(response, LeaveView.class);
    }

    private List<DowntimeView> listDowntime(UserDetails principal) throws Exception {
        String response = mockMvc.perform(get("/api/resources/downtime").with(user(principal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readValue(response, DOWNTIME_LIST);
    }

    private List<LeaveView> listLeave(UserDetails principal) throws Exception {
        String response = mockMvc.perform(get("/api/resources/leave").with(user(principal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readValue(response, LEAVE_LIST);
    }

    private byte[] bytes(Object request) throws Exception {
        return objectMapper.writeValueAsBytes(request);
    }

    private int countDowntimeReason(String reason) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM equipment_downtime WHERE reason = ?", Integer.class, reason);
    }

    private int countLeaveReason(String reason) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM person_leave WHERE reason = ?", Integer.class, reason);
    }

    private UserDetails plannerWithScope(String dataScope, String personCode, String... lineCodes) {
        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = ?, person_code = ? WHERE id = ?",
                dataScope, personCode, plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);
        for (String lineCode : lineCodes) {
            jdbcTemplate.update("INSERT INTO user_line_scope(user_id, line_code) VALUES (?, ?)",
                    plannerId, lineCode);
        }
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername("planner");
    }
}
