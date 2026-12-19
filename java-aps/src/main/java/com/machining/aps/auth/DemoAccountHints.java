package com.machining.aps.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 登录页仅在显式开启演示/体验账号时展示初始密码。
 * 不校验密码是否仍是当前密码，因此响应字段和页面文案都必须明确“初始密码，如未修改”。
 */
@Component
public class DemoAccountHints {
    private final AppUserMapper userMapper;
    private final boolean seedDemoUsers;
    private final boolean seedTrial;
    private final String adminPassword;
    private final String plannerPassword;
    private final String operatorPassword;
    private final String trialPassword;

    public DemoAccountHints(
            AppUserMapper userMapper,
            @Value("${app.seed-demo-users:false}") boolean seedDemoUsers,
            @Value("${app.seed-trial:false}") boolean seedTrial,
            @Value("${app.demo-users.admin-password:Admin@123456}") String adminPassword,
            @Value("${app.demo-users.planner-password:Planner@123456}") String plannerPassword,
            @Value("${app.demo-users.operator-password:Operator@123456}") String operatorPassword,
            @Value("${app.trial-users.password:Aps@trial123}") String trialPassword) {
        this.userMapper = userMapper;
        this.seedDemoUsers = seedDemoUsers;
        this.seedTrial = seedTrial;
        this.adminPassword = adminPassword;
        this.plannerPassword = plannerPassword;
        this.operatorPassword = operatorPassword;
        this.trialPassword = trialPassword;
    }

    public DemoAccountsView view() {
        if (!seedDemoUsers && !seedTrial) {
            return new DemoAccountsView(false, "", List.of());
        }

        List<Candidate> candidates = new ArrayList<>();
        if (seedDemoUsers) {
            candidates.add(new Candidate("admin", "系统管理员", adminPassword, false));
            candidates.add(new Candidate("planner", "计划员", plannerPassword, false));
            candidates.add(new Candidate("operator", "操作员", operatorPassword, false));
        }
        if (seedTrial) {
            candidates.add(new Candidate("trial-admin", "体验管理员", trialPassword, true));
            candidates.add(new Candidate("trial-planner", "体验计划员", trialPassword, true));
            candidates.add(new Candidate("trial-operator", "体验操作员", trialPassword, true));
            candidates.add(new Candidate("trial-inspector", "体验质检", trialPassword, true));
        }

        List<DemoAccountView> accounts = candidates.stream()
                .map(this::existingActiveAccount)
                .filter(java.util.Objects::nonNull)
                .toList();
        String notice = "当前为已明确开启的隔离演示/体验环境。下列密码仅为账号创建时的初始密码，"
                + "如已修改请使用新密码；体验账号首次登录需要修改密码。请勿用于真实业务或公网环境。";
        return new DemoAccountsView(true, notice, accounts);
    }

    private DemoAccountView existingActiveAccount(Candidate candidate) {
        AppUser user = userMapper.findByUsername(candidate.username());
        if (user == null || !user.active()) {
            return null;
        }
        String displayName = user.displayName() == null || user.displayName().isBlank()
                ? candidate.displayName() : user.displayName();
        return new DemoAccountView(user.username(), displayName, candidate.initialPassword(),
                candidate.trial(), user.mustChangePassword());
    }

    private record Candidate(String username, String displayName,
                             String initialPassword, boolean trial) {
    }

    public record DemoAccountsView(boolean enabled, String notice,
                                   List<DemoAccountView> accounts) {
    }

    public record DemoAccountView(String username, String displayName,
                                  String initialPassword, boolean trial,
                                  boolean mustChangePassword) {
    }
}
