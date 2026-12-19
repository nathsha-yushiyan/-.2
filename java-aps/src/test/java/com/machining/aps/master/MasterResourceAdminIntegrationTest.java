package com.machining.aps.master;

import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.machining.aps.support.TestRequests.post;
import static com.machining.aps.support.TestRequests.put;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class MasterResourceAdminIntegrationTest {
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
    void maintainsWorkGroupEquipmentEfficiencyPersonAndQualification() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String groupCode = "G" + suffix;
        String equipmentCode = "E" + suffix;
        String personCode = "P" + suffix;

        mockMvc.perform(post("/api/master/work-groups")
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.WorkGroupRequest(
                                groupCode, "虚拟班组", "flex", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workGroups[?(@.code == '" + groupCode + "')].lineCode")
                        .value("flex"));

        var efficiency = new ResourceAdminRequests.GroupEfficiencyRequest("MILL", 1.25, 4);
        var equipment = new ResourceAdminRequests.EquipmentRequest(equipmentCode, "虚拟加工中心",
                "MILL", "虚拟规格", "600×500", 3, 2, true,
                List.of("flex"), List.of(efficiency));
        mockMvc.perform(post("/api/master/equipment")
                        .contentType(APPLICATION_JSON)
                        .content(json(equipment)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')].precisionLevel")
                        .value(3))
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')].efficiencies[0].batchCapacity")
                        .value(4));

        var updatedEquipment = new ResourceAdminRequests.EquipmentRequest(equipmentCode, "虚拟加工中心 B",
                "MILL", null, "700×500", 4, 1, false,
                List.of("flex"), List.of(efficiency));
        mockMvc.perform(put("/api/master/equipment/{code}", equipmentCode)
                        .contentType(APPLICATION_JSON)
                        .content(json(updatedEquipment)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')].active")
                        .value(false));

        var person = new ResourceAdminRequests.PersonRequest(personCode, "虚拟高级人员",
                "高级", groupCode, "CERT-IT", LocalDate.of(2027, 12, 31),
                LocalDate.of(2026, 1, 1), true, List.of(equipmentCode));
        mockMvc.perform(post("/api/master/people")
                        .contentType(APPLICATION_JSON)
                        .content(json(person)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people[?(@.code == '" + personCode + "')].equipmentCodes[0]")
                        .value(equipmentCode))
                .andExpect(jsonPath("$.people[?(@.code == '" + personCode + "')].groupCode")
                        .value(groupCode));

        mockMvc.perform(get("/api/master/resources").param("includeInactive", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')].active")
                        .value(false))
                .andExpect(jsonPath("$.people[?(@.code == '" + personCode + "')].certificateNo")
                        .value("CERT-IT"));

        mockMvc.perform(get("/api/master/resources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentCode + "')]").isEmpty());
    }

    @Test
    void createsEditsAndDeactivatesLineWithoutChangingItsCode() throws Exception {
        String code = "L" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        var created = new ResourceAdminRequests.LineRequest(code, "虚拟定制产线", "定制线",
                "用于小批量定制单元验证", "#1d4ed8", true);
        mockMvc.perform(post("/api/master/lines")
                        .contentType(APPLICATION_JSON)
                        .content(json(created)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[?(@.code == '" + code + "')].name").value("虚拟定制产线"))
                .andExpect(jsonPath("$.lines[?(@.code == '" + code + "')].active").value(true));

        var updated = new ResourceAdminRequests.LineUpdateRequest("虚拟定制产线 B", "定制 B 线",
                "调整说明", "#0f766e", false);
        mockMvc.perform(put("/api/master/lines/{code}", code)
                        .contentType(APPLICATION_JSON)
                        .content(json(updated)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[?(@.code == '" + code + "')].name").value("虚拟定制产线 B"))
                .andExpect(jsonPath("$.lines[?(@.code == '" + code + "')].shortName").value("定制 B 线"))
                .andExpect(jsonPath("$.lines[?(@.code == '" + code + "')].color").value("#0f766e"))
                .andExpect(jsonPath("$.lines[?(@.code == '" + code + "')].active").value(false));

        mockMvc.perform(get("/api/master/resources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[?(@.code == '" + code + "')]").isEmpty());
        mockMvc.perform(get("/api/master/lines"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == '" + code + "')]").isEmpty());
    }

    @Test
    void validatesLineAndRejectsDuplicateCode() throws Exception {
        String code = "L" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        mockMvc.perform(post("/api/master/lines")
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.LineRequest(
                                "x", " ", "", null, "blue", true))))
                .andExpect(status().isBadRequest());

        var request = new ResourceAdminRequests.LineRequest(code, "虚拟产线", "虚拟线",
                null, "#2563eb", true);
        mockMvc.perform(post("/api/master/lines")
                        .contentType(APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/master/lines")
                        .contentType(APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isConflict());
    }

    @Test
    void missingLineReturnsNotFound() throws Exception {
        mockMvc.perform(put("/api/master/lines/{code}", "NO-SUCH-LINE")
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.LineUpdateRequest(
                                "不存在", "不存在", null, "#2563eb", true))))
                .andExpect(status().isNotFound());
    }

    @Test
    void changesRouteTemplateLineWithoutTouchingOrderSnapshots() throws Exception {
        var ordersBefore = jdbcTemplate.queryForList("""
                SELECT id, line_code, route_code, version
                FROM sales_order
                WHERE route_code = 'housing'
                ORDER BY id
                """);
        var operationsBefore = jdbcTemplate.queryForList("""
                SELECT oo.*
                FROM order_operation oo
                JOIN sales_order o ON o.id = oo.order_id
                WHERE o.route_code = 'housing'
                ORDER BY oo.id
                """);
        assertThat(ordersBefore).isNotEmpty();
        assertThat(operationsBefore).isNotEmpty();

        mockMvc.perform(put("/api/master/routes/housing/line")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteLineRequest("long"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("housing"))
                .andExpect(jsonPath("$.lineCode").value("long"));

        assertThat(jdbcTemplate.queryForList("""
                SELECT id, line_code, route_code, version
                FROM sales_order
                WHERE route_code = 'housing'
                ORDER BY id
                """)).isEqualTo(ordersBefore);
        assertThat(jdbcTemplate.queryForList("""
                SELECT oo.*
                FROM order_operation oo
                JOIN sales_order o ON o.id = oo.order_id
                WHERE o.route_code = 'housing'
                ORDER BY oo.id
                """)).isEqualTo(operationsBefore);

        mockMvc.perform(get("/api/master/routes").param("lineCode", "long"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'housing')].lineCode").value("long"));

        mockMvc.perform(put("/api/master/routes/housing/line")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteLineRequest("NO-SUCH-LINE"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/master/routes/housing/line")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteLineRequest(" "))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/master/routes/NO-SUCH-ROUTE/line")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteLineRequest("flex"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsInactiveTargetLineForRouteChange() throws Exception {
        String code = "L" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        mockMvc.perform(post("/api/master/lines")
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.LineRequest(
                                code, "停用目标线", "停用线", null, "#2563eb", false))))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/master/routes/housing/line")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteLineRequest(code))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void lineScopedPlannerCannotChangeRouteLineWithoutSourceAndTargetAccess() throws Exception {
        mockMvc.perform(put("/api/master/routes/housing/line")
                        .with(user(plannerWithLineScope("long")))
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteLineRequest("long"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));

        mockMvc.perform(put("/api/master/routes/housing/line")
                        .with(user(plannerWithLineScope("flex")))
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteLineRequest("long"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT line_code FROM process_route WHERE code = 'housing'", String.class))
                .isEqualTo("flex");
    }

    @Test
    void lineScopedPlannerCanUpdateOnlyAccessibleRouteHours() throws Exception {
        Double before = jdbcTemplate.queryForObject("""
                SELECT setup_minutes FROM route_operation
                WHERE route_code = 'housing' AND seq_no = 1
                """, Double.class);
        double updated = before + 1.0;
        var request = new RouteHoursRequest(List.of(
                new RouteHoursRequest.OperationHours(1, updated, 2.0)));

        mockMvc.perform(put("/api/master/routes/housing/hours")
                        .with(user(plannerWithLineScope("long")))
                        .contentType(APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT setup_minutes FROM route_operation
                WHERE route_code = 'housing' AND seq_no = 1
                """, Double.class)).isEqualTo(before);

        mockMvc.perform(put("/api/master/routes/housing/hours")
                        .with(user(plannerWithLineScope("flex")))
                        .contentType(APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[0].setupMinutes").value(updated));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT setup_minutes FROM route_operation
                WHERE route_code = 'housing' AND seq_no = 1
                """, Double.class)).isEqualTo(updated);
    }

    @Test
    void routeHoursUpdateCanDesignateEquipmentAndOmittingFieldKeepsIt() throws Exception {
        var all = new RouteHoursRequest(List.of(
                new RouteHoursRequest.OperationHours(1, 12.0, 2.0, "M01"),
                new RouteHoursRequest.OperationHours(2, 10.0, 1.5, ""),
                new RouteHoursRequest.OperationHours(3, 8.0, 1.0, null)));
        mockMvc.perform(put("/api/master/routes/housing/hours")
                        .contentType(APPLICATION_JSON)
                        .content(json(all)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[0].designatedEquipmentCode").value("M01"))
                .andExpect(jsonPath("$.operations[1].designatedEquipmentCode")
                        .value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.operations[2].designatedEquipmentCode")
                        .value(org.hamcrest.Matchers.nullValue()));

        // 未知机台 / 已停用机台 → 400
        mockMvc.perform(put("/api/master/routes/housing/hours")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteHoursRequest(List.of(
                                new RouteHoursRequest.OperationHours(1, 12.0, 2.0, "NO-SUCH"))))))
                .andExpect(status().isBadRequest());

        // 旧调用方不带 designatedEquipmentCode（3 参数构造）→ 保持原指定不变
        mockMvc.perform(put("/api/master/routes/housing/hours")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteHoursRequest(List.of(
                                new RouteHoursRequest.OperationHours(1, 13.0, 2.1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[0].designatedEquipmentCode").value("M01"));
    }

    @Test
    @WithUserDetails(value = "operator", userDetailsServiceBeanName = "appUserDetailsService")
    void operatorCannotChangeMasterDataOrReadInactiveCertificateFields() throws Exception {
        var request = new ResourceAdminRequests.WorkGroupRequest(
                "GOP" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                "越权班组", null, true);
        mockMvc.perform(post("/api/master/work-groups")
                        .contentType(APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/master/lines")
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.LineRequest(
                                "LOP" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                                "越权产线", "越权", null, "#2563eb", true))))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/master/routes/housing/line")
                        .contentType(APPLICATION_JSON)
                        .content(json(new RouteLineRequest("long"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/master/resources").param("includeInactive", "true"))
                .andExpect(status().isForbidden());
    }

    private UserDetails plannerWithLineScope(String... lineCodes) {
        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET data_scope = 'LINE' WHERE id = ?", plannerId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", plannerId);
        for (String lineCode : lineCodes) {
            jdbcTemplate.update("INSERT INTO user_line_scope(user_id, line_code) VALUES (?, ?)",
                    plannerId, lineCode);
        }
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername("planner");
    }

    @Test
    void resourceDirectoryAndRoutesAreScopedAndCertificatesNeedEditPermission() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String groupA = "GA" + suffix;
        String groupB = "GB" + suffix;
        String equipmentA = "EA" + suffix;
        String equipmentB = "EB" + suffix;
        String personA = "PA" + suffix;
        String personB = "PB" + suffix;
        createWorkGroup(groupA, "flex");
        createWorkGroup(groupB, "long");
        createEquipment(equipmentA, List.of("flex"));
        createEquipment(equipmentB, List.of("long"));
        createPerson(personA, groupA, List.of());
        createPerson(personB, groupB, List.of());

        UserDetails flexPlanner = plannerWithLineScope("flex");
        mockMvc.perform(get("/api/master/resources").with(user(flexPlanner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentA + "')]").isNotEmpty())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentB + "')]").isEmpty())
                .andExpect(jsonPath("$.people[?(@.code == '" + personA + "')]").isNotEmpty())
                .andExpect(jsonPath("$.people[?(@.code == '" + personA + "')].certificateNo")
                        .value("CERT-" + personA))
                .andExpect(jsonPath("$.people[?(@.code == '" + personB + "')]").isEmpty())
                .andExpect(jsonPath("$.workGroups[?(@.code == '" + groupA + "')]").isNotEmpty())
                .andExpect(jsonPath("$.workGroups[?(@.code == '" + groupB + "')]").isEmpty())
                .andExpect(jsonPath("$.lines[?(@.code == 'flex')]").isNotEmpty())
                .andExpect(jsonPath("$.lines[?(@.code == 'long')]").isEmpty());

        mockMvc.perform(get("/api/master/routes").with(user(flexPlanner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'housing')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.lineCode == 'long')]").isEmpty());
        mockMvc.perform(get("/api/master/routes").param("lineCode", "long")
                        .with(user(flexPlanner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_DATA_SCOPE_DENIED"));

        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET person_code = NULL WHERE id = ?", plannerId);
        UserDetails emptyPlanner = plannerWithLineScope();
        mockMvc.perform(get("/api/master/resources").with(user(emptyPlanner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipment").isEmpty())
                .andExpect(jsonPath("$.people").isEmpty())
                .andExpect(jsonPath("$.workGroups").isEmpty())
                .andExpect(jsonPath("$.lines").isEmpty());

        UserDetails technician = userWithLineScope("technician", "LINE", "flex");
        var result = mockMvc.perform(get("/api/master/resources").with(user(technician)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people[?(@.code == '" + personA + "')]").isNotEmpty())
                .andReturn();
        var people = objectMapper.readTree(result.getResponse().getContentAsString()).path("people");
        assertThat(people).isNotEmpty();
        for (var person : people) {
            assertThat(person.path("certificateNo").isNull()).isTrue();
            assertThat(person.path("certificateValidUntil").isNull()).isTrue();
            assertThat(person.path("independentSince").isNull()).isTrue();
        }
    }

    @Test
    void lineScopedMasterAdminCannotModifyForeignOrUnmappedResources() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String groupA = "GA" + suffix;
        String groupB = "GB" + suffix;
        String equipmentA = "EA" + suffix;
        String equipmentB = "EB" + suffix;
        String sharedEquipment = "ES" + suffix;
        String personA = "PA" + suffix;
        String personB = "PB" + suffix;
        createWorkGroup(groupA, "flex");
        createWorkGroup(groupB, "long");
        createEquipment(equipmentA, List.of("flex"));
        createEquipment(equipmentB, List.of("long"));
        createEquipment(sharedEquipment, List.of("flex", "long"));
        createPerson(personA, groupA, List.of());
        createPerson(personB, groupB, List.of());
        UserDetails flexPlanner = plannerWithLineScope("flex");

        mockMvc.perform(put("/api/master/equipment/{code}", equipmentA)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(equipmentRequest(equipmentA, "被改坏的 A 设备", List.of("long")))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));
        mockMvc.perform(put("/api/master/equipment/{code}", equipmentB)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(equipmentRequest(equipmentB, "被改坏的 B 设备", List.of("long")))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));
        mockMvc.perform(put("/api/master/equipment/{code}", sharedEquipment)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(equipmentRequest(sharedEquipment, "被改坏的共享设备", List.of("flex")))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));
        mockMvc.perform(post("/api/master/equipment")
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(equipmentRequest("EN" + suffix, "无线路设备", List.of()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MASTER_RESOURCE_SCOPE_DENIED"));
        mockMvc.perform(post("/api/master/equipment")
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(equipmentRequest("EF" + suffix, "外国线设备", List.of("long")))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));

        mockMvc.perform(put("/api/master/people/{code}", personA)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(personRequest(personA, groupB, List.of(equipmentB)))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));
        mockMvc.perform(put("/api/master/people/{code}", personA)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(personRequest(personA, groupA, List.of(equipmentB)))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EQUIPMENT_LINE_SCOPE_DENIED"));
        mockMvc.perform(put("/api/master/people/{code}", personB)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(personRequest(personB, groupB, List.of()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));

        mockMvc.perform(put("/api/master/work-groups/{code}", groupA)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(groupRequest(groupA, groupA, "long"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));
        mockMvc.perform(put("/api/master/work-groups/{code}", groupB)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(groupRequest(groupB, groupB, "long"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));
        mockMvc.perform(post("/api/master/work-groups")
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(groupRequest("GN" + suffix, "无线路班组", null))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MASTER_RESOURCE_SCOPE_DENIED"));

        mockMvc.perform(put("/api/master/people/{code}", personA)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.PersonRequest(
                                personA, "A 线人员已更新", "中级", groupA, "CERT-A",
                                LocalDate.of(2027, 12, 31), LocalDate.of(2026, 1, 1),
                                true, List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people[?(@.code == '" + personA + "')].name")
                        .value("A 线人员已更新"))
                .andExpect(jsonPath("$.people[?(@.code == '" + personB + "')]").isEmpty());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT name FROM equipment WHERE code = ?", String.class, equipmentA))
                .isEqualTo(equipmentA);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT name FROM equipment WHERE code = ?", String.class, sharedEquipment))
                .isEqualTo(sharedEquipment);
    }

    @Test
    void selfScopeDirectoryKeepsOwnPersonAndQualificationsButNotOtherLines() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String groupA = "GA" + suffix;
        String equipmentB = "EB" + suffix;
        String personA = "PA" + suffix;
        createWorkGroup(groupA, "flex");
        createEquipment(equipmentB, List.of("long"));
        createPerson(personA, groupA, List.of(equipmentB));

        long plannerId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'planner'", Long.class);
        jdbcTemplate.update("UPDATE app_user SET person_code = ? WHERE id = ?", personA, plannerId);
        UserDetails selfPlanner = userWithLineScope("planner", "SELF");

        mockMvc.perform(get("/api/master/resources").with(user(selfPlanner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people[?(@.code == '" + personA + "')]").isNotEmpty())
                .andExpect(jsonPath("$.equipment[?(@.code == '" + equipmentB + "')]").isNotEmpty())
                .andExpect(jsonPath("$.workGroups[?(@.code == '" + groupA + "')]").isNotEmpty())
                .andExpect(jsonPath("$.lines").isEmpty());
    }

    @Test
    void globalLineAndChangeoverWritesRequireAllDataScope() throws Exception {
        UserDetails flexPlanner = plannerWithLineScope("flex");
        UserDetails allPlanner = userDetailsService.loadUserByUsername("admin");
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        mockMvc.perform(post("/api/master/lines")
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.LineRequest(
                                "LG" + suffix, "新线", "新线", null, "#2563eb", true))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("GLOBAL_MASTER_SCOPE_DENIED"));
        mockMvc.perform(put("/api/master/lines/long")
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(new ResourceAdminRequests.LineUpdateRequest(
                                "外国线", "外国线", null, "#2563eb", true))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LINE_SCOPE_DENIED"));

        var rule = new ChangeoverRuleDtos.RuleRequest(
                "F" + suffix, "T" + suffix, 20, true);
        mockMvc.perform(post("/api/master/changeover-rules")
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(rule)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("GLOBAL_MASTER_SCOPE_DENIED"));
        mockMvc.perform(post("/api/master/changeover-rules")
                        .with(user(allPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(rule)))
                .andExpect(status().isCreated());
        long ruleId = jdbcTemplate.queryForObject("""
                SELECT id FROM changeover_rule
                WHERE from_family = ? AND to_family = ?
                """, Long.class, rule.fromFamily(), rule.toFamily());
        mockMvc.perform(put("/api/master/changeover-rules/{id}", ruleId)
                        .with(user(flexPlanner))
                        .contentType(APPLICATION_JSON)
                        .content(json(new ChangeoverRuleDtos.RuleRequest(
                                rule.fromFamily(), rule.toFamily(), 25, true))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("GLOBAL_MASTER_SCOPE_DENIED"));
    }

    private void createWorkGroup(String code, String lineCode) throws Exception {
        mockMvc.perform(post("/api/master/work-groups")
                        .contentType(APPLICATION_JSON)
                        .content(json(groupRequest(code, code, lineCode))))
                .andExpect(status().isOk());
    }

    private void createEquipment(String code, List<String> lineCodes) throws Exception {
        mockMvc.perform(post("/api/master/equipment")
                        .contentType(APPLICATION_JSON)
                        .content(json(equipmentRequest(code, code, lineCodes))))
                .andExpect(status().isOk());
    }

    private void createPerson(String code, String groupCode, List<String> equipmentCodes)
            throws Exception {
        mockMvc.perform(post("/api/master/people")
                        .contentType(APPLICATION_JSON)
                        .content(json(personRequest(code, groupCode, equipmentCodes))))
                .andExpect(status().isOk());
    }

    private ResourceAdminRequests.WorkGroupRequest groupRequest(String code, String name,
                                                                String lineCode) {
        return new ResourceAdminRequests.WorkGroupRequest(code, name, lineCode, true);
    }

    private ResourceAdminRequests.EquipmentRequest equipmentRequest(String code, String name,
                                                                     List<String> lineCodes) {
        return new ResourceAdminRequests.EquipmentRequest(code, name, "MILL", null,
                "600×500", 3, 1, true, lineCodes, List.of());
    }

    private ResourceAdminRequests.PersonRequest personRequest(String code, String groupCode,
                                                              List<String> equipmentCodes) {
        return new ResourceAdminRequests.PersonRequest(code, code, "中级", groupCode,
                "CERT-" + code, LocalDate.of(2027, 12, 31),
                LocalDate.of(2026, 1, 1), true, equipmentCodes);
    }

    private UserDetails userWithLineScope(String username, String dataScope, String... lineCodes) {
        long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = ?", Long.class, username);
        jdbcTemplate.update("UPDATE app_user SET data_scope = ? WHERE id = ?", dataScope, userId);
        jdbcTemplate.update("DELETE FROM user_line_scope WHERE user_id = ?", userId);
        for (String lineCode : lineCodes) {
            jdbcTemplate.update(
                    "INSERT INTO user_line_scope(user_id, line_code) VALUES (?, ?)",
                    userId, lineCode);
        }
        sqlSessionTemplate.clearCache();
        return userDetailsService.loadUserByUsername(username);
    }

    private byte[] json(Object value) throws Exception {
        return objectMapper.writeValueAsBytes(value);
    }
}
