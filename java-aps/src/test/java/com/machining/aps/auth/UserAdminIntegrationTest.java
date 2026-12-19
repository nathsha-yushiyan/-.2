package com.machining.aps.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.auth.UserAdminService.CreatePositionRequest;
import com.machining.aps.auth.UserAdminService.CreateUserRequest;
import com.machining.aps.auth.UserAdminService.OverrideRequest;
import com.machining.aps.auth.UserAdminService.ResetPasswordRequest;
import com.machining.aps.auth.UserAdminService.UpdateUserRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static com.machining.aps.support.TestRequests.post;
import static com.machining.aps.support.TestRequests.put;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "admin", userDetailsServiceBeanName = "appUserDetailsService")
class UserAdminIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AppUserMapper userMapper;

    @Autowired
    private RbacService rbacService;

    @Test
    void adminCreatesBoundOperatorUpdatesAndResetsPassword() throws Exception {
        String username = "op_" + UUID.randomUUID().toString().substring(0, 8);
        CreateUserRequest create = new CreateUserRequest(username, "虚拟操作员 B",
                "OPERATOR", "P02", "Initial@123");

        var createdResult = mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(create)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.personCode").value("P02"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();
        long userId = objectMapper.readTree(createdResult.getResponse().getContentAsByteArray())
                .get("id").asLong();

        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.username == '" + username + "')].id").isNotEmpty());

        UpdateUserRequest update = new UpdateUserRequest("虚拟操作员 B2",
                "OPERATOR", "P03", false);
        mockMvc.perform(put("/api/admin/users/{id}", userId)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("虚拟操作员 B2"))
                .andExpect(jsonPath("$.personCode").value("P03"))
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post("/api/admin/users/{id}/reset-password", userId)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new ResetPasswordRequest("Reset@123456"))))
                .andExpect(status().isOk());

        String hash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM app_user WHERE id = ?", String.class, userId);
        assertThat(passwordEncoder.matches("Reset@123456", hash)).isTrue();

        String detail = jdbcTemplate.queryForObject("""
                SELECT detail_json FROM audit_log
                WHERE action = 'USER_CREATED' AND entity_id = CAST(? AS CHAR) COLLATE utf8mb4_unicode_ci
                """, String.class, userId);
        assertThat(detail).doesNotContain("Initial@123").doesNotContain("password");
    }

    @Test
    void baseAccountInsertsUseRoleSafeDataScopeDefaults() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String planner = "scope_planner_" + suffix;
        String operator = "scope_operator_" + suffix;
        String trialPlanner = "scope_trial_planner_" + suffix;
        String trialOperator = "scope_trial_operator_" + suffix;

        userMapper.insert(planner, "unused", "虚拟计划员", "PLANNER", null);
        userMapper.insert(operator, "unused", "虚拟操作员", "OPERATOR", "P01");
        userMapper.insertWithFlag(trialPlanner, "unused", "虚拟体验计划员",
                "PLANNER", null, true);
        userMapper.insertWithFlag(trialOperator, "unused", "虚拟体验操作员",
                "OPERATOR", "P01", true);

        assertThat(jdbcTemplate.queryForObject("SELECT data_scope FROM app_user WHERE username = ?",
                String.class, planner)).isEqualTo("ALL");
        assertThat(jdbcTemplate.queryForObject("SELECT data_scope FROM app_user WHERE username = ?",
                String.class, operator)).isEqualTo("SELF");
        assertThat(jdbcTemplate.queryForObject("SELECT data_scope FROM app_user WHERE username = ?",
                String.class, trialPlanner)).isEqualTo("ALL");
        assertThat(jdbcTemplate.queryForObject("SELECT data_scope FROM app_user WHERE username = ?",
                String.class, trialOperator)).isEqualTo("SELF");
    }

    @Test
    void operatorMustBeBoundAndUsernameMustBeUnique() throws Exception {
        CreateUserRequest unbound = new CreateUserRequest("op_unbound", "未绑定操作员",
                "OPERATOR", null, "Initial@123");
        mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(unbound)))
                .andExpect(status().isBadRequest());

        CreateUserRequest first = new CreateUserRequest("duplicate_user", "虚拟计划员",
                "PLANNER", null, "Initial@123");
        mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(first)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(first)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_EXISTS"));
    }

    @Test
    void adminCannotRemoveOwnAdminRoleOrDisableSelf() throws Exception {
        long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'admin'", Long.class);
        UpdateUserRequest demote = new UpdateUserRequest("管理员", "PLANNER", null, true);
        mockMvc.perform(put("/api/admin/users/{id}", adminId)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(demote)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SELF_LOCKOUT"));
    }

    @Test
    void positionsAndPersonalOverridesCombineWithDenyTakingPriority() throws Exception {
        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        UpdateUserRequest request = new UpdateUserRequest("计划员", "PLANNER", null, true,
                List.of("PRODUCTION_VP"), "ALL", List.of(),
                List.of(new OverrideRequest("plan:approve", "DENY"),
                        new OverrideRequest("quality:inspect", "ALLOW")));

        mockMvc.perform(put("/api/admin/users/{id}", plannerId)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions[?(@ == 'PRODUCTION_VP')]").isNotEmpty())
                .andExpect(jsonPath("$.overrides[?(@.permission == 'plan:approve' && @.effect == 'DENY')]").isNotEmpty());

        RbacService.PermissionState state = rbacService.load(userMapper.findById(plannerId));
        assertThat(state.positions()).contains("PRODUCTION_VP");
        assertThat(state.permissions()).doesNotContain("plan:approve");
        assertThat(state.permissions()).contains("quality:inspect", "schedule:view");
    }

    @Test
    void cannotRemoveLastActiveAdminManagerWithPersonalDeny() throws Exception {
        long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'admin'", Long.class);
        UpdateUserRequest request = new UpdateUserRequest("系统管理员", "ADMIN", null, true,
                null, "ALL", null,
                List.of(new OverrideRequest("user:manage", "DENY")));

        mockMvc.perform(put("/api/admin/users/{id}", adminId)
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_ADMIN"));
    }

    @Test
    void createsCustomPositionAndLoadsAuthorizationOptions() throws Exception {
        String code = "CUSTOM_APPROVER_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        CreatePositionRequest request = new CreatePositionRequest(code, "虚拟审批岗",
                "仅用于集成测试", List.of("plan:approve", "order:view"));

        mockMvc.perform(post("/api/admin/rbac/positions")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.permissions.length()").value(2));

        mockMvc.perform(get("/api/admin/rbac/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines").isArray())
                .andExpect(jsonPath("$.people").isArray());
    }

    @Test
    @WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
    void plannerCannotManageUsers() throws Exception {
        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isForbidden());
    }

    @Test
    void accountTemplatesAreListedWithBaseRolePositionsAndDenies() throws Exception {
        mockMvc.perform(get("/api/admin/rbac/account-templates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'TPL_VP')].baseRole").value(
                        org.hamcrest.Matchers.hasItem("PLANNER")))
                .andExpect(jsonPath("$[?(@.code == 'TPL_INSPECTOR')].baseRole").value(
                        org.hamcrest.Matchers.hasItem("OPERATOR")))
                .andExpect(jsonPath("$[?(@.code == 'TPL_TECH')].overrides[?(@.permission == 'process:edit')]")
                        .doesNotExist());
    }

    @Test
    void createsVpAccountFromTemplateInheritingPlannerButLosingProcessEdit() throws Exception {
        String username = "vp_" + UUID.randomUUID().toString().substring(0, 8);
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("templateCode", "TPL_VP");
        body.put("username", username);
        body.put("displayName", "虚拟生产副总");
        body.put("password", "Initial@123");

        mockMvc.perform(post("/api/admin/users/from-template")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("PLANNER"))
                .andExpect(jsonPath("$.dataScope").value("ALL"))
                .andExpect(jsonPath("$.positions[?(@ == 'PRODUCTION_VP')]").isNotEmpty());

        AppUser created = userMapper.findByUsername(username);
        RbacService.PermissionState state = rbacService.load(created);
        // 继承计划员的排产/订单能力，叠加副总的审批权
        assertThat(state.permissions()).contains("plan:approve", "urgent:decide",
                "schedule:edit", "order:edit");
        // 个人 DENY 收窄：不代替技术部维护工艺与主数据
        assertThat(state.permissions()).doesNotContain("process:edit", "master:edit");
    }

    @Test
    void inspectorTemplateCreatesOperatorWithAllScopeButNoDispositionPower() throws Exception {
        String username = "qc_" + UUID.randomUUID().toString().substring(0, 8);
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("templateCode", "TPL_INSPECTOR");
        body.put("username", username);
        body.put("displayName", "虚拟检验员");
        body.put("password", "Initial@123");

        mockMvc.perform(post("/api/admin/users/from-template")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("OPERATOR"))
                .andExpect(jsonPath("$.dataScope").value("ALL"))
                .andExpect(jsonPath("$.positions[?(@ == 'QUALITY_INSPECTOR')]").isNotEmpty());

        AppUser created = userMapper.findByUsername(username);
        RbacService.PermissionState state = rbacService.load(created);
        assertThat(state.permissions()).contains("quality:inspect", "quality:attachment");
        // 不合格品处置权不默认授予检验岗
        assertThat(state.permissions()).doesNotContain("quality:disposition", "rework:manage");
        // 职能账号未绑人员，不能以本人身份报工
        assertThat(created.personCode()).isNull();
    }

    @Test
    void unknownAccountTemplateIsRejected() throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("templateCode", "TPL_DOES_NOT_EXIST");
        body.put("username", "ghost_user");
        body.put("displayName", "幽灵账号");
        body.put("password", "Initial@123");

        mockMvc.perform(post("/api/admin/users/from-template")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(body)))
                .andExpect(status().isNotFound());
    }

    @Test
    void plainOperatorStillCannotTakeAllScopeOrSkipPersonBinding() throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("templateCode", "TPL_INSPECTOR");
        body.put("username", "qc_override_" + UUID.randomUUID().toString().substring(0, 8));
        body.put("displayName", "伪装检验员");
        body.put("password", "Initial@123");
        body.put("lineScopes", List.of());
        // 正常模板建号可行，验证手工裸 OPERATOR 规则仍然成立
        CreateUserRequest bare = new CreateUserRequest(
                "bare_op_" + UUID.randomUUID().toString().substring(0, 8),
                "裸操作员", "OPERATOR", null, "Initial@123",
                List.of(), "ALL", List.of(), List.of());
        mockMvc.perform(post("/api/admin/users")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(bare)))
                .andExpect(status().isBadRequest());
    }
}
