package com.example.estimator.importing;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkbookImportServiceTest {
    @TempDir Path temporaryDirectory;

    @Test
    void detectsHeadersAndExtractsOnlyNonemptyMappedRows() throws Exception {
        Path file = temporaryDirectory.resolve("features.xlsx");
        try (var workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("功能清单");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("功能项描述");
            header.createCell(1).setCellValue("功能点计数项名称");
            header.createCell(2).setCellValue("类别");
            header.createCell(3).setCellValue("修改类型");
            var first = sheet.createRow(1);
            first.createCell(0).setCellValue("用户提交登记申请");
            first.createCell(1).setCellValue("登记申请提交");
            first.createCell(2).setCellValue("EI");
            first.createCell(3).setCellValue("修改");
            workbook.write(java.nio.file.Files.newOutputStream(file));
        }

        var service = new WorkbookImportService();
        var preview = service.inspect(file, "features.xlsx");
        var sheets = (java.util.List<Map<String, Object>>) preview.get("sheets");
        assertEquals(1, sheets.get(0).get("detectedHeaderRow"));

        var records = service.extract(file, "功能清单", 1,
                Map.of("original_description", 1, "counting_item_name", 2, "function_category", 3,
                        "modification_type", 4));
        assertEquals(1, records.size());
        assertEquals("EI", records.get(0).get("function_category"));
        assertEquals("用户提交登记申请", records.get(0).get("original_description"));
        assertEquals("MODIFIED", records.get(0).get("modification_type"));
    }

    @Test
    void inheritsValuesFromVerticallyAndHorizontallyMergedCells() throws Exception {
        Path file = temporaryDirectory.resolve("merged-features.xlsx");
        try (var workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("功能清单");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("子系统");
            header.createCell(1).setCellValue("功能描述");
            header.createCell(2).setCellValue("类别");
            header.createCell(4).setCellValue("复用度");
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1, 2, 0, 0));
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1, 2, 2, 2));
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1, 1, 3, 4));
            var first = sheet.createRow(1);
            first.createCell(0).setCellValue("新房购置子系统");
            first.createCell(1).setCellValue("提交登记申请");
            first.createCell(2).setCellValue("EI");
            first.createCell(3).setCellValue("高");
            var second = sheet.createRow(2);
            second.createCell(1).setCellValue("修改登记申请");
            workbook.write(java.nio.file.Files.newOutputStream(file));
        }

        Map<String, Integer> mapping = new LinkedHashMap<>();
        mapping.put("subsystem_name", 1);
        mapping.put("original_description", 2);
        mapping.put("function_category", 3);
        mapping.put("reuse_level", 5);
        var records = new WorkbookImportService().extract(file, "功能清单", 1, mapping);

        assertEquals(2, records.size());
        assertEquals("新房购置子系统", records.get(1).get("subsystem_name"));
        assertEquals("EI", records.get(1).get("function_category"));
        assertEquals("HIGH", records.get(0).get("reuse_level"));
    }

    @Test
    void fillsUnmergedHierarchyContinuationsWithoutLeakingIntoANewBranch() throws Exception {
        Path file = temporaryDirectory.resolve("hierarchy.xlsx");
        try (var workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("功能清单");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("系统");
            header.createCell(1).setCellValue("子系统");
            header.createCell(2).setCellValue("一级模块");
            header.createCell(3).setCellValue("二级模块");
            header.createCell(4).setCellValue("三级模块");
            header.createCell(5).setCellValue("四级模块");
            header.createCell(6).setCellValue("功能描述");
            var first = sheet.createRow(1);
            first.createCell(0).setCellValue("新房系统");
            first.createCell(1).setCellValue("登记子系统");
            first.createCell(2).setCellValue("申请模块");
            first.createCell(3).setCellValue("填写申请");
            first.createCell(4).setCellValue("三级A");
            first.createCell(5).setCellValue("四级A");
            first.createCell(6).setCellValue("保存申请");
            var continuation = sheet.createRow(2);
            continuation.createCell(6).setCellValue("提交申请");
            var newBranch = sheet.createRow(3);
            newBranch.createCell(0).setCellValue("新房系统");
            newBranch.createCell(1).setCellValue("审核子系统");
            newBranch.createCell(2).setCellValue("审核模块");
            newBranch.createCell(6).setCellValue("审核申请");
            workbook.write(java.nio.file.Files.newOutputStream(file));
        }

        Map<String, Integer> mapping = new LinkedHashMap<>();
        mapping.put("system_name", 1);
        mapping.put("subsystem_name", 2);
        mapping.put("module_level_1", 3);
        mapping.put("module_level_2", 4);
        mapping.put("module_level_3", 5);
        mapping.put("module_level_4", 6);
        mapping.put("original_description", 7);
        var records = new WorkbookImportService().extract(file, "功能清单", 1, mapping);

        assertEquals("登记子系统", records.get(1).get("subsystem_name"));
        assertEquals("申请模块", records.get(1).get("module_level_1"));
        assertEquals("填写申请", records.get(1).get("module_level_2"));
        assertEquals("三级A", records.get(1).get("module_level_3"));
        assertEquals("四级A", records.get(1).get("module_level_4"));
        assertEquals("审核模块", records.get(2).get("module_level_1"));
        assertEquals(null, records.get(2).get("module_level_2"));
        assertEquals(null, records.get(2).get("module_level_3"));
        assertEquals(null, records.get(2).get("module_level_4"));
    }
}
