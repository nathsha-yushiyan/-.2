package com.machining.aps.auth;

import com.machining.aps.audit.AuditService;
import com.machining.aps.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.web.csrf.CsrfToken;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository securityContextRepository;
    private final AppUserMapper userMapper;
    private final AppUserDetailsService userDetailsService;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final DemoAccountHints demoAccountHints;

    public AuthController(AuthenticationManager authenticationManager,
                          SecurityContextRepository securityContextRepository,
                          AppUserMapper userMapper,
                          AppUserDetailsService userDetailsService,
                          PasswordEncoder passwordEncoder,
                          AuditService auditService,
                          DemoAccountHints demoAccountHints) {
        this.authenticationManager = authenticationManager;
        this.securityContextRepository = securityContextRepository;
        this.userMapper = userMapper;
        this.userDetailsService = userDetailsService;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.demoAccountHints = demoAccountHints;
    }

    @GetMapping("/demo-accounts")
    public DemoAccountHints.DemoAccountsView demoAccounts(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("Pragma", "no-cache");
        return demoAccountHints.view();
    }

    @GetMapping("/csrf")
    public CsrfView csrf(CsrfToken token) {
        return new CsrfView(token.getToken(), token.getHeaderName(), token.getParameterName());
    }

    @PostMapping("/login")
    public UserView login(@Valid @RequestBody LoginRequest request,
                          HttpServletRequest servletRequest,
                          HttpServletResponse servletResponse) {
        String username = request.username().trim();
        try {
            Authentication authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(username, request.password()));
            if (servletRequest.getSession(false) != null) {
                servletRequest.changeSessionId();
            }
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            securityContextRepository.saveContext(context, servletRequest, servletResponse);
            AppUserDetails details = (AppUserDetails) authentication.getPrincipal();
            auditService.recordWithActor(details.id(), "LOGIN", "AUTH", details.id(), Map.of());
            return UserView.from(details);
        } catch (AuthenticationException exception) {
            SecurityContextHolder.clearContext();
            auditService.recordLoginFailure(username);
            throw ApiException.unauthorized("BAD_CREDENTIALS", "用户名或密码错误，或账号已停用");
        }
    }

    @GetMapping("/me")
    public UserView me() {
        return UserView.from(currentDetails());
    }

    @PutMapping("/password")
    public Map<String, Boolean> changePassword(@Valid @RequestBody PasswordRequest request) {
        AppUserDetails details = currentDetails();
        AppUser currentUser = userMapper.findById(details.id());
        if (currentUser == null
                || !passwordEncoder.matches(request.currentPassword(), currentUser.passwordHash())) {
            throw ApiException.badRequest("当前密码不正确");
        }
        if (request.newPassword().equals(request.currentPassword())) {
            throw ApiException.badRequest("新密码不能与当前密码相同");
        }
        int changed = userMapper.updatePassword(details.id(),
                passwordEncoder.encode(request.newPassword()));
        if (changed != 1) {
            throw new IllegalStateException("Password update did not affect exactly one user");
        }
        // 改密同时清除 must_change_password；立即重建会话中的用户信息，使强制改密闸门放行。
        AppUserDetails refreshed = (AppUserDetails) userDetailsService.loadUserByUsername(
                currentUser.username());
        UsernamePasswordAuthenticationToken token =
                UsernamePasswordAuthenticationToken.authenticated(refreshed, null,
                        refreshed.getAuthorities());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(token);
        SecurityContextHolder.setContext(context);
        auditService.record("PASSWORD_CHANGED", "USER", details.id(), Map.of());
        return Map.of("changed", true);
    }

    @PostMapping("/logout")
    public Map<String, Boolean> logout(HttpServletRequest request, HttpServletResponse response) {
        CurrentUser.details().ifPresent(details ->
                auditService.recordWithActor(details.id(), "LOGOUT", "AUTH", details.id(), Map.of()));
        SecurityContextHolder.clearContext();
        if (request.getSession(false) != null) {
            request.getSession(false).invalidate();
        }
        return Map.of("loggedOut", true);
    }

    private AppUserDetails currentDetails() {
        return CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
    }

    public record LoginRequest(
            @NotBlank @Size(max = 64) String username,
            @NotBlank @Size(max = 72) String password
    ) {
    }

    public record PasswordRequest(
            @NotBlank @Size(max = 72) String currentPassword,
            @NotBlank @Size(min = 8, max = 72) String newPassword
    ) {
    }

    public record CsrfView(String token, String headerName, String parameterName) {
    }

    public record UserView(long id, String username, String displayName,
                           String role, String personCode, String dataScope,
                           boolean mustChangePassword,
                           List<String> positions, Set<String> lineScopes,
                           Set<String> permissions) {
        static UserView from(AppUserDetails details) {
            AppUser user = details.user();
            return new UserView(user.id(), user.username(), user.displayName(),
                    user.role(), user.personCode(), details.dataScope(),
                    user.mustChangePassword(),
                    details.positionCodes(), details.lineCodes(), details.permissions());
        }
    }
}
