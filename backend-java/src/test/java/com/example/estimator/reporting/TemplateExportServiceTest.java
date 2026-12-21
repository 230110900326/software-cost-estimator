package com.example.estimator.reporting;

import com.example.estimator.api.ApiDtos.FeatureInput;
import com.example.estimator.domain.EstimationEngine;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateExportServiceTest {
    private final EstimationEngine engine = new EstimationEngine();
    private final TemplateExportService exporter = new TemplateExportService();

    @Test
    void exportsSelectedCharacteristicsAndPricingInBothTemplates() throws Exception {
        var d = EstimationEngine.Parameters.defaults();
        var p = new EstimationEngine.Parameters(d.stageFactor(), d.applicationFactor(), d.languageFactor(),
                new BigDecimal("7.12"), new BigDecimal("160"), new BigDecimal("2"),
                d.lowProductivityMultiplier(), d.highProductivityMultiplier(), 1, -1, 0, 1,
                new BigDecimal("1.1"), new BigDecimal("1.2"));
        var feature = feature("selected");
        for (String type : List.of("standard", "modification")) {
            var result = type.equals("standard") ? engine.calculate(List.of(feature.toDomain()), p)
                    : engine.calculateModification(List.of(feature.toDomain()), p);
            try (Workbook book = workbook(exporter.write(type, "地区模板", List.of(feature), result, p))) {
                var characteristics = book.getSheet("项目特征");
                assertEquals(1, characteristics.getRow(2).getCell(3).getNumericCellValue());
                assertEquals(-1, characteristics.getRow(3).getCell(3).getNumericCellValue());
                assertEquals(1.1, characteristics.getRow(6).getCell(3).getNumericCellValue());
                assertEquals(1.2, characteristics.getRow(8).getCell(3).getNumericCellValue());
                var costs = book.getSheet("开发费用估算");
                if (type.equals("standard")) {
                    assertEquals(7.12, costs.getRow(5).getCell(2).getNumericCellValue());
                    assertEquals(1, costs.getRow(10).getCell(2).getNumericCellValue(), 1e-10);
                    assertEquals(160, costs.getRow(14).getCell(2).getNumericCellValue());
                } else {
                    assertEquals(7.12, costs.getRow(4).getCell(2).getNumericCellValue());
                    assertEquals(1.025, costs.getRow(10).getCell(2).getNumericCellValue());
                    assertEquals("C15/160*C18", costs.getRow(18).getCell(2).getCellFormula());
                }
            }
        }
    }

    @Test
    void standardReportPreservesOtherSheetsAndKeepsOnlyComplexityAndReuse() throws Exception {
        var feature = feature("f1");
        var params = EstimationEngine.Parameters.defaults();
        var result = engine.calculate(List.of(feature.toDomain()), params);
        byte[] file = exporter.write("standard", "Sample Project", List.of(feature), result, params);
        try (Workbook workbook = workbook(file); InputStream input = template("standard-template.xlsx");
             Workbook original = WorkbookFactory.create(input)) {
            var details = workbook.getSheet("规模估算");
            assertEquals("EI", details.getRow(5).getCell(9).getStringCellValue());
            assertEquals(CellType.FORMULA, details.getRow(5).getCell(10).getCellType());
            assertTrue(details.getRow(5).getCell(10).getCellFormula().contains("J6=\"EI\""));
            assertEquals("低", details.getRow(5).getCell(11).getStringCellValue());
            assertTrue(details.getRow(5).getCell(13).getCellFormula().contains("开发费用估算!E:E"));
            assertTrue(details.getRow(5).getCell(13).getCellFormula().contains("J6"));
            assertTrue(details.getRow(5).getCell(13).getCellFormula().contains("L6"));
            assertTrue(details.getRow(5).getCell(13).getCellFormula().contains("M6"));
            assertTrue(details.getRow(5).getCell(14).getCellFormula().contains("开发费用估算!F:F"));
            assertEquals("合计", details.getRow(167).getCell(0).getStringCellValue());
            assertEquals("SUM(K6:K6)", details.getRow(167).getCell(10).getCellFormula());
            assertEquals("SUM(N6:N6)", details.getRow(167).getCell(13).getCellFormula());
            assertEquals("SUM(O6:O6)", details.getRow(167).getCell(14).getCellFormula());
            assertEquals("三级功能模块", details.getRow(4).getCell(5).getStringCellValue());
            assertEquals("四级功能模块", details.getRow(4).getCell(6).getStringCellValue());
            assertEquals("三级模块A", details.getRow(5).getCell(5).getStringCellValue());
            assertEquals("四级模块B", details.getRow(5).getCell(6).getStringCellValue());
            assertEquals("规模估算!N168", workbook.getSheet("开发费用估算").getRow(0).getCell(2).getCellFormula());
            assertTrue(((org.apache.poi.xssf.usermodel.XSSFWorkbook) workbook).getCTWorkbook().getCalcPr().getFullPrecision());
            assertDropdowns(details, original.getSheet("规模估算"), 1, false);
            assertPreservedOutsideDetails(original, workbook);
        }
    }

    @Test
    void modificationTemplateUsesReuseAndModificationWithoutAddingComplexity() throws Exception {
        var feature = new FeatureInput("m1", "系统", "子系统", "一级", "二级", "修改既有功能", "修改计数项",
                "EI", "LOW", "LOW", "", BigDecimal.ONE, null, null, true, "修改");
        var params = EstimationEngine.Parameters.defaults();
        var result = engine.calculateModification(List.of(feature.toDomain()), params);
        byte[] file = exporter.write("modification", "修改项目", List.of(feature), result, params);
        try (Workbook workbook = workbook(file); InputStream input = template("modification-template.xlsx");
             Workbook original = WorkbookFactory.create(input)) {
            var details = workbook.getSheet("规模估算");
            assertEquals("三级功能模块", details.getRow(4).getCell(4).getStringCellValue());
            assertEquals("四级功能模块", details.getRow(4).getCell(5).getStringCellValue());
            assertEquals("重用程度", details.getRow(4).getCell(10).getStringCellValue());
            assertEquals("修改类型", details.getRow(4).getCell(11).getStringCellValue());
            assertEquals("低", details.getRow(5).getCell(10).getStringCellValue());
            assertEquals("修改", details.getRow(5).getCell(11).getStringCellValue());
            assertEquals(CellType.FORMULA, details.getRow(5).getCell(9).getCellType());
            assertTrue(details.getRow(5).getCell(12).getCellFormula().contains("J6"));
            assertTrue(details.getRow(5).getCell(12).getCellFormula().contains("K6"),
                    details.getRow(5).getCell(12).getCellFormula());
            assertTrue(details.getRow(5).getCell(12).getCellFormula().contains("L6"));
            assertEquals("", details.getRow(5).getCell(4).toString());
            assertEquals("", details.getRow(5).getCell(5).toString());
            for (int column = 0; column < 15; column++) {
                assertFalse("复杂程度".equals(details.getRow(4).getCell(column).toString()));
            }
            assertEquals("规模估算!M249", workbook.getSheet("开发费用估算").getRow(0).getCell(2).getCellFormula());
            assertEquals(6.19, workbook.getSheet("开发费用估算").getRow(4).getCell(2).getNumericCellValue());
            assertEquals("C15/165.36*C18", workbook.getSheet("开发费用估算").getRow(18).getCell(2).getCellFormula());
            assertDropdowns(details, original.getSheet("规模估算"), 1, true);
            assertPreservedOutsideDetails(original, workbook);
        }
    }

    @Test
    void dropdownsExtendBeyondBothTemplateCapacitiesOnOneSheet() throws Exception {
        var params = EstimationEngine.Parameters.defaults();
        for (String template : List.of("standard", "modification")) {
            boolean modification = template.equals("modification");
            int capacity = modification ? 243 : 162;
            List<FeatureInput> features = new ArrayList<>();
            for (int i = 0; i <= capacity; i++) features.add(feature("f" + i));
            var result = modification ? engine.calculateModification(features.stream().map(FeatureInput::toDomain).toList(), params)
                    : engine.calculate(features.stream().map(FeatureInput::toDomain).toList(), params);
            try (Workbook generated = workbook(exporter.write(template, "Dropdown verification", features, result, params));
                 InputStream input = template(template + "-template.xlsx");
                 Workbook original = WorkbookFactory.create(input)) {
                Sheet main = generated.getSheet("规模估算");
                assertEquals(original.getNumberOfSheets(), generated.getNumberOfSheets());
                assertEquals(null, generated.getSheet("规模估算_续2"));
                assertDropdowns(main, original.getSheet("规模估算"), capacity + 1, modification);
                assertEquals(capacity + 1, main.getRow(5 + capacity).getCell(0).getNumericCellValue());
                assertEquals("合计", main.getRow(6 + capacity).getCell(0).getStringCellValue());
                assertEquals("规模估算!" + (modification ? "M" : "N") + (7 + capacity),
                        generated.getSheet("开发费用估算").getRow(0).getCell(2).getCellFormula());
                if (modification) {
                    org.junit.jupiter.api.Assertions.assertArrayEquals(new String[]{"预估功能点", "估算功能点"},
                            validationAt(main, 0, 2).getValidationConstraint().getExplicitListValues());
                }
            }
        }
    }

    @Test
    void emptyReportsKeepZeroTotalsAndCostReferencesWithoutDataDropdowns() throws Exception {
        var params = EstimationEngine.Parameters.defaults();
        for (String template : List.of("standard", "modification")) {
            boolean modification = template.equals("modification");
            var result = modification ? engine.calculateModification(List.of(), params) : engine.calculate(List.of(), params);
            try (Workbook generated = workbook(exporter.write(template, "Empty report", List.of(), result, params))) {
                Sheet details = generated.getSheet("规模估算");
                int totalRow = modification ? 248 : 167;
                for (int column : modification ? List.of(9, 12, 13) : List.of(10, 13, 14)) {
                    assertEquals("0", details.getRow(totalRow).getCell(column).getCellFormula());
                }
                assertEquals(modification ? "规模估算!M249" : "规模估算!N168",
                        generated.getSheet("开发费用估算").getRow(0).getCell(2).getCellFormula());
                assertTrue(details.getDataValidations().stream().flatMap(rule -> List.of(rule.getRegions().getCellRangeAddresses()).stream())
                        .allMatch(range -> range.getLastRow() < 5));
            }
        }
    }

    private void assertDropdowns(Sheet actual, Sheet source, int count, boolean modification) {
        int[] sourceColumns = modification ? new int[]{6, 8, 9} : new int[]{7, 9, 10};
        int[] outputColumns = modification ? new int[]{8, 10, 11} : new int[]{9, 11, 12};
        for (int row = 5; row < 5 + count; row++) {
            for (int index = 0; index < sourceColumns.length; index++) {
                DataValidation expected = validationAt(source, Math.min(row, 5), sourceColumns[index]);
                DataValidation rule = validationAt(actual, row, outputColumns[index]);
                assertEquals(expected.getValidationConstraint().getFormula1(), rule.getValidationConstraint().getFormula1());
                assertEquals(expected.getValidationConstraint().getValidationType(), rule.getValidationConstraint().getValidationType());
                assertEquals(expected.getEmptyCellAllowed(), rule.getEmptyCellAllowed());
                assertEquals(expected.getShowErrorBox(), rule.getShowErrorBox());
                assertEquals(expected.getShowPromptBox(), rule.getShowPromptBox());
                assertEquals(expected.getSuppressDropDownArrow(), rule.getSuppressDropDownArrow());
            }
            for (int column = 0; column < (modification ? 15 : 16); column++) {
                boolean dropdownColumn = false;
                for (int expectedColumn : outputColumns) dropdownColumn |= column == expectedColumn;
                assertEquals(dropdownColumn, hasValidation(actual, row, column), "Unexpected validation at row " + row + ", column " + column);
            }
        }
        for (int column : outputColumns) assertFalse(hasValidation(actual, 5 + count, column));
        var validations = ((org.apache.poi.xssf.usermodel.XSSFSheet) actual).getCTWorksheet().getDataValidations();
        for (var rule : validations.getDataValidationList()) assertFalse(rule.getShowDropDown());
    }

    private DataValidation validationAt(Sheet sheet, int row, int column) {
        var matching = sheet.getDataValidations().stream().filter(rule ->
                java.util.Arrays.stream(rule.getRegions().getCellRangeAddresses()).anyMatch(range -> range.isInRange(row, column))).toList();
        assertEquals(1, matching.size(), "Missing or duplicate validation at " + sheet.getSheetName() + ":" + row + "," + column);
        return matching.get(0);
    }

    private boolean hasValidation(Sheet sheet, int row, int column) {
        return sheet.getDataValidations().stream().anyMatch(rule ->
                java.util.Arrays.stream(rule.getRegions().getCellRangeAddresses()).anyMatch(range -> range.isInRange(row, column)));
    }

    @Test
    void largeReportKeepsAllItemsOnOneSheetAndMergesModules() throws Exception {
        List<FeatureInput> features = new ArrayList<>();
        for (int index = 0; index < 713; index++) features.add(feature("f" + index));
        var params = EstimationEngine.Parameters.defaults();
        var result = engine.calculate(features.stream().map(FeatureInput::toDomain).toList(), params);
        byte[] file = exporter.write("standard", "Large Project", features, result, params);
        try (Workbook workbook = workbook(file)) {
            var main = workbook.getSheet("规模估算");
            assertEquals("合计", main.getRow(718).getCell(0).getStringCellValue());
            assertEquals("SUM(K6:K718)", main.getRow(718).getCell(10).getCellFormula());
            assertEquals("SUM(N6:N718)", main.getRow(718).getCell(13).getCellFormula());
            assertEquals("SUM(O6:O718)", main.getRow(718).getCell(14).getCellFormula());
            assertTrue(hasMergedColumn(main, 1));
            assertTrue(hasMergedColumn(main, 2));
            assertTrue(hasMergedColumn(main, 7));
            assertEquals(null, workbook.getSheet("规模估算_续2"));
            assertEquals(713, main.getRow(717).getCell(0).getNumericCellValue());
            assertEquals("规模估算!N719", workbook.getSheet("开发费用估算").getRow(0).getCell(2).getCellFormula());
        }
    }

    @Test
    void obsoleteTemplatePathIsRejected() {
        var feature = feature("f5g");
        var params = EstimationEngine.Parameters.defaults();
        var result = engine.calculate(List.of(feature.toDomain()), params);
        assertThrows(IllegalArgumentException.class,
                () -> exporter.write("5g", "5G Project", List.of(feature), result, params));
    }

    @Test
    void customPricingParametersAreWrittenIntoStandardTemplateWithoutLosingFormulas() throws Exception {
        var feature = feature("f1");
        var params = new EstimationEngine.Parameters(new BigDecimal("1.39"), new BigDecimal("1.2"),
                new BigDecimal("0.8"), new BigDecimal("7.5"), new BigDecimal("160"), new BigDecimal("1.5"),
                new BigDecimal("0.7"), new BigDecimal("1.3"));
        var result = engine.calculate(List.of(feature.toDomain()), params);
        byte[] file = exporter.write("standard", "Custom Parameters", List.of(feature), result, params);
        try (Workbook workbook = workbook(file)) {
            var details = workbook.getSheet("规模估算");
            assertTrue(details.getRow(5).getCell(10).getCellFormula().contains("=\"中\",4"));
            var features = workbook.getSheet("项目特征");
            assertFalse("估算中期".equals(features.getRow(0).getCell(2).getStringCellValue()));
            assertFalse("业务处理".equals(features.getRow(1).getCell(2).getStringCellValue()));
            var costs = workbook.getSheet("开发费用估算");
            assertEquals(7.5, costs.getRow(5).getCell(2).getNumericCellValue());
            assertEquals(0.8, costs.getRow(10).getCell(2).getNumericCellValue());
            assertEquals(160.0, costs.getRow(14).getCell(2).getNumericCellValue());
            assertEquals(1.5, costs.getRow(15).getCell(2).getNumericCellValue());
            assertEquals("C6*0.7", costs.getRow(4).getCell(2).getCellFormula());
            assertEquals("C6*1.3", costs.getRow(6).getCell(2).getCellFormula());
            assertTrue(workbook.getSheet("模板使用说明&基础参数").getRow(1).getCell(2).getStringCellValue().contains("GB/T 42449-2023"));
        }
    }

    private void assertPreservedOutsideDetails(Workbook expected, Workbook actual) {
        for (int index = 0; index < expected.getNumberOfSheets(); index++) {
            Sheet left = expected.getSheetAt(index);
            if (left.getSheetName().equals("规模估算")) continue;
            Sheet right = actual.getSheet(left.getSheetName());
            for (int row = 0; row <= left.getLastRowNum(); row++) {
                if (left.getRow(row) == null) continue;
                for (int column = 0; column < left.getRow(row).getLastCellNum(); column++) {
                    var a = left.getRow(row).getCell(column);
                    var b = right.getRow(row).getCell(column);
                    if (a == null) continue;
                    boolean modification = expected.getSheet("开发费用估算").getRow(4).getCell(2).getCellType() == CellType.NUMERIC;
                    if (modification && left.getSheetName().equals("项目特征") && row <= 8 && (column == 2 || column == 3)) continue;
                    if (modification && left.getSheetName().equals("开发费用估算") && row >= 2 && row <= 20 && column == 2) continue;
                    if (left.getSheetName().equals("开发费用估算") && row == 0 && column == 2) continue;
                    if (left.getSheetName().equals("开发费用估算") && row >= 31 && row <= 75
                            && (column == 1 || column == 4)) continue;
                    if (a.getCellType() == CellType.FORMULA) assertEquals(a.getCellFormula(), b.getCellFormula());
                    else if (a.getCellType() == CellType.NUMERIC) assertEquals(a.getNumericCellValue(), b.getNumericCellValue());
                    else assertEquals(a.toString(), b.toString());
                }
            }
        }
    }

    private boolean hasMergedColumn(Sheet sheet, int column) {
        return sheet.getMergedRegions().stream().anyMatch(region -> region.getFirstColumn() == column
                && region.getLastColumn() == column && region.getLastRow() > region.getFirstRow());
    }
    @Test
    void assessmentReportFollowsGanzhouFormat() throws Exception {
        var params = EstimationEngine.Parameters.defaults();
        var features = List.of(
                new FeatureInput("ilf", "系统A", "子系统B", "一级模块", "二级模块", "存储项目基础数据", "项目基础数据",
                        "ILF", null, "低", "标准数据组", BigDecimal.ONE, null, null, true, "新增", "三级模块C", null),
                new FeatureInput("ei", "系统A", "子系统B", "一级模块", "二级模块", "新增项目基础数据", "项目基础数据新增",
                        "EI", null, "高", "编辑类事务", BigDecimal.ONE, null, null, true, "新增", null, null),
                new FeatureInput("excluded", "系统A", "子系统B", "一级模块", "二级模块", "同一类查询不重复记录", "重复查询",
                        null, null, "低", "同一类功能点不重复", BigDecimal.ONE, null, null, false, "新增", null, null));
        var exporter = new TemplateExportService();
        byte[] file = exporter.writeAssessmentReport("测试项目", features, params, exporter.options());
        try (Workbook book = workbook(file)) {
            assertTrue(book.getSheet("附件1 软件造价评估汇总表") != null);
            var detail = book.getSheet("附2-1定制软件明细表");
            assertEquals("ILF", detail.getRow(6).getCell(7).getStringCellValue());
            assertEquals(7, detail.getRow(6).getCell(8).getNumericCellValue(), 1e-9);
            assertEquals("低", detail.getRow(6).getCell(9).getStringCellValue());
            assertEquals("新增", detail.getRow(6).getCell(10).getStringCellValue());
            assertTrue(detail.getRow(6).getCell(11).getCellFormula().contains("1/3"));
            assertTrue(detail.getRow(6).getCell(12).getCellFormula().contains("*1.21*1*1*6.19/165.36*12000"));
            assertEquals(4, detail.getRow(7).getCell(8).getNumericCellValue(), 1e-9);
            assertEquals("", detail.getRow(8).getCell(7).getStringCellValue());
            var total = detail.getRow(9);
            assertEquals("SUM(I7:I9)", total.getCell(8).getCellFormula());
            assertEquals("SUM(L7:L9)", total.getCell(11).getCellFormula());
            assertEquals("SUM(M7:M9)", total.getCell(12).getCellFormula());
            var calc = book.getSheet("附2-2软件开发费测算表");
            assertEquals("'附2-1定制软件明细表'!L10", calc.getRow(2).getCell(1).getCellFormula());
            assertEquals("B3*B4*B5*B6", calc.getRow(6).getCell(1).getCellFormula());
            var summary = book.getSheet("附件1 软件造价评估汇总表");
            assertEquals("'附2-1定制软件明细表'!M10", summary.getRow(4).getCell(2).getCellFormula());
            var factor = book.getSheet("附2-3评估特征系数表");
            boolean marked = false;
            for (int i = 0; i <= factor.getLastRowNum(); i++) {
                var r = factor.getRow(i);
                if (r != null && r.getCell(4) != null && "√".equals(r.getCell(4).getStringCellValue())) marked = true;
            }
            assertTrue(marked);
        }
    }


    private Workbook workbook(byte[] file) throws Exception {
        return WorkbookFactory.create(new ByteArrayInputStream(file));
    }

    private InputStream template(String name) throws Exception {
        return new ClassPathResource("templates/" + name).getInputStream();
    }

    private FeatureInput feature(String id) {
        return new FeatureInput(id, "系统", "子系统", "一级", "二级", "功能描述", "计数项", "EI",
                "LOW", "HIGH", "说明", BigDecimal.ONE, null, null, true, null, "三级模块A", "四级模块B");
    }
}




