package com.machining.aps.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.seed-demo-users=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class DemoAccountHintsDisabledIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Test
    @WithAnonymousUser
    void disabledDemoSeedsReturnNoAccountHintsEvenWhenUsersAlreadyExist() throws Exception {
        mockMvc.perform(get("/api/auth/demo-accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.accounts").isEmpty())
                .andExpect(jsonPath("$.notice").value(""));
    }
}
