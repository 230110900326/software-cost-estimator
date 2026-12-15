package com.example.estimator.reporting;

import com.example.estimator.api.ApiDtos.FeatureInput;
import com.example.estimator.domain.EstimationEngine;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class TemplateExportService {
    private static final String DETAIL_SHEET = "规模估算";
    private static final String RULE_SHEET = "模板使用说明&基础参数";

    public Map<String, Object> options() throws Exception {
        try (InputStream input = new ClassPathResource("templates/standard-template.xlsx").getInputStream();
             Workbook workbook = WorkbookFactory.create(input)) {
            Sheet rules = workbook.getSheet(RULE_SHEET);
            Sheet costs = workbook.getSheet("开发费用估算");
            if (rules == null || costs == null) throw new IllegalStateException("模板缺少基础参数工作表");
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("stageFactors", readChoices(rules, 50, 53, 8, 9));
            result.put("applicationFactors", readChoices(rules, 9, 16, 7, 9));
            result.put("languageFactors", readChoices(rules, 34, 36, 8, 9));
            result.put("productivityMedianHoursPerFp", costs.getRow(5).getCell(2).getNumericCellValue());
            result.put("hoursPerPersonMonth", 165.36);
            result.put("costPerPersonMonthWan", 1.2);
            return result;
        }
    }

    public byte[] write(String template, String projectName, List<FeatureInput> features,
                        EstimationEngine.Result result, EstimationEngine.Parameters parameters) throws Exception {
        if (template.equals("standard")) return writeStandard(projectName, features, result);
        if (template.equals("modification")) return writeModification(projectName, features);
        throw new IllegalArgumentException("请选择有效的评估模板");
    }

    private byte[] writeStandard(String projectName, List<FeatureInput> features,
                                 EstimationEngine.Result result) throws Exception {
        return writeWorkbook("templates/standard-template.xlsx", projectName, features, result,
                new TemplateShape(16, 14, 5, 162, 166, 167, List.of(1, 2, 3, 4, 14, 15), false));
    }

    private byte[] writeModification(String projectName, List<FeatureInput> features) throws Exception {
        return writeWorkbook("templates/modification-template.xlsx", projectName, features, null,
                new TemplateShape(15, 13, 5, 243, 246, 248, List.of(1, 2, 3, 13, 14), true));
    }

    private byte[] writeWorkbook(String resourceName, String projectName, List<FeatureInput> features,
                                 EstimationEngine.Result result, TemplateShape shape) throws Exception {
        try (InputStream input = new ClassPathResource(resourceName).getInputStream();
             Workbook workbook = WorkbookFactory.create(input);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet main = workbook.getSheet(DETAIL_SHEET);
            if (main == null) throw new IllegalStateException("模板缺少规模估算工作表");
            Row dataPrototype = main.getRow(shape.dataPrototypeRow());
            Row totalPrototype = main.getRow(shape.totalRow());
            if (dataPrototype == null || totalPrototype == null) throw new IllegalStateException("模板缺少明细行样式");

            CellStyle[] dataStyles = styles(dataPrototype, shape.columns());
            CellStyle[] totalStyles = styles(totalPrototype, shape.columns());
            CellStyle[] headerStyles = styles(main.getRow(4), shape.columns());
            for (int column = shape.templateColumns(); column < shape.columns(); column++) {
                dataStyles[column] = dataStyles[shape.templateColumns() - 1];
                totalStyles[column] = totalStyles[shape.templateColumns() - 1];
                headerStyles[column] = headerStyles[shape.templateColumns() - 1];
            }
            String[] headers = new String[shape.columns()];
            FormulaPrototype[] dataFormulas = new FormulaPrototype[shape.columns()];
            for (int column = 0; column < shape.templateColumns(); column++) {
                Cell cell = main.getRow(4).getCell(column);
                headers[column] = cell == null ? "" : cell.toString();
            }
            if (shape.columns() - shape.templateColumns() >= 2) {
                headers[shape.templateColumns()] = "三级功能模块";
                headers[shape.templateColumns() + 1] = "四级功能模块";
            }
            int[] widths = new int[shape.columns()];
            for (int column = 0; column < shape.templateColumns(); column++) widths[column] = main.getColumnWidth(column);
            for (int column = shape.templateColumns(); column < shape.columns(); column++) widths[column] = widths[shape.templateColumns() - 1];
            for (int column = 0; column < shape.templateColumns(); column++) {
                for (int rowIndex = shape.dataPrototypeRow(); rowIndex >= 5; rowIndex--) {
                    Row candidate = main.getRow(rowIndex);
                    Cell cell = candidate == null ? null : candidate.getCell(column);
                    if (cell != null && cell.getCellType() == CellType.FORMULA) {
                        dataFormulas[column] = new FormulaPrototype(rowIndex + 1, cell.getCellFormula());
                        break;
                    }
                }
            }
            short dataHeight = dataPrototype.getHeight();
            short totalHeight = totalPrototype.getHeight();

            removeDataRowsAndMerges(main);
            for (int column = shape.templateColumns(); column < shape.columns(); column++) {
                Cell headerCell = main.getRow(4).getCell(column, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
                headerCell.setCellStyle(headerStyles[column]);
                headerCell.setCellValue(headers[column]);
                main.setColumnWidth(column, widths[column]);
            }
            List<List<FeatureInput>> batches = partition(features, shape.capacity());
            Map<String, EstimationEngine.ItemResult> calculated = new HashMap<>();
            if (result != null) result.itemResults().forEach(item -> calculated.put(item.id(), item));

            List<Sheet> sheets = new ArrayList<>();
            sheets.add(main);
            for (int batch = 1; batch < batches.size(); batch++) {
                Sheet continuation = workbook.createSheet("规模估算_续" + (batch + 1));
                prepareContinuation(continuation, headers, headerStyles, widths);
                sheets.add(continuation);
            }

            for (int batch = 0; batch < batches.size(); batch++) {
                Sheet sheet = sheets.get(batch);
                List<FeatureInput> rows = batches.get(batch);
                int startIndex = batch * shape.capacity();
                for (int offset = 0; offset < rows.size(); offset++) {
                    int rowIndex = 5 + offset;
                    Row row = sheet.createRow(rowIndex);
                    row.setHeight(dataHeight);
                    styleRow(row, shape.columns(), dataStyles);
                    FeatureInput feature = rows.get(offset);
                    if (shape.usesModificationFormulas()) {
                        writeModificationRow(row, feature, dataFormulas, shape.templateColumns());
                    } else {
                        writeStandardRow(row, startIndex + offset, feature, calculated.get(feature.id()), shape.templateColumns());
                    }
                }
                mergeHierarchy(sheet, 5, rows.size(), shape.mergeColumns());
            }

            for (int batch = 0; batch < batches.size(); batch++) {
                Sheet sheet = sheets.get(batch);
                int count = batches.get(batch).size();
                int totalIndex = batch == 0 ? shape.totalRow() : 5 + count;
                Row total = sheet.createRow(totalIndex);
                total.setHeight(totalHeight);
                styleRow(total, shape.columns(), totalStyles);
                set(total, 0, "合计");
                if (shape.usesModificationFormulas()) writeModificationTotals(total, sheets, batches, batch);
                else writeStandardTotals(total, result, batches, batch);
            }

            if (!shape.usesModificationFormulas() && result != null && batches.size() > 1) {
                Row mainTotal = main.getRow(shape.totalRow());
                set(mainTotal, 8, result.ufpTotal().doubleValue());
                set(mainTotal, 11, result.usTotal().doubleValue());
                set(mainTotal, 12, result.itemResults().stream().mapToDouble(item -> item.amountYuanMedian().doubleValue()).sum());
            }
            if (!shape.usesModificationFormulas() && result != null) {
                set(main.getRow(3), 12, result.itemResults().stream().mapToDouble(item -> item.amountYuanMedian().doubleValue()).sum());
            }
            ((XSSFWorkbook) workbook).getProperties().getCoreProperties().setTitle(
                    projectName == null || projectName.isBlank() ? "软件造价评估" : projectName);
            workbook.setForceFormulaRecalculation(true);
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private void writeStandardRow(Row row, int index, FeatureInput feature, EstimationEngine.ItemResult item, int extraColumns) {
        set(row, 0, index + 1);
        set(row, 1, safe(feature.systemName()));
        set(row, 2, safe(feature.subsystemName()));
        set(row, 3, safe(feature.moduleLevel1()));
        set(row, 4, safe(feature.moduleLevel2()));
        set(row, 5, safe(feature.originalDescription()));
        set(row, 6, safe(feature.countingItemName()));
        String note = safe(feature.remark());
        if (item != null) {
            set(row, 7, item.functionType());
            set(row, 8, item.ufpTotal().doubleValue());
            set(row, 9, toChineseLevel(item.complexity()));
            set(row, 10, toChineseLevel(item.reuse()));
            set(row, 11, item.usTotal().doubleValue());
            set(row, 12, item.amountYuanMedian().doubleValue());
        } else {
            set(row, 7, safe(feature.functionCategory()));
            set(row, 8, 0);
            set(row, 9, toChineseLevel(feature.complexityLevel()));
            set(row, 10, toChineseLevel(feature.reuseLevel()));
            set(row, 11, 0);
            set(row, 12, 0);
            note = "不计入功能点";
        }
        set(row, 13, note);
        set(row, extraColumns, safe(feature.moduleLevel3()));
        set(row, extraColumns + 1, safe(feature.moduleLevel4()));
    }

    private void writeModificationRow(Row row, FeatureInput feature, FormulaPrototype[] formulas, int extraColumns) {
        int targetExcelRow = row.getRowNum() + 1;
        set(row, 0, targetExcelRow - 5);
        set(row, 1, safe(feature.subsystemName()));
        set(row, 2, safe(feature.moduleLevel1()));
        set(row, 3, safe(feature.moduleLevel2()));
        set(row, 4, safe(feature.originalDescription()));
        set(row, 5, safe(feature.countingItemName()));
        set(row, 6, safe(feature.functionCategory()));
        setFormula(row, 7, shiftedFormula(formulas, 7, targetExcelRow));
        set(row, 8, toChineseLevel(feature.reuseLevel()));
        set(row, 9, toChineseModification(feature.modificationType()));
        setFormula(row, 10, shiftedFormula(formulas, 10, targetExcelRow));
        setFormula(row, 11, shiftedFormula(formulas, 11, targetExcelRow));
        String note = feature.included() != null && !feature.included() ? "不计入功能点" : safe(feature.remark());
        set(row, 12, note);
        set(row, extraColumns, safe(feature.moduleLevel3()));
        set(row, extraColumns + 1, safe(feature.moduleLevel4()));
    }

    private String shiftedFormula(FormulaPrototype[] formulas, int column, int targetExcelRow) {
        FormulaPrototype prototype = formulas[column];
        if (prototype == null) throw new IllegalStateException("模板缺少公式列: " + column);
        String formula = prototype.formula();
        if (prototype.sourceExcelRow() == targetExcelRow) return formula;
        return formula.replaceAll("(?<![A-Za-z0-9_])([A-Z]{1,3})(\\$?)" + prototype.sourceExcelRow() + "(?![0-9])",
                "$1$2" + targetExcelRow);
    }

    private void writeStandardTotals(Row total, EstimationEngine.Result result, List<List<FeatureInput>> batches, int batch) {
        if (batch > 0) {
            int last = 5 + batches.get(batch).size();
            setFormula(total, 8, "SUM(I6:I" + last + ")");
            setFormula(total, 11, "SUM(L6:L" + last + ")");
            setFormula(total, 12, "SUM(M6:M" + last + ")");
            return;
        }
        set(total, 8, result.ufpTotal().doubleValue());
        set(total, 11, result.usTotal().doubleValue());
        set(total, 12, result.itemResults().stream().mapToDouble(item -> item.amountYuanMedian().doubleValue()).sum());
    }

    private void writeModificationTotals(Row total, List<Sheet> sheets, List<List<FeatureInput>> batches, int batch) {
        setFormula(total, 7, modificationTotalFormula(sheets, batches, batch, "H"));
        setFormula(total, 10, modificationTotalFormula(sheets, batches, batch, "K"));
        setFormula(total, 11, modificationTotalFormula(sheets, batches, batch, "L"));
    }

    private String modificationTotalFormula(List<Sheet> sheets, List<List<FeatureInput>> batches, int fromBatch, String column) {
        List<String> sums = new ArrayList<>();
        for (int batch = fromBatch; batch < sheets.size(); batch++) {
            int last = 5 + batches.get(batch).size();
            String range = column + "6:" + column + last;
            if (batch == 0) sums.add("SUM(" + range + ")");
            else sums.add("SUM('" + sheets.get(batch).getSheetName().replace("'", "''") + "'!" + range + ")");
        }
        return String.join("+", sums);
    }

    private void prepareContinuation(Sheet sheet, String[] headers, CellStyle[] styles, int[] widths) {
        for (int column = 0; column < headers.length; column++) {
            sheet.setColumnWidth(column, widths[column]);
            Cell cell = sheet.createRow(4).createCell(column);
            cell.setCellStyle(styles[column]);
            cell.setCellValue(headers[column]);
        }
    }

    private void removeDataRowsAndMerges(Sheet sheet) {
        for (int index = sheet.getNumMergedRegions() - 1; index >= 0; index--) {
            CellRangeAddress region = sheet.getMergedRegion(index);
            if (region.getLastRow() >= 5) sheet.removeMergedRegion(index);
        }
        for (int rowIndex = sheet.getLastRowNum(); rowIndex >= 5; rowIndex--) {
            Row row = sheet.getRow(rowIndex);
            if (row != null) sheet.removeRow(row);
        }
    }

    private void mergeHierarchy(Sheet sheet, int firstRow, int count, List<Integer> columns) {
        for (int column : columns) {
            int start = 0;
            while (start < count) {
                String value = stringValue(sheet.getRow(firstRow + start).getCell(column));
                if (value.isBlank()) {
                    start++;
                    continue;
                }
                int end = start + 1;
                while (end < count && value.equals(stringValue(sheet.getRow(firstRow + end).getCell(column)))) end++;
                if (end - start > 1) sheet.addMergedRegion(new CellRangeAddress(
                        firstRow + start, firstRow + end - 1, column, column));
                start = end;
            }
        }
    }

    private String stringValue(Cell cell) {
        return cell == null ? "" : cell.toString().trim();
    }

    private List<List<FeatureInput>> partition(List<FeatureInput> features, int capacity) {
        List<List<FeatureInput>> batches = new ArrayList<>();
        for (int start = 0; start < features.size(); start += capacity) {
            batches.add(new ArrayList<>(features.subList(start, Math.min(start + capacity, features.size()))));
        }
        return batches;
    }

    private CellStyle[] styles(Row row, int columns) {
        CellStyle[] styles = new CellStyle[columns];
        for (int column = 0; column < columns; column++) {
            styles[column] = row.getCell(column, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK).getCellStyle();
        }
        return styles;
    }

    private void styleRow(Row row, int columns, CellStyle[] styles) {
        for (int column = 0; column < columns; column++) row.createCell(column).setCellStyle(styles[column]);
    }

    private String toChineseLevel(String value) {
        if (value == null) return null;
        return switch (value) {
            case "LOW", "低" -> "低";
            case "MEDIUM", "中" -> "中";
            case "HIGH", "高" -> "高";
            default -> value;
        };
    }

    private String toChineseModification(String value) {
        if (value == null || value.isBlank()) return "新增";
        return switch (value.trim().toUpperCase()) {
            case "MODIFIED", "MODIFY", "修改", "改造" -> "修改";
            case "DELETED", "DELETE", "删除", "下线" -> "删除";
            default -> "新增";
        };
    }

    private String safe(String value) {
        if (value == null) return null;
        if (!value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0) return "'" + value;
        return value;
    }

    private void set(Row row, int column, String value) {
        Cell cell = row.getCell(column);
        if (cell == null) cell = row.createCell(column);
        if (cell.getCellType() == CellType.FORMULA) cell.setBlank();
        if (value == null) cell.setBlank(); else cell.setCellValue(value);
    }

    private void set(Row row, int column, int value) { set(row, column, (double) value); }

    private void set(Row row, int column, double value) {
        Cell cell = row.getCell(column);
        if (cell == null) cell = row.createCell(column);
        if (cell.getCellType() == CellType.FORMULA) cell.setBlank();
        cell.setCellValue(value);
    }

    private void setFormula(Row row, int column, String formula) {
        Cell cell = row.getCell(column);
        if (cell == null) cell = row.createCell(column);
        cell.setCellFormula(formula);
    }

    private List<Map<String, Object>> readChoices(Sheet sheet, int firstRow, int lastRow, int labelColumn, int valueColumn) {
        List<Map<String, Object>> choices = new ArrayList<>();
        for (int index = firstRow - 1; index < lastRow; index++) {
            Row row = sheet.getRow(index);
            if (row == null || row.getCell(labelColumn - 1) == null || row.getCell(valueColumn - 1) == null) continue;
            Cell label = row.getCell(labelColumn - 1);
            Cell factor = row.getCell(valueColumn - 1);
            if (factor.getCellType() != CellType.NUMERIC) continue;
            choices.add(Map.of("label", label.toString(), "factor", factor.getNumericCellValue()));
        }
        return choices;
    }

    private record TemplateShape(int columns, int templateColumns, int firstDataRow, int capacity, int dataPrototypeRow,
                                 int totalRow, List<Integer> mergeColumns,
                                 boolean usesModificationFormulas) {}
    private record FormulaPrototype(int sourceExcelRow, String formula) {}
}
