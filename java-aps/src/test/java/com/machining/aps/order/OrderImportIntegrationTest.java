package com.machining.aps.order;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithUserDetails(value = "planner", userDetailsServiceBeanName = "appUserDetailsService")
class OrderImportIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void downloadsTemplate() throws Exception {
        mockMvc.perform(get("/api/orders/import/template"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    byte[] content = result.getResponse().getContentAsByteArray();
                    if (content.length < 100 || content[0] != 'P' || content[1] != 'K') {
                        throw new AssertionError("模板不是有效的 xlsx 文件");
                    }
                });
    }

    @Test
    void importsValidQuantitiesAndRejectsInvalidQuantities() throws Exception {
        String routeCode = jdbcTemplate.queryForObject(
                "SELECT code FROM process_route WHERE active = 1 ORDER BY code LIMIT 1",
                String.class
        );
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("orders");
            String[] headers = {
                    "客户订单号", "生产编号", "产品名称", "数量", "交期",
                    "工件尺寸", "工艺路线编码", "物料齐套", "程序就绪"
            };
            var header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }

            var valid = sheet.createRow(1);
            valid.createCell(0).setCellValue("IMPORT-" + suffix);
            valid.createCell(2).setCellValue("Excel 导入测试件");
            valid.createCell(3).setCellValue(2);
            valid.createCell(4).setCellValue("2026-12-25 18:00:00");
            valid.createCell(5).setCellValue("small");
            valid.createCell(6).setCellValue(routeCode);
            valid.createCell(7).setCellValue("是");
            valid.createCell(8).setCellValue("是");

            var invalid = sheet.createRow(2);
            invalid.createCell(0).setCellValue("IMPORT-BAD-" + suffix);
            invalid.createCell(2).setCellValue("数量错误行");
            invalid.createCell(3).setCellValue(0);
            invalid.createCell(4).setCellValue("2026-12-25 18:00:00");
            invalid.createCell(5).setCellValue("small");
            invalid.createCell(6).setCellValue(routeCode);

            var overflow = sheet.createRow(3);
            overflow.createCell(0).setCellValue("IMPORT-OVERFLOW-" + suffix);
            overflow.createCell(2).setCellValue("数量超范围行");
            overflow.createCell(3).setCellValue(2147483648.0);
            overflow.createCell(4).setCellValue("2026-12-25 18:00:00");
            overflow.createCell(5).setCellValue("small");
            overflow.createCell(6).setCellValue(routeCode);

            var nonFinite = sheet.createRow(4);
            nonFinite.createCell(0).setCellValue("IMPORT-INFINITY-" + suffix);
            nonFinite.createCell(2).setCellValue("数量非有限行");
            nonFinite.createCell(3).setCellValue("Infinity");
            nonFinite.createCell(4).setCellValue("2026-12-25 18:00:00");
            nonFinite.createCell(5).setCellValue("small");
            nonFinite.createCell(6).setCellValue(routeCode);

            var nan = sheet.createRow(5);
            nan.createCell(0).setCellValue("IMPORT-NAN-" + suffix);
            nan.createCell(2).setCellValue("数量 NaN 行");
            nan.createCell(3).setCellValue("NaN");
            nan.createCell(4).setCellValue("2026-12-25 18:00:00");
            nan.createCell(5).setCellValue("small");
            nan.createCell(6).setCellValue(routeCode);

            var maxValid = sheet.createRow(6);
            maxValid.createCell(0).setCellValue("IMPORT-MAX-" + suffix);
            maxValid.createCell(2).setCellValue("数量上界有效行");
            maxValid.createCell(3).setCellValue(2147483647);
            maxValid.createCell(4).setCellValue("2026-12-25 18:00:00");
            maxValid.createCell(5).setCellValue("small");
            maxValid.createCell(6).setCellValue(routeCode);

            workbook.write(output);
            MockMultipartFile file = new MockMultipartFile(
                    "file", "orders.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    output.toByteArray()
            );

            mockMvc.perform(multipart("/api/orders/import").file(file).with(csrf()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(6))
                    .andExpect(jsonPath("$.success").value(2))
                    .andExpect(jsonPath("$.failed").value(4))
                    .andExpect(jsonPath("$.orderIds.length()").value(2))
                    .andExpect(jsonPath("$.errors.length()").value(4))
                    .andExpect(jsonPath("$.errors[0].row").value(3))
                    .andExpect(jsonPath("$.errors[1].row").value(4))
                    .andExpect(jsonPath("$.errors[1].message")
                            .value(org.hamcrest.Matchers.containsString("2147483647")))
                    .andExpect(jsonPath("$.errors[2].row").value(5))
                    .andExpect(jsonPath("$.errors[3].row").value(6));
        }
    }
}
