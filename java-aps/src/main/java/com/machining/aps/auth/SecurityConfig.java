package com.machining.aps.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.common.GlobalExceptionHandler.ApiError;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

import java.util.Map;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper objectMapper,
                                            AppUserMapper userMapper, RbacService rbacService) throws Exception {
        http
                .addFilterBefore(new RbacRefreshFilter(userMapper, rbacService),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new PasswordChangeGateFilter(objectMapper),
                        RbacRefreshFilter.class)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/login.html", "/login.js", "/login.css", "/styles.css",
                                "/readability.css", "/common.js", "/schedule-common.js", "/schedule.css",
                                "/favicon.ico", "/robots.txt").permitAll()
                        .requestMatchers("/api/auth/login", "/api/auth/csrf", "/api/auth/demo-accounts").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        // 路径层只做粗粒度：API 一律要求登录。
                        // 细粒度权限（查看/维护/停用可见性等）统一由控制器上的
                        // 类级/方法级 @PreAuthorize 表达，避免两套规则漂移。
                        .requestMatchers("/api/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/", "/dashboard.html")
                        .hasAuthority("PERM_dashboard:view")
                        .requestMatchers(HttpMethod.GET, "/gantt.html")
                        .hasAuthority("PERM_schedule:view")
                        .requestMatchers(HttpMethod.GET, "/index.html")
                        .hasAuthority("PERM_order:view")
                        .requestMatchers(HttpMethod.GET, "/routes.html", "/resources.html", "/calendar.html")
                        .hasAuthority("PERM_master:view")
                        .requestMatchers(HttpMethod.GET, "/exceptions.html")
                        .hasAuthority("PERM_exception:view")
                        .requestMatchers(HttpMethod.GET, "/reports.html")
                        .hasAuthority("PERM_report:view")
                        .requestMatchers(HttpMethod.GET, "/batches.html")
                        .hasAuthority("PERM_batch:view")
                        .requestMatchers(HttpMethod.GET, "/deliveries.html")
                        .hasAuthority("PERM_delivery:view")
                        .requestMatchers(HttpMethod.GET, "/quality.html")
                        .hasAuthority("PERM_quality:view")
                        .requestMatchers(HttpMethod.GET, "/outsourcing.html")
                        .hasAuthority("PERM_outsourcing:view")
                        .requestMatchers(HttpMethod.GET, "/approvals.html")
                        .hasAnyAuthority("PERM_plan:submit", "PERM_plan:approve",
                                "PERM_plan:sign", "PERM_schedule:publish")
                        .requestMatchers(HttpMethod.GET, "/workflow.html")
                        .hasAnyAuthority("PERM_order:view", "PERM_order:edit",
                                "PERM_exception:view", "PERM_exception:edit", "PERM_process:edit",
                                "PERM_urgent:decide", "PERM_overtime:approve",
                                "PERM_worktime:approve", "PERM_due:change")
                        .requestMatchers(HttpMethod.GET, "/readiness.html")
                        .hasAuthority("PERM_readiness:view")
                        .requestMatchers(HttpMethod.GET, "/alerts.html")
                        .hasAuthority("PERM_alert:view")
                        .requestMatchers(HttpMethod.GET, "/maintenance.html")
                        .hasAuthority("PERM_maintenance:view")
                        .requestMatchers(HttpMethod.GET, "/kpi.html")
                        .hasAuthority("PERM_kpi:view")
                        .requestMatchers(HttpMethod.GET, "/imports.html")
                        .hasAuthority("PERM_import:manage")
                        .requestMatchers(HttpMethod.GET, "/settings.html")
                        .hasAuthority("PERM_settings:manage")
                        .requestMatchers(HttpMethod.GET, "/users.html")
                        .hasAuthority("PERM_user:manage")
                        .requestMatchers(HttpMethod.GET, "/board.html")
                        .hasAuthority("PERM_board:view")
                        .requestMatchers(HttpMethod.GET, "/trace.html")
                        .hasAuthority("PERM_trace:view")
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> {
                            if (request.getRequestURI().startsWith("/api/")) {
                                writeError(response, objectMapper, HttpServletResponse.SC_UNAUTHORIZED,
                                        "UNAUTHORIZED", "请先登录");
                            } else {
                                response.sendRedirect("/login.html");
                            }
                        })
                        .accessDeniedHandler((request, response, exception) -> {
                            if (request.getRequestURI().startsWith("/api/")) {
                                writeError(response, objectMapper, HttpServletResponse.SC_FORBIDDEN,
                                        "FORBIDDEN", "当前账号没有执行此操作的权限");
                            } else if (request.isUserInRole("ROLE_OPERATOR")) {
                                response.sendRedirect("/reports.html");
                            } else {
                                response.sendError(HttpServletResponse.SC_FORBIDDEN);
                            }
                        }))
                .logout(logout -> logout.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable());
        return http.build();
    }

    private static void writeError(HttpServletResponse response, ObjectMapper objectMapper,
                                   int status, String code, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(),
                new ApiError(code, message, Map.of()));
    }
}
