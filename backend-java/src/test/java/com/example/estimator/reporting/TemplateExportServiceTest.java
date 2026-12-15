package com.example.estimator.reporting;

import com.example.estimator.api.ApiDtos.FeatureInput;
import com.example.estimator.domain.EstimationEngine;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateExportServiceTest {
    private final EstimationEngine engine = new EstimationEngine();
    private final TemplateExportService exporter = new TemplateExportService();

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
            assertEquals(4, details.getRow(5).getCell(10).getNumericCellValue());
            assertEquals("低", details.getRow(5).getCell(11).getStringCellValue());
            assertEquals("合计", details.getRow(167).getCell(0).getStringCellValue());
            assertEquals(4, details.getRow(167).getCell(10).getNumericCellValue());
            assertEquals("三级功能模块", details.getRow(4).getCell(5).getStringCellValue());
            assertEquals("四级功能模块", details.getRow(4).getCell(6).getStringCellValue());
            assertEquals("三级模块A", details.getRow(5).getCell(5).getStringCellValue());
            assertEquals("四级模块B", details.getRow(5).getCell(6).getStringCellValue());
            assertEquals("规模估算!N168", workbook.getSheet("开发费用估算").getRow(0).getCell(2).getCellFormula());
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
            assertPreservedOutsideDetails(original, workbook);
        }
    }

    @Test
    void reportsUseContinuationSheetsBeyondTemplateCapacityAndMergeModules() throws Exception {
        List<FeatureInput> features = new ArrayList<>();
        for (int index = 0; index < 713; index++) features.add(feature("f" + index));
        var params = EstimationEngine.Parameters.defaults();
        var result = engine.calculate(features.stream().map(FeatureInput::toDomain).toList(), params);
        byte[] file = exporter.write("standard", "Large Project", features, result, params);
        try (Workbook workbook = workbook(file)) {
            var main = workbook.getSheet("规模估算");
            assertEquals("合计", main.getRow(167).getCell(0).getStringCellValue());
            assertEquals(4 * 713, main.getRow(167).getCell(10).getNumericCellValue());
            assertTrue(hasMergedColumn(main, 1));
            assertTrue(hasMergedColumn(main, 2));
            assertTrue(hasMergedColumn(main, 7));
            assertTrue(workbook.getSheet("规模估算_续5") != null);
            assertEquals(713, workbook.getSheet("规模估算_续5").getRow(69).getCell(0).getNumericCellValue());
            assertEquals("规模估算!N168", workbook.getSheet("开发费用估算").getRow(0).getCell(2).getCellFormula());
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
                    if (left.getSheetName().equals("开发费用估算") && row == 0 && column == 2) continue;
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
