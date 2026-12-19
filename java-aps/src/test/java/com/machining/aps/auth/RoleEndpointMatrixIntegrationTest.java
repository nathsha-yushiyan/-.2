package com.machining.aps.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 角色 × 端点授权矩阵。
 *
 * <p>安全规则收敛（架构优化 #2）后，路径层只做粗粒度的“是否登录”，
 * 细粒度权限全部由控制器上的 @PreAuthorize 表达。本测试用一张矩阵把
 * ADMIN / PLANNER / OPERATOR 三类内建角色对代表性 GET 端点的预期状态码
 * 固化下来：以后调整任何一个控制器注解，矩阵会立刻暴露越权或缺权，
 * 不必再靠人工逐页点击验证。
 *
 * <p>矩阵预期来源于 V8__rbac_workflow_readiness.sql 的角色授权种子：
 * <ul>
 *   <li>ADMIN 拥有全部权限；</li>
 *   <li>PLANNER 拥有生产域绝大多数查看/维护权限，但不能管用户、看审计、改设置；</li>
 *   <li>OPERATOR 只有报工域（report:view/report:create）。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class RoleEndpointMatrixIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AppUserDetailsService userDetailsService;

    private record EndpointExpectation(String path, int admin, int planner, int operator, String note) {
        EndpointExpectation(String path, HttpStatus admin, HttpStatus planner, HttpStatus operator) {
            this(path, admin.value(), planner.value(), operator.value(), "");
        }

        EndpointExpectation(String path, HttpStatus admin, HttpStatus planner, HttpStatus operator, String note) {
            this(path, admin.value(), planner.value(), operator.value(), note);
        }
    }

    private static final List<EndpointExpectation> MATRIX = List.of(
            // 订单域：PLANNER 可看可维护，OPERATOR 无 order:view。
            new EndpointExpectation("/api/orders", HttpStatus.OK, HttpStatus.OK, HttpStatus.FORBIDDEN),
            // 排产域：同订单域。
            new EndpointExpectation("/api/schedule/runs", HttpStatus.OK, HttpStatus.OK, HttpStatus.FORBIDDEN),
            // 主数据目录：master:view 才可见。
            new EndpointExpectation("/api/master/lines", HttpStatus.OK, HttpStatus.OK, HttpStatus.FORBIDDEN),
            new EndpointExpectation("/api/master/routes", HttpStatus.OK, HttpStatus.OK, HttpStatus.FORBIDDEN),
            // 启用中的资源/换型规则是排产参考数据，任何登录账号可读；
            // includeInactive=true 需要 master:edit。
            new EndpointExpectation("/api/master/resources", HttpStatus.OK, HttpStatus.OK, HttpStatus.OK),
            new EndpointExpectation("/api/master/resources?includeInactive=true",
                    HttpStatus.OK, HttpStatus.OK, HttpStatus.FORBIDDEN,
                    "停用数据可见性需要 master:edit"),
            new EndpointExpectation("/api/master/changeover-rules", HttpStatus.OK, HttpStatus.OK, HttpStatus.OK),
            // 异常/停工期：exception:view（车间主管岗包也含此权限，见 V8 position_package）。
            new EndpointExpectation("/api/resources/downtime",
                    HttpStatus.OK, HttpStatus.OK, HttpStatus.FORBIDDEN),
            // 报工域：OPERATOR 唯一被授权的生产域。
            new EndpointExpectation("/api/reports/operations", HttpStatus.OK, HttpStatus.OK, HttpStatus.OK),
            // 质量域：PLANNER 仅可查看，OPERATOR 无权限。
            new EndpointExpectation("/api/quality/inspections",
                    HttpStatus.OK, HttpStatus.OK, HttpStatus.FORBIDDEN),
            // 审计：仅 ROLE_ADMIN。
            new EndpointExpectation("/api/audit", HttpStatus.OK, HttpStatus.FORBIDDEN, HttpStatus.FORBIDDEN),
            // 用户管理：仅 user:manage。
            new EndpointExpectation("/api/admin/users",
                    HttpStatus.OK, HttpStatus.FORBIDDEN, HttpStatus.FORBIDDEN),
            // 系统设置：仅 settings:manage；公开设置任何登录账号可读。
            new EndpointExpectation("/api/settings", HttpStatus.OK, HttpStatus.FORBIDDEN, HttpStatus.FORBIDDEN),
            new EndpointExpectation("/api/settings/public", HttpStatus.OK, HttpStatus.OK, HttpStatus.OK)
    );

    @Test
    void adminPlannerOperatorMatrix() throws Exception {
        for (EndpointExpectation expectation : MATRIX) {
            assertStatus("admin", expectation.path(), expectation.admin());
            assertStatus("planner", expectation.path(), expectation.planner());
            assertStatus("operator", expectation.path(), expectation.operator());
        }
    }

    @Test
    void schedulePublishPermissionAloneCanOpenPlanApprovalPage() throws Exception {
        mockMvc.perform(get("/approvals.html")
                        .with(user("publish-only").authorities(
                                new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                        "PERM_schedule:publish"))))
                .andExpect(result -> assertThat(result.getResponse().getStatus())
                        .as("schedule:publish alone may open the plan approval page")
                        .isEqualTo(HttpStatus.OK.value()));
    }

    @Test
    @WithAnonymousUser
    void everyMatrixEndpointRejectsAnonymousWith401() throws Exception {
        // 路径层的粗粒度底线：未登录访问任何业务 API 一律 401，
        // 与具体端点的细粒度权限无关。
        for (EndpointExpectation expectation : MATRIX) {
            String pathWithoutQuery = expectation.path().split("\\?", 2)[0];
            mockMvc.perform(get(pathWithoutQuery))
                    .andExpect(result -> assertThat(result.getResponse().getStatus())
                            .as("anonymous GET %s", expectation.path())
                            .isEqualTo(HttpStatus.UNAUTHORIZED.value()));
        }
    }

    private void assertStatus(String username, String pathWithQuery, int expected) throws Exception {
        String[] parts = pathWithQuery.split("\\?", 2);
        MockHttpServletRequestBuilder request = get(parts[0]);
        if (parts.length == 2) {
            for (String pair : parts[1].split("&")) {
                String[] kv = pair.split("=", 2);
                request.param(kv[0], kv.length > 1 ? kv[1] : "");
            }
        }
        mockMvc.perform(request.with(user(userDetailsService.loadUserByUsername(username))))
                .andExpect(result -> assertThat(result.getResponse().getStatus())
                        .as("%s GET %s", username, pathWithQuery)
                        .isEqualTo(expected));
    }
}
