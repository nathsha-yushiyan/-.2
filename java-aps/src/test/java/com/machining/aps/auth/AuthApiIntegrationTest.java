package com.machining.aps.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.http.HttpHeaders;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static com.machining.aps.support.TestRequests.put;
import static com.machining.aps.support.TestRequests.post;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.hasItem;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AuthApiIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @WithAnonymousUser
    void demoAccountHintsArePublicForLoginPageAndNeverCached() throws Exception {
        mockMvc.perform(get("/api/auth/demo-accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.notice").isNotEmpty())
                .andExpect(jsonPath("$.accounts[?(@.username == 'planner')].initialPassword",
                        hasItem("Planner@123456")))
                .andExpect(result -> {
                    String cacheControl = result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL);
                    if (!"no-store".equals(cacheControl)) {
                        throw new AssertionError("Demo account hints must use no-store");
                    }
                    if (result.getResponse().getContentAsString().contains("passwordHash")) {
                        throw new AssertionError("Demo account hints must not expose password hashes");
                    }
                });
    }

    @Test
    @WithAnonymousUser
    void loginReadabilityStylesheetIsPublic() throws Exception {
        mockMvc.perform(get("/readability.css"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    String contentType = result.getResponse().getContentType();
                    if (contentType == null || !contentType.startsWith("text/css")) {
                        throw new AssertionError("readability.css must be served as CSS, actual: " + contentType);
                    }
                    if (!result.getResponse().getContentAsString().contains(".login-page")) {
                        throw new AssertionError("login page readability rules were not served");
                    }
                });
    }

    @Test
    void loginCreatesSessionAndReturnsCurrentUserWithoutPasswordHash() throws Exception {
        var result = mockMvc.perform(post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "username", "planner", "password", "Planner@123456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("planner"))
                .andExpect(jsonPath("$.role").value("PLANNER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();

        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("planner"));
    }

    @Test
    @WithAnonymousUser
    void invalidPasswordGetsUnauthorizedWithGenericMessage() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "username", "planner", "password", "definitely-wrong"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("用户名或密码错误，或账号已停用"));
    }

    @Test
    @WithAnonymousUser
    void loginWithoutCsrfTokenIsRejected() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "username", "planner", "password", "Planner@123456"))))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void passwordChangeAlwaysChecksLatestDatabaseHash() throws Exception {
        mockMvc.perform(put("/api/auth/password")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "currentPassword", "Operator@123456",
                                "newPassword", "Operator@654321"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        mockMvc.perform(put("/api/auth/password")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "currentPassword", "Operator@123456",
                                "newPassword", "Operator@111111"))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/auth/password")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "currentPassword", "Operator@654321",
                                "newPassword", "Operator@111111"))))
                .andExpect(status().isOk());
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void cannotChangePasswordToCurrentPassword() throws Exception {
        mockMvc.perform(put("/api/auth/password")
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "currentPassword", "Operator@123456",
                                "newPassword", "Operator@123456"))))
                .andExpect(status().isBadRequest());
    }
}
