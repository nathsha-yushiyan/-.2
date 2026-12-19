package com.machining.aps.auth;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DemoAccountHintsTest {
    private static final String ADMIN_PASSWORD = "Admin@123456";
    private static final String PLANNER_PASSWORD = "Planner@123456";
    private static final String OPERATOR_PASSWORD = "Operator@123456";
    private static final String TRIAL_PASSWORD = "Aps@trial123";

    private final AppUserMapper userMapper = mock(AppUserMapper.class);

    @Test
    void disabledConfigurationReturnsNoAccountsAndDoesNotQueryUsers() {
        DemoAccountHints hints = hints(false, false);

        DemoAccountHints.DemoAccountsView view = hints.view();

        assertThat(view.enabled()).isFalse();
        assertThat(view.accounts()).isEmpty();
        verifyNoInteractions(userMapper);
    }

    @Test
    void demoHintsIncludeOnlyExistingActiveAccountsAndMarkInitialPassword() {
        when(userMapper.findByUsername("planner"))
                .thenReturn(user("planner", true, false));
        when(userMapper.findByUsername("operator"))
                .thenReturn(user("operator", false, true));

        DemoAccountHints.DemoAccountsView view = hints(true, false).view();

        assertThat(view.enabled()).isTrue();
        assertThat(view.accounts()).hasSize(1);
        DemoAccountHints.DemoAccountView planner = view.accounts().getFirst();
        assertThat(planner.username()).isEqualTo("planner");
        assertThat(planner.initialPassword()).isEqualTo(PLANNER_PASSWORD);
        assertThat(planner.mustChangePassword()).isFalse();
        assertThat(view.notice()).contains("初始密码", "如已修改");
    }

    @Test
    void trialHintsUseConfiguredTrialPasswordAndCurrentForceChangeFlag() {
        when(userMapper.findByUsername("trial-inspector"))
                .thenReturn(user("trial-inspector", true, true));

        DemoAccountHints.DemoAccountsView view = hints(false, true).view();

        assertThat(view.accounts()).hasSize(1);
        DemoAccountHints.DemoAccountView inspector = view.accounts().getFirst();
        assertThat(inspector.username()).isEqualTo("trial-inspector");
        assertThat(inspector.initialPassword()).isEqualTo(TRIAL_PASSWORD);
        assertThat(inspector.trial()).isTrue();
        assertThat(inspector.mustChangePassword()).isTrue();
    }

    private DemoAccountHints hints(boolean seedDemoUsers, boolean seedTrial) {
        return new DemoAccountHints(userMapper, seedDemoUsers, seedTrial,
                ADMIN_PASSWORD, PLANNER_PASSWORD, OPERATOR_PASSWORD, TRIAL_PASSWORD);
    }

    private static AppUser user(String username, boolean active, boolean mustChangePassword) {
        return new AppUser(1L, username, "unused-hash", username, "PLANNER", null,
                active, mustChangePassword, LocalDateTime.now(), LocalDateTime.now());
    }
}
