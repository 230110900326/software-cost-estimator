package com.example.estimator.importing;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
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
    void suggestsModuleLevelTwoAsTheDefaultCountingItemNameForExcel() throws Exception {
        Path file = temporaryDirectory.resolve("module-fallback.xlsx");
        try (var workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("功能清单");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("系统");
            header.createCell(1).setCellValue("二级功能模块");
            header.createCell(2).setCellValue("功能描述");
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("智慧园区");
            row.createCell(1).setCellValue("账号管理");
            row.createCell(2).setCellValue("查询账号列表");
            workbook.write(java.nio.file.Files.newOutputStream(file));
        }

        var preview = new WorkbookImportService().inspect(file, "module-fallback.xlsx");
        var sheets = (java.util.List<Map<String, Object>>) preview.get("sheets");
        @SuppressWarnings("unchecked")
        Map<String, Integer> suggestion = (Map<String, Integer>) sheets.get(0).get("suggestedMapping");
        assertEquals(suggestion.get("module_level_2"), suggestion.get("counting_item_name"));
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

    @Test
    void selectsSoftwareInvestmentTableFromWordProposalAndMapsBusinessFields() throws Exception {
        Path file = temporaryDirectory.resolve("proposal.docx");
        try (var document = new XWPFDocument()) {
            var unrelated = document.createTable(2, 2);
            unrelated.getRow(0).getCell(0).setText("指标名称");
            unrelated.getRow(0).getCell(1).setText("指标值");
            unrelated.getRow(1).getCell(0).setText("并发用户");
            unrelated.getRow(1).getCell(1).setText("500");

            var table = document.createTable(4, 12);
            String[] headers = {"序号", "系统", "子系统", "一级功能模块", "二级功能模块", "主要功能和性能", "单位", "单价（万元）",
                    "数量", "总价（万元）", "建设性质", "部署位置"};
            for (int column = 0; column < headers.length; column++) table.getRow(0).getCell(column).setText(headers[column]);
            String[] first = {"1", "新房系统", "登记子系统", "申请模块", "保存申请", "填写并保存登记申请", "项", "0.3", "1", "0.3", "新建", "政务云"};
            String[] second = {"2", "", "", "", "提交申请", "校验并提交登记申请", "项", "0.2", "1", "0.2", "新建", "政务云"};
            for (int column = 0; column < first.length; column++) {
                table.getRow(1).getCell(column).setText(first[column]);
                table.getRow(2).getCell(column).setText(second[column]);
            }
            table.getRow(3).getCell(1).setText("合计");
            for (int column = 2; column < headers.length; column++) table.getRow(3).getCell(column).setText("合计");
            try (var output = java.nio.file.Files.newOutputStream(file)) { document.write(output); }
        }

        var service = new WorkbookImportService();
        var preview = service.inspect(file, "proposal.docx");
        var sheets = (java.util.List<Map<String, Object>>) preview.get("sheets");
        assertEquals("Word表格 2", sheets.get(0).get("sheetName"));
        assertEquals("项目建设软件投资总表", sheets.get(0).get("title"));
        Map<String, Integer> suggestion = (Map<String, Integer>) sheets.get(0).get("suggestedMapping");
        assertEquals(2, suggestion.get("system_name"));
        assertEquals(5, suggestion.get("counting_item_name"));
        assertEquals(6, suggestion.get("original_description"));
        assertEquals(11, suggestion.get("modification_type"));

        var records = service.extract(file, "Word表格 2", 1, suggestion);
        assertEquals(2, records.size());
        assertEquals("新房系统", records.get(1).get("system_name"));
        assertEquals("登记子系统", records.get(1).get("subsystem_name"));
        assertEquals("申请模块", records.get(1).get("module_level_1"));
        assertEquals("提交申请", records.get(1).get("counting_item_name"));
        assertEquals("NEW", records.get(1).get("modification_type"));
        assertEquals("LOW", records.get(1).get("complexity_level"));
    }
}
