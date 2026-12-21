package com.example.estimator.reporting;

import com.example.estimator.api.ApiDtos.FeatureInput;
import com.example.estimator.domain.EstimationEngine;
import com.example.estimator.domain.StandardRules;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDataValidation;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDataValidations;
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
            result.put("distributedProcessingOptions", readChoices(rules, 19, 21, 8, 9));
            result.put("performanceOptions", readChoices(rules, 22, 24, 8, 9));
            result.put("reliabilityOptions", readChoices(rules, 25, 27, 8, 9));
            result.put("multipleSitesOptions", readChoices(rules, 28, 30, 8, 9));
            result.put("integrityFactors", readChoices(rules, 45, 47, 8, 9));
            result.put("teamFactors", readChoices(rules, 40, 42, 8, 9));
            result.put("productivityMedianHoursPerFp", costs.getRow(5).getCell(2).getNumericCellValue());
            result.put("hoursPerPersonMonth", 165.36);
            result.put("costPerPersonMonthWan", 1.2);
            return result;
        }
    }

    public byte[] write(String template, String projectName, List<FeatureInput> features,
                        EstimationEngine.Result result, EstimationEngine.Parameters parameters) throws Exception {
        if (template.equals("standard")) return writeStandard(projectName, features, result, parameters);
        if (template.equals("modification")) return writeModification(projectName, features, parameters);
        throw new IllegalArgumentException("请选择有效的评估模板");
    }

    private byte[] writeStandard(String projectName, List<FeatureInput> features,
                                 EstimationEngine.Result result, EstimationEngine.Parameters parameters) throws Exception {
        return writeWorkbook("templates/standard-template.xlsx", projectName, features, result, parameters,
                new TemplateShape(16, 14, 5, 5, 166, 167, List.of(1, 2, 3, 4, 5, 6, 7), false));
    }

    private byte[] writeModification(String projectName, List<FeatureInput> features,
                                     EstimationEngine.Parameters parameters) throws Exception {
        return writeWorkbook("templates/modification-template.xlsx", projectName, features, null, parameters,
                new TemplateShape(15, 13, 4, 5, 246, 248, List.of(1, 2, 3, 4, 5, 6), true));
    }

    private byte[] writeWorkbook(String resourceName, String projectName, List<FeatureInput> features,
                                 EstimationEngine.Result result, EstimationEngine.Parameters parameters,
                                 TemplateShape shape) throws Exception {
        try (InputStream input = new ClassPathResource(resourceName).getInputStream();
             Workbook workbook = WorkbookFactory.create(input);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet main = workbook.getSheet(DETAIL_SHEET);
            if (main == null) throw new IllegalStateException("模板缺少规模估算工作表");
            var sourceWorksheet = ((XSSFSheet) main).getCTWorksheet();
            CTDataValidations templateValidations = sourceWorksheet.isSetDataValidations()
                    ? (CTDataValidations) sourceWorksheet.getDataValidations().copy() : null;
            if (shape.usesModificationFormulas()) applyModificationParameters(workbook, parameters);
            else applyStandardParameters(workbook, parameters);
            if (!shape.usesModificationFormulas()) applyStandardLookupTable(workbook);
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
            Map<String, EstimationEngine.ItemResult> calculated = new HashMap<>();
            if (result != null) result.itemResults().forEach(item -> calculated.put(item.id(), item));
            if (features.size() > SpreadsheetVersion.EXCEL2007.getMaxRows() - shape.firstDataRow() - 1)
                throw new IllegalArgumentException("功能项数量超过 Excel 单张工作表可容纳的行数");
            for (int index = 0; index < features.size(); index++) {
                Row row = main.createRow(shape.firstDataRow() + index);
                row.setHeight(dataHeight);
                styleRow(row, shape.columns(), dataStyles);
                FeatureInput feature = features.get(index);
                if (shape.usesModificationFormulas()) writeModificationRow(row, feature, dataFormulas, shape.insertAt());
                else writeStandardRow(row, index, feature, calculated.get(feature.id()), dataFormulas, shape.insertAt());
            }
            mergeHierarchy(main, shape.firstDataRow(), features.size(), shape.mergeColumns());
            applyDataValidations((XSSFSheet) main, templateValidations, shape, features.size());

            int totalIndex = Math.max(shape.totalRow(), shape.firstDataRow() + features.size());
            Row total = main.createRow(totalIndex);
            total.setHeight(totalHeight);
            styleRow(total, shape.columns(), totalStyles);
            set(total, 0, "合计");
            if (shape.usesModificationFormulas()) writeModificationTotals(total, features.size(), shape.insertAt());
            else writeStandardTotals(total, features.size(), shape.insertAt());

            if (!shape.usesModificationFormulas()) {
                clear(main.getRow(3), 12);
                String amountColumn = excelColumn(outputColumn(12, shape.insertAt()));
                setFormula(main.getRow(3), outputColumn(12, shape.insertAt()),
                        totalFormula(amountColumn, features.size()));
            }
            retargetTotalReference(workbook, shape, totalIndex);
            var coreProperties = ((XSSFWorkbook) workbook).getProperties().getCoreProperties();
            coreProperties.setTitle(projectName == null || projectName.isBlank() ? "软件造价评估" : projectName);
            coreProperties.setSubjectProperty(StandardRules.CODE + " " + StandardRules.TITLE);
            coreProperties.setKeywords("GB/T 42449-2023; ISO/IEC 20926:2009; IFPUG; 功能规模测量");
            coreProperties.setDescription("功能规模测量遵循 " + StandardRules.CODE
                    + (shape.usesModificationFormulas() ? "；本模板使用本地化复用/修改计价调整，结果标识 "
                    + StandardRules.LOCAL_ADAPTATION_LABEL : "；结果标识 " + StandardRules.REPORT_LABEL));
            Sheet rulesSheet = workbook.getSheet(RULE_SHEET);
            if (rulesSheet != null) {
                Row standardRow = rulesSheet.getRow(1);
                if (standardRow == null) standardRow = rulesSheet.createRow(1);
                standardRow.getCell(2, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK).setCellValue(
                        shape.usesModificationFormulas()
                                ? "标准依据：" + StandardRules.CODE + "（本地化调整模板，" + StandardRules.LOCAL_ADAPTATION_LABEL + "）"
                                : "执行标准：" + StandardRules.CODE + "（" + StandardRules.REPORT_LABEL + "）");
            }
            var calcPr = ((XSSFWorkbook) workbook).getCTWorkbook().getCalcPr();
            if (calcPr != null) calcPr.setFullPrecision(true);
            workbook.setForceFormulaRecalculation(true);
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private void retargetTotalReference(Workbook workbook, TemplateShape shape, int totalIndex) {
        Sheet costs = workbook.getSheet("开发费用估算");
        if (costs == null) return;
        int usColumn = outputColumn(shape.usesModificationFormulas() ? 10 : 11, shape.insertAt());
        setFormula(costs.getRow(0), 2, DETAIL_SHEET + "!" + excelColumn(usColumn) + (totalIndex + 1));
    }

    private void writeStandardRow(Row row, int index, FeatureInput feature, EstimationEngine.ItemResult item,
                                  FormulaPrototype[] formulas, int insertAt) {
        int targetExcelRow = row.getRowNum() + 1;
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
            setFormula(row, outputColumn(8, insertAt), standardUfpFormula(targetExcelRow, insertAt));
            set(row, outputColumn(9, insertAt), toChineseLevel(item.complexity()));
            set(row, outputColumn(10, insertAt), toChineseLevel(item.reuse()));
            setFormula(row, outputColumn(11, insertAt), shiftedFormula(formulas, 11, targetExcelRow));
            setFormula(row, outputColumn(12, insertAt), shiftedFormula(formulas, 12, targetExcelRow));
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

    private void writeStandardTotals(Row total, int count, int insertAt) {
        String ufpColumn = excelColumn(outputColumn(8, insertAt));
        String usColumn = excelColumn(outputColumn(11, insertAt));
        String amountColumn = excelColumn(outputColumn(12, insertAt));
        setFormula(total, outputColumn(8, insertAt), totalFormula(ufpColumn, count));
        setFormula(total, outputColumn(11, insertAt), totalFormula(usColumn, count));
        setFormula(total, outputColumn(12, insertAt), totalFormula(amountColumn, count));
    }

    private String totalFormula(String column, int count) {
        return count == 0 ? "0" : "SUM(" + column + "6:" + column + (5 + count) + ")";
    }

    private String standardUfpFormula(int excelRow, int insertAt) {
        String category = excelColumn(outputColumn(7, insertAt)) + excelRow;
        String complexity = excelColumn(outputColumn(9, insertAt)) + excelRow;
        return "_xlfn.IFS(" + category + "=\"ILF\",_xlfn.IFS(" + complexity + "=\"低\",7," + complexity
                + "=\"中\",10," + complexity + "=\"高\",15),"
                + category + "=\"EIF\",_xlfn.IFS(" + complexity + "=\"低\",5," + complexity
                + "=\"中\",7," + complexity + "=\"高\",10),"
                + category + "=\"EI\",_xlfn.IFS(" + complexity + "=\"低\",3," + complexity
                + "=\"中\",4," + complexity + "=\"高\",6),"
                + category + "=\"EO\",_xlfn.IFS(" + complexity + "=\"低\",4," + complexity
                + "=\"中\",5," + complexity + "=\"高\",7),"
                + category + "=\"EQ\",_xlfn.IFS(" + complexity + "=\"低\",3," + complexity
                + "=\"中\",4," + complexity + "=\"高\",6),TRUE,\"\")";
    }

    private void applyStandardParameters(Workbook workbook, EstimationEngine.Parameters parameters) {
        if (parameters == null) return;
        EstimationEngine.Parameters defaults = EstimationEngine.Parameters.defaults();
        if (parameters.stageFactor().compareTo(defaults.stageFactor()) == 0
                && parameters.applicationFactor().compareTo(defaults.applicationFactor()) == 0
                && parameters.languageFactor().compareTo(defaults.languageFactor()) == 0
                && parameters.productivityMedianHoursPerFp().compareTo(defaults.productivityMedianHoursPerFp()) == 0
                && parameters.hoursPerPersonMonth().compareTo(defaults.hoursPerPersonMonth()) == 0
                && parameters.costPerPersonMonthWan().compareTo(defaults.costPerPersonMonthWan()) == 0
                && parameters.lowProductivityMultiplier().compareTo(defaults.lowProductivityMultiplier()) == 0
                && parameters.highProductivityMultiplier().compareTo(defaults.highProductivityMultiplier()) == 0
                && parameters.distributedProcessing() == 0 && parameters.performance() == 0
                && parameters.reliability() == 0 && parameters.multipleSites() == 0
                && parameters.integrityFactor().compareTo(BigDecimal.ONE) == 0
                && parameters.teamFactor().compareTo(BigDecimal.ONE) == 0) return;
        Sheet features = workbook.getSheet("项目特征");
        Sheet costs = workbook.getSheet("开发费用估算");
        Sheet rules = workbook.getSheet(RULE_SHEET);
        if (features == null || costs == null || rules == null) return;
        String stageLabel = factorLabel(rules, 50, 53, 8, 9, parameters.stageFactor());
        setCellText(features, 0, 2, stageLabel);
        if (!templateFactorExists(rules, 50, 53, 9, parameters.stageFactor())) {
            setCellNumber(features, 0, 3, parameters.stageFactor());
        }
        String applicationLabel = factorLabel(rules, 9, 16, 7, 9, parameters.applicationFactor());
        setCellText(features, 1, 2, applicationLabel);
        if (!templateFactorExists(rules, 9, 16, 9, parameters.applicationFactor())) {
            setCellNumber(features, 1, 3, parameters.applicationFactor());
        }
        applyCharacteristics(features, rules, parameters);
        setCellNumber(costs, 5, 2, parameters.productivityMedianHoursPerFp());
        setCellNumber(costs, 10, 2, parameters.nonFunctionalFactor().multiply(parameters.integrityFactor())
                .multiply(parameters.languageFactor()).multiply(parameters.teamFactor()));
        setCellText(costs, 10, 3, "开发语言及项目特征综合调整系数");
        setCellNumber(costs, 14, 2, parameters.hoursPerPersonMonth());
        setCellNumber(costs, 15, 2, parameters.costPerPersonMonthWan());
        setFormula(costs.getRow(4), 2, "C6*" + parameters.lowProductivityMultiplier().toPlainString());
        setFormula(costs.getRow(6), 2, "C6*" + parameters.highProductivityMultiplier().toPlainString());
    }

    private void applyModificationParameters(Workbook workbook, EstimationEngine.Parameters parameters) {
        if (parameters == null) return;
        Sheet features = workbook.getSheet("项目特征");
        Sheet costs = workbook.getSheet("开发费用估算");
        Sheet rules = workbook.getSheet(RULE_SHEET);
        if (features == null || costs == null || rules == null) return;
        setCellText(features, 0, 2, factorLabel(rules, 50, 53, 8, 9, parameters.stageFactor()));
        setCellNumber(features, 0, 3, parameters.stageFactor());
        setCellText(features, 1, 2, factorLabel(rules, 9, 16, 7, 9, parameters.applicationFactor()));
        setCellNumber(features, 1, 3, parameters.applicationFactor());
        applyCharacteristics(features, rules, parameters);
        setCellNumber(costs, 4, 2, parameters.productivityMedianHoursPerFp());
        setFormula(costs.getRow(3), 2, "C5*" + parameters.lowProductivityMultiplier().toPlainString());
        setFormula(costs.getRow(5), 2, "C5*" + parameters.highProductivityMultiplier().toPlainString());
        for (int row = 6; row <= 8; row++) setFormula(costs.getRow(row), 2, "C3*C" + (row - 2));
        setCellNumber(costs, 9, 2, parameters.applicationFactor());
        setCellNumber(costs, 10, 2, parameters.nonFunctionalFactor());
        setCellNumber(costs, 11, 2, parameters.integrityFactor());
        setCellNumber(costs, 12, 2, parameters.languageFactor());
        setCellNumber(costs, 13, 2, parameters.teamFactor());
        setFormula(costs.getRow(2), 2, "C1*C2*C10*C11*C12*C13*C14");
        for (int row = 14; row <= 16; row++) setFormula(costs.getRow(row), 2, "C" + (row - 7));
        setCellNumber(costs, 17, 2, parameters.costPerPersonMonthWan());
        for (int row = 18; row <= 20; row++)
            setFormula(costs.getRow(row), 2, "C" + (row - 3) + "/" + parameters.hoursPerPersonMonth().toPlainString() + "*C18");
    }

    private void applyCharacteristics(Sheet features, Sheet rules, EstimationEngine.Parameters parameters) {
        int[] scores = {parameters.distributedProcessing(), parameters.performance(),
                parameters.reliability(), parameters.multipleSites()};
        int[] firstRows = {19, 22, 25, 28};
        for (int index = 0; index < scores.length; index++) {
            BigDecimal score = BigDecimal.valueOf(scores[index]);
            setCellText(features, index + 2, 2, factorLabel(rules, firstRows[index], firstRows[index] + 2, 8, 9, score));
            setCellNumber(features, index + 2, 3, score);
        }
        setCellText(features, 6, 2, factorLabel(rules, 45, 47, 8, 9, parameters.integrityFactor()));
        setCellNumber(features, 6, 3, parameters.integrityFactor());
        setCellText(features, 7, 2, factorLabel(rules, 34, 36, 8, 9, parameters.languageFactor()));
        setCellNumber(features, 7, 3, parameters.languageFactor());
        setCellText(features, 8, 2, factorLabel(rules, 40, 42, 8, 9, parameters.teamFactor()));
        setCellNumber(features, 8, 3, parameters.teamFactor());
    }

    /** Enforces Table 2 / Table 8 weights in the visible UFP/US lookup table used by SUMIFS. */
    private void applyStandardLookupTable(Workbook workbook) {
        Sheet costs = workbook.getSheet("开发费用估算");
        if (costs == null) return;
        Row header = costs.getRow(30);
        if (header == null || !"类别".equals(stringValue(header.getCell(0)))) return;
        for (int rowIndex = 31; rowIndex <= costs.getLastRowNum(); rowIndex++) {
            Row row = costs.getRow(rowIndex);
            if (row == null) continue;
            String type = stringValue(row.getCell(0)).toUpperCase();
            String complexity = stringValue(row.getCell(2));
            String reuse = stringValue(row.getCell(3));
            if (!StandardRules.isType(type) || complexity.isBlank() || reuse.isBlank()) continue;
            String level;
            double reuseMultiplier;
            try {
                level = StandardRules.normalizeLevel(complexity);
                reuseMultiplier = switch (reuse) {
                    case "高" -> 1.0 / 3.0;
                    case "中" -> 2.0 / 3.0;
                    case "低" -> 1.0;
                    default -> Double.NaN;
                };
            } catch (RuntimeException exception) {
                continue;
            }
            if (!Double.isFinite(reuseMultiplier)) continue;
            BigDecimal weight = StandardRules.weight(type, level);
            row.getCell(1, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK).setCellValue(weight.doubleValue());
            double us = BigDecimal.valueOf(weight.doubleValue() * reuseMultiplier)
                    .setScale(2, java.math.RoundingMode.HALF_UP).doubleValue();
            row.getCell(4, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK).setCellValue(us);
        }
    }

    private void setCellNumber(Sheet sheet, int zeroBasedRow, int zeroBasedColumn, BigDecimal value) {
        Row row = sheet.getRow(zeroBasedRow);
        if (row == null) row = sheet.createRow(zeroBasedRow);
        row.getCell(zeroBasedColumn, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK).setCellValue(value.doubleValue());
    }

    private void setCellText(Sheet sheet, int zeroBasedRow, int zeroBasedColumn, String value) {
        Row row = sheet.getRow(zeroBasedRow);
        if (row == null) row = sheet.createRow(zeroBasedRow);
        row.getCell(zeroBasedColumn, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK).setCellValue(value);
    }

    private String factorLabel(Sheet rules, int firstExcelRow, int lastExcelRow, int labelColumn, int factorColumn,
                               BigDecimal target) {
        for (int rowIndex = firstExcelRow - 1; rowIndex < lastExcelRow; rowIndex++) {
            Row row = rules.getRow(rowIndex);
            if (row == null) continue;
            Cell factorCell = row.getCell(factorColumn - 1);
            Cell labelCell = row.getCell(labelColumn - 1);
            if (factorCell == null || labelCell == null || factorCell.getCellType() != CellType.NUMERIC) continue;
            if (BigDecimal.valueOf(factorCell.getNumericCellValue()).compareTo(target) == 0) return labelCell.toString().trim();
        }
        return target.stripTrailingZeros().toPlainString();
    }

    private boolean templateFactorExists(Sheet rules, int firstExcelRow, int lastExcelRow, int factorColumn,
                                         BigDecimal target) {
        for (int rowIndex = firstExcelRow - 1; rowIndex < lastExcelRow; rowIndex++) {
            Row row = rules.getRow(rowIndex);
            if (row == null) continue;
            Cell factorCell = row.getCell(factorColumn - 1);
            if (factorCell == null || factorCell.getCellType() != CellType.NUMERIC) continue;
            if (BigDecimal.valueOf(factorCell.getNumericCellValue()).compareTo(target) == 0) return true;
        }
        return false;
    }

    private void writeModificationTotals(Row total, int count, int insertAt) {
        setFormula(total, outputColumn(7, insertAt), totalFormula("J", count));
        setFormula(total, outputColumn(10, insertAt), totalFormula("M", count));
        setFormula(total, outputColumn(11, insertAt), totalFormula("N", count));
    }

    private void applyDataValidations(XSSFSheet sheet, CTDataValidations source, TemplateShape shape,
                                      int count) {
        var worksheet = sheet.getCTWorksheet();
        if (worksheet.isSetDataValidations()) worksheet.unsetDataValidations();
        if (source == null) return;
        CTDataValidations mapped = (CTDataValidations) source.copy();
        mapped.setDataValidationArray(new CTDataValidation[0]);
        for (CTDataValidation rule : source.getDataValidationList()) {
            List<String> ranges = new ArrayList<>();
            for (Object reference : rule.getSqref()) {
                for (String address : reference.toString().trim().split("\\s+")) {
                    CellRangeAddress range = CellRangeAddress.valueOf(address);
                    if (range.getFirstRow() < shape.firstDataRow()) {
                        ranges.add(new CellRangeAddress(range.getFirstRow(),
                                Math.min(range.getLastRow(), shape.firstDataRow() - 1),
                                range.getFirstColumn(), range.getLastColumn()).formatAsString());
                    }
                    if (count > 0 && range.getFirstRow() <= shape.firstDataRow()
                            && range.getLastRow() >= shape.firstDataRow()) {
                        ranges.add(new CellRangeAddress(shape.firstDataRow(), shape.firstDataRow() + count - 1,
                                outputColumn(range.getFirstColumn(), shape.insertAt()),
                                outputColumn(range.getLastColumn(), shape.insertAt())).formatAsString());
                    }
                }
            }
            if (!ranges.isEmpty()) {
                CTDataValidation copy = mapped.addNewDataValidation();
                copy.set(rule);
                copy.setSqref(ranges);
            }
        }
        mapped.setCount(mapped.sizeOfDataValidationArray());
        if (mapped.getCount() > 0) worksheet.setDataValidations(mapped);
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
        return java.util.regex.Pattern.compile("(?<![A-Za-z0-9_!'])(\\$?)([GHIJK])(?![A-Z_])")
                .matcher(formula)
                .replaceAll(match -> match.group(1) + shiftedExcelColumn(match.group(2)));
    }

    private String excelColumn(int zeroBasedColumn) {
        StringBuilder name = new StringBuilder();
        int value = Math.max(1, zeroBasedColumn + 1);
        while (value > 0) {
            value--;
            name.insert(0, (char) ('A' + value % 26));
            value /= 26;
        }
        return name.toString();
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

    private record TemplateShape(int columns, int templateColumns, int insertAt, int firstDataRow, int dataPrototypeRow,
                                 int totalRow, List<Integer> mergeColumns,
                                 boolean usesModificationFormulas) {}
    private record FormulaPrototype(int sourceExcelRow, String formula) {}
}
