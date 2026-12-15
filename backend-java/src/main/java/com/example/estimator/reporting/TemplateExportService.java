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
                new TemplateShape(16, 14, 5, 5, 162, 166, 167, List.of(1, 2, 3, 4, 5, 6, 7), false));
    }

    private byte[] writeModification(String projectName, List<FeatureInput> features) throws Exception {
        return writeWorkbook("templates/modification-template.xlsx", projectName, features, null,
                new TemplateShape(15, 13, 4, 5, 243, 246, 248, List.of(1, 2, 3, 4, 5, 6), true));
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

            CellStyle[] templateDataStyles = styles(dataPrototype, shape.templateColumns());
            CellStyle[] templateTotalStyles = styles(totalPrototype, shape.templateColumns());
            CellStyle[] templateHeaderStyles = styles(main.getRow(4), shape.templateColumns());
            CellStyle[] dataStyles = new CellStyle[shape.columns()];
            CellStyle[] totalStyles = new CellStyle[shape.columns()];
            CellStyle[] headerStyles = new CellStyle[shape.columns()];
            for (int base = 0; base < shape.templateColumns(); base++) {
                int outColumn = outputColumn(base, shape.insertAt());
                dataStyles[outColumn] = templateDataStyles[base];
                totalStyles[outColumn] = templateTotalStyles[base];
                headerStyles[outColumn] = templateHeaderStyles[base];
            }
            for (int extra = 0; extra < 2; extra++) {
                int outColumn = shape.insertAt() + extra;
                dataStyles[outColumn] = templateDataStyles[shape.insertAt() - 1];
                totalStyles[outColumn] = templateTotalStyles[shape.insertAt() - 1];
                headerStyles[outColumn] = templateHeaderStyles[shape.insertAt() - 1];
            }
            String[] headers = new String[shape.columns()];
            FormulaPrototype[] dataFormulas = new FormulaPrototype[shape.templateColumns()];
            for (int column = 0; column < shape.templateColumns(); column++) {
                Cell cell = main.getRow(4).getCell(column);
                headers[outputColumn(column, shape.insertAt())] = cell == null ? "" : cell.toString();
            }
            headers[shape.insertAt()] = "三级功能模块";
            headers[shape.insertAt() + 1] = "四级功能模块";
            int[] widths = new int[shape.columns()];
            for (int base = 0; base < shape.templateColumns(); base++) widths[outputColumn(base, shape.insertAt())] = main.getColumnWidth(base);
            widths[shape.insertAt()] = widths[shape.insertAt() - 1];
            widths[shape.insertAt() + 1] = widths[shape.insertAt() - 1];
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
            for (int column = 0; column < shape.columns(); column++) {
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
                        writeModificationRow(row, feature, dataFormulas, shape.insertAt());
                    } else {
                        writeStandardRow(row, startIndex + offset, feature, calculated.get(feature.id()), shape.insertAt());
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
                if (shape.usesModificationFormulas()) writeModificationTotals(total, sheets, batches, batch, shape.insertAt());
                else writeStandardTotals(total, result, batches, batch, shape.insertAt());
            }

            if (!shape.usesModificationFormulas() && result != null && batches.size() > 1) {
                Row mainTotal = main.getRow(shape.totalRow());
                set(mainTotal, outputColumn(8, shape.insertAt()), result.ufpTotal().doubleValue());
                set(mainTotal, outputColumn(11, shape.insertAt()), result.usTotal().doubleValue());
                set(mainTotal, outputColumn(12, shape.insertAt()), result.itemResults().stream().mapToDouble(item -> item.amountYuanMedian().doubleValue()).sum());
            }
            if (!shape.usesModificationFormulas() && result != null) {
                clear(main.getRow(3), 12);
                set(main.getRow(3), outputColumn(12, shape.insertAt()), result.itemResults().stream().mapToDouble(item -> item.amountYuanMedian().doubleValue()).sum());
            }
            retargetTotalReference(workbook, shape);
            ((XSSFWorkbook) workbook).getProperties().getCoreProperties().setTitle(
                    projectName == null || projectName.isBlank() ? "软件造价评估" : projectName);
            workbook.setForceFormulaRecalculation(true);
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private void retargetTotalReference(Workbook workbook, TemplateShape shape) {
        Sheet costs = workbook.getSheet("开发费用估算");
        if (costs == null) return;
        setFormula(costs.getRow(0), 2, shape.usesModificationFormulas() ? "规模估算!M249" : "规模估算!N168");
    }

    private void writeStandardRow(Row row, int index, FeatureInput feature, EstimationEngine.ItemResult item, int insertAt) {
        set(row, outputColumn(0, insertAt), index + 1);
        set(row, outputColumn(1, insertAt), safe(feature.systemName()));
        set(row, outputColumn(2, insertAt), safe(feature.subsystemName()));
        set(row, outputColumn(3, insertAt), safe(feature.moduleLevel1()));
        set(row, outputColumn(4, insertAt), safe(feature.moduleLevel2()));
        set(row, insertAt, safe(feature.moduleLevel3()));
        set(row, insertAt + 1, safe(feature.moduleLevel4()));
        set(row, outputColumn(5, insertAt), safe(feature.originalDescription()));
        set(row, outputColumn(6, insertAt), safe(feature.countingItemName()));
        String note = safe(feature.remark());
        if (item != null) {
            set(row, outputColumn(7, insertAt), item.functionType());
            set(row, outputColumn(8, insertAt), item.ufpTotal().doubleValue());
            set(row, outputColumn(9, insertAt), toChineseLevel(item.complexity()));
            set(row, outputColumn(10, insertAt), toChineseLevel(item.reuse()));
            set(row, outputColumn(11, insertAt), item.usTotal().doubleValue());
            set(row, outputColumn(12, insertAt), item.amountYuanMedian().doubleValue());
        } else {
            set(row, outputColumn(7, insertAt), safe(feature.functionCategory()));
            set(row, outputColumn(8, insertAt), 0);
            set(row, outputColumn(9, insertAt), toChineseLevel(feature.complexityLevel()));
            set(row, outputColumn(10, insertAt), toChineseLevel(feature.reuseLevel()));
            set(row, outputColumn(11, insertAt), 0);
            set(row, outputColumn(12, insertAt), 0);
            note = "不计入功能点";
        }
        set(row, outputColumn(13, insertAt), note);
    }

    private void writeModificationRow(Row row, FeatureInput feature, FormulaPrototype[] formulas, int insertAt) {
        int targetExcelRow = row.getRowNum() + 1;
        set(row, outputColumn(0, insertAt), targetExcelRow - 5);
        set(row, outputColumn(1, insertAt), safe(feature.subsystemName()));
        set(row, outputColumn(2, insertAt), safe(feature.moduleLevel1()));
        set(row, outputColumn(3, insertAt), safe(feature.moduleLevel2()));
        set(row, insertAt, safe(feature.moduleLevel3()));
        set(row, insertAt + 1, safe(feature.moduleLevel4()));
        set(row, outputColumn(4, insertAt), safe(feature.originalDescription()));
        set(row, outputColumn(5, insertAt), safe(feature.countingItemName()));
        set(row, outputColumn(6, insertAt), safe(feature.functionCategory()));
        setFormula(row, outputColumn(7, insertAt), shiftedFormula(formulas, 7, targetExcelRow));
        set(row, outputColumn(8, insertAt), toChineseLevel(feature.reuseLevel()));
        set(row, outputColumn(9, insertAt), toChineseModification(feature.modificationType()));
        setFormula(row, outputColumn(10, insertAt), shiftedFormula(formulas, 10, targetExcelRow));
        setFormula(row, outputColumn(11, insertAt), shiftedFormula(formulas, 11, targetExcelRow));
        String note = feature.included() != null && !feature.included() ? "不计入功能点" : safe(feature.remark());
        set(row, outputColumn(12, insertAt), note);
    }

    private String shiftedFormula(FormulaPrototype[] formulas, int column, int targetExcelRow) {
        FormulaPrototype prototype = formulas[column];
        if (prototype == null) throw new IllegalStateException("模板缺少公式列: " + column);
        String formula = shiftReferencedColumns(prototype.formula());
        if (prototype.sourceExcelRow() == targetExcelRow) return formula;
        return formula.replaceAll("(?<![A-Za-z0-9_])([A-Z]{1,3})(\\$?)" + prototype.sourceExcelRow() + "(?![0-9])",
                "$1$2" + targetExcelRow);
    }

    private void writeStandardTotals(Row total, EstimationEngine.Result result, List<List<FeatureInput>> batches, int batch, int insertAt) {
        if (batch > 0) {
            int last = 5 + batches.get(batch).size();
            setFormula(total, outputColumn(8, insertAt), "SUM(J6:J" + last + ")");
            setFormula(total, outputColumn(11, insertAt), "SUM(N6:N" + last + ")");
            setFormula(total, outputColumn(12, insertAt), "SUM(O6:O" + last + ")");
            return;
        }
        set(total, outputColumn(8, insertAt), result.ufpTotal().doubleValue());
        set(total, outputColumn(11, insertAt), result.usTotal().doubleValue());
        set(total, outputColumn(12, insertAt), result.itemResults().stream().mapToDouble(item -> item.amountYuanMedian().doubleValue()).sum());
    }

    private void writeModificationTotals(Row total, List<Sheet> sheets, List<List<FeatureInput>> batches, int batch, int insertAt) {
        setFormula(total, outputColumn(7, insertAt), modificationTotalFormula(sheets, batches, batch, "J"));
        setFormula(total, outputColumn(10, insertAt), modificationTotalFormula(sheets, batches, batch, "M"));
        setFormula(total, outputColumn(11, insertAt), modificationTotalFormula(sheets, batches, batch, "N"));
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

    private int outputColumn(int baseColumn, int insertAt) {
        return baseColumn < insertAt ? baseColumn : baseColumn + 2;
    }

    private String shiftReferencedColumns(String formula) {
        return java.util.regex.Pattern.compile("(?<![A-Za-z0-9_!'])(\\$?)([GHIJ])(?![A-Z_])")
                .matcher(formula)
                .replaceAll(match -> match.group(1) + shiftedExcelColumn(match.group(2)));
    }

    private String shiftedExcelColumn(String column) {
        int number = 0;
        for (int index = 0; index < column.length(); index++) number = number * 26 + column.charAt(index) - 'A' + 1;
        number += 2;
        StringBuilder result = new StringBuilder();
        while (number > 0) {
            number--;
            result.insert(0, (char) ('A' + number % 26));
            number /= 26;
        }
        return result.toString();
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

    private void clear(Row row, int column) {
        if (row == null) return;
        Cell cell = row.getCell(column);
        if (cell != null) cell.setBlank();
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

    private record TemplateShape(int columns, int templateColumns, int insertAt, int firstDataRow, int capacity, int dataPrototypeRow,
                                 int totalRow, List<Integer> mergeColumns,
                                 boolean usesModificationFormulas) {}
    private record FormulaPrototype(int sourceExcelRow, String formula) {}
}
