package com.machining.aps.importer;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;

import static com.machining.aps.support.TestRequests.post;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class ImportScopeIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SqlSessionTemplate sqlSessionTemplate;

    @Autowired
    @Qualifier("appUserDetailsService")
    private UserDetailsService userDetailsService;

    @Test
    void lineScopedImportManagerIsDeniedBeforeReadingOrWritingAnyBatch() throws Exception {
        UserDetails principal = importManager("LINE", "flex");

        mockMvc.perform(get("/api/imports/mappings").with(user(principal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/imports/999999").with(user(principal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/imports/999999/errors.csv").with(user(principal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/imports/999999/commit").with(user(principal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/imports/templates/EQUIPMENT").with(user(principal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/imports/mappings")
                        .with(user(principal))
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"importType":"EQUIPMENT","name":"IT scope","mappingJson":{"code":"code"}}
                                """))
                .andExpect(status().isForbidden());

        MockMultipartFile file = new MockMultipartFile("file", "virtual.csv", "text/csv",
                "code\nV-IMPORT-SCOPE\n".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/imports/preview")
                        .file(file)
                        .param("importType", "EQUIPMENT")
                        .with(csrf())
                        .with(user(principal)))
                .andExpect(status().isForbidden());
    }

    @Test
    void allScopeImportManagerKeepsGlobalImportAccess() throws Exception {
        UserDetails principal = importManager("ALL");

        mockMvc.perform(get("/api/imports/mappings").with(user(principal)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/imports/999999").with(user(principal)))
                .andExpect(status().isNotFound());
    }

    private UserDetails importManager(String dataScope, String... lineCodes) {
        long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = ? WHERE id = ?", dataScope, userId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", userId);
        for (String lineCode : lineCodes) {
            jdbcTemplate.update("""
                    INSERT INTO user_line_scope(user_id, line_code) VALUES (?, ?)
                    """, userId, lineCode);
        }
        jdbcTemplate.update("""
                INSERT INTO user_permission_override(user_id, permission_code, effect)
                VALUES (?, 'import:manage', 'ALLOW')
                ON DUPLICATE KEY UPDATE effect = 'ALLOW'
                """, userId);
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername("planner");
    }
}
