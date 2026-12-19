package com.machining.aps.order;

import com.machining.aps.common.ApiException;
import com.machining.aps.master.MasterService;
import com.machining.aps.master.RouteTemplate;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderImportDtos.ImportResult;
import com.machining.aps.order.OrderImportDtos.RowError;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Imports standardized order rows and delegates creation to the normal order service. */
@Service
public class OrderImportService {
    private static final Map<String, String> HEADER_FIELDS = new LinkedHashMap<>();
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy/M/d H:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy/M/d H:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd"),
            DateTimeFormatter.ofPattern("yyyy/M/d")
    );

    static {
        alias("customerOrderNo", "客户订单号", "客户订单编号", "customerOrderNo");
        alias("productionNo", "生产编号", "生产令号", "productionNo");
        alias("productName", "产品名称", "零件名称", "产品", "productName");
        alias("qty", "数量", "订单数量", "qty");
        alias("dueAt", "交期", "要求交期", "客户交期", "dueAt");
        alias("readyAt", "齐套时间", "备料时间", "readyAt");
        alias("sizeCode", "工件尺寸", "尺寸", "sizeCode");
        alias("routeCode", "工艺路线", "工艺路线编码", "routeCode");
        alias("materialReady", "物料齐套", "materialReady");
        alias("programReady", "程序就绪", "programReady");
    }

    private final OrderService orderService;
    private final MasterService masterService;
    private final Validator validator;
    private final DataFormatter formatter = new DataFormatter();

    public OrderImportService(OrderService orderService, MasterService masterService, Validator validator) {
        this.orderService = orderService;
        this.masterService = masterService;
        this.validator = validator;
    }

    public ImportResult importOrders(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("请选择要导入的 Excel 文件");
        }
        List<Long> orderIds = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        int total = 0;

        try (Workbook workbook = WorkbookFactory.create(file.getInputStream())) {
            Sheet sheet = workbook.getSheet("orders");
            if (sheet == null) {
                sheet = workbook.getSheetAt(0);
            }
            Row header = sheet.getRow(0);
            if (header == null) {
                throw ApiException.badRequest("Excel 缺少表头，请下载标准模板");
            }
            Map<Integer, String> columns = readColumns(header);
            if (!columns.containsValue("customerOrderNo")
                    || !columns.containsValue("productName")
                    || !columns.containsValue("qty")
                    || !columns.containsValue("dueAt")
                    || !columns.containsValue("sizeCode")
                    || !columns.containsValue("routeCode")) {
                throw ApiException.badRequest(
                        "缺少必要表头：客户订单号、产品名称、数量、交期、工件尺寸、工艺路线编码");
            }

            for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null || isBlankRow(row, columns.keySet())) {
                    continue;
                }
                total++;
                int excelRow = rowIndex + 1;
                try {
                    Map<String, String> values = readRow(row, columns);
                    CreateRequest request = toRequest(values);
                    validate(request);
                    var created = orderService.create(request);
                    orderIds.add(created.id());
                } catch (Exception exc) {
                    errors.add(new RowError(excelRow, messageOf(exc)));
                }
            }
        } catch (ApiException exc) {
            throw exc;
        } catch (Exception exc) {
            throw ApiException.badRequest("无法读取 Excel，请确认文件未加密且格式为 xlsx/xls：" + exc.getMessage());
        }

        return new ImportResult(total, orderIds.size(), errors.size(), List.copyOf(orderIds), List.copyOf(errors));
    }

    public byte[] template() {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("orders");
            String[] headers = {
                    "客户订单号*", "生产编号", "产品名称*", "数量*", "交期*",
                    "工件尺寸*", "工艺路线编码*", "齐套时间", "物料齐套", "程序就绪"
            };
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
                sheet.setColumnWidth(i, 18 * 256);
            }

            Sheet help = workbook.createSheet("填写说明");
            List<String> lines = new ArrayList<>();
            lines.add("带 * 的列必填；生产编号留空时由系统生成。");
            lines.add("交期示例：2026-12-22 18:00:00；只写日期时按 18:00 处理。");
            lines.add("齐套时间可留空；只写日期时按 08:00 处理。");
            lines.add("工件尺寸：small=小件，medium=中件，long=长件；也可填小/中/长。");
            lines.add("物料齐套、程序就绪可填：是/否、true/false、1/0；留空由系统按默认值处理。");
            lines.add("工艺路线编码必须已经存在；当前可用路线：");
            for (RouteTemplate route : masterService.routes(null)) {
                lines.add(route.code() + " — " + route.productName() + " / " + route.label());
            }
            for (int i = 0; i < lines.size(); i++) {
                help.createRow(i).createCell(0).setCellValue(lines.get(i));
            }
            help.setColumnWidth(0, 110 * 256);

            workbook.write(output);
            return output.toByteArray();
        } catch (IOException exc) {
            throw new IllegalStateException("无法生成 Excel 导入模板", exc);
        }
    }

    private Map<Integer, String> readColumns(Row header) {
        Map<Integer, String> columns = new LinkedHashMap<>();
        for (Cell cell : header) {
            String field = HEADER_FIELDS.get(normalize(formatter.formatCellValue(cell)));
            if (field != null) {
                columns.put(cell.getColumnIndex(), field);
            }
        }
        return columns;
    }

    private Map<String, String> readRow(Row row, Map<Integer, String> columns) {
        Map<String, String> values = new LinkedHashMap<>();
        columns.forEach((index, field) -> {
            Cell cell = row.getCell(index);
            values.put(field, cellText(cell));
        });
        return values;
    }

    private String cellText(Cell cell) {
        if (cell == null) {
            return "";
        }
        if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC
                && DateUtil.isCellDateFormatted(cell)) {
            return cell.getLocalDateTimeCellValue().toString();
        }
        return formatter.formatCellValue(cell).trim();
    }

    private boolean isBlankRow(Row row, Set<Integer> indexes) {
        for (Integer index : indexes) {
            Cell cell = row.getCell(index);
            if (cell != null && !cellText(cell).isBlank()) {
                return false;
            }
        }
        return true;
    }

    private CreateRequest toRequest(Map<String, String> values) {
        String size = normalizeSize(values.get("sizeCode"));
        Boolean materialReady = optionalBoolean(values.get("materialReady"));
        Boolean programReady = optionalBoolean(values.get("programReady"));
        return new CreateRequest(
                blankToNull(values.get("customerOrderNo")),
                blankToNull(values.get("productionNo")),
                blankToNull(values.get("productName")),
                parseInteger(values.get("qty"), "数量"),
                parseDateTime(values.get("dueAt"), 18),
                parseOptionalDateTime(values.get("readyAt"), 8),
                size,
                blankToNull(values.get("routeCode")),
                materialReady,
                programReady
        );
    }

    private void validate(CreateRequest request) {
        Set<ConstraintViolation<CreateRequest>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException(violations.iterator().next().getMessage());
        }
    }

    private static int parseInteger(String text, String label) {
        String value = blankToNull(text);
        if (value == null) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        try {
            double number = Double.parseDouble(value.replace(",", ""));
            if (!Double.isFinite(number) || number > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(
                        label + "必须是不超过 " + Integer.MAX_VALUE + " 的正整数");
            }
            if (number <= 0 || number != Math.rint(number)) {
                throw new IllegalArgumentException(label + "必须是正整数");
            }
            return (int) number;
        } catch (NumberFormatException exc) {
            throw new IllegalArgumentException(label + "必须是正整数");
        }
    }

    private static LocalDateTime parseOptionalDateTime(String text, int dateOnlyHour) {
        if (blankToNull(text) == null) {
            return null;
        }
        return parseDateTime(text, dateOnlyHour);
    }

    private static LocalDateTime parseDateTime(String text, int dateOnlyHour) {
        String value = blankToNull(text);
        if (value == null) {
            throw new IllegalArgumentException("交期不能为空");
        }
        try {
            return LocalDateTime.parse(value);
        } catch (Exception ignored) {
            // try explicit formats below
        }
        for (DateTimeFormatter format : DATE_FORMATS) {
            try {
                return LocalDateTime.parse(value, format);
            } catch (Exception ignored) {
                // try date-only form below
            }
            try {
                LocalDate date = LocalDate.parse(value, format);
                return date.atTime(dateOnlyHour, 0);
            } catch (Exception ignored) {
                // try next format
            }
        }
        throw new IllegalArgumentException("时间格式不正确：" + value + "（示例 2026-12-22 18:00:00）");
    }

    private static String normalizeSize(String text) {
        String value = blankToNull(text);
        if (value == null) {
            return null;
        }
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "小", "small", "s" -> "small";
            case "中", "medium", "m" -> "medium";
            case "长", "long", "l" -> "long";
            default -> value;
        };
    }

    private static Boolean optionalBoolean(String text) {
        String value = blankToNull(text);
        if (value == null) {
            return null;
        }
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "是", "true", "1", "y", "yes" -> true;
            case "否", "false", "0", "n", "no" -> false;
            default -> throw new IllegalArgumentException("是否列只能填 是/否、true/false 或 1/0");
        };
    }

    private static String messageOf(Exception exc) {
        String message = exc.getMessage();
        return message == null || message.isBlank() ? exc.getClass().getSimpleName() : message;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String normalize(String value) {
        return value.replaceAll("[\\s_\\-*（）()]", "").toLowerCase(Locale.ROOT);
    }

    private static void alias(String field, String... headers) {
        for (String header : headers) {
            HEADER_FIELDS.put(normalize(header), field);
        }
    }
}
