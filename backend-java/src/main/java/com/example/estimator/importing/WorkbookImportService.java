package com.example.estimator.importing;

import com.example.estimator.analysis.FeatureAnalyzer;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class WorkbookImportService {
    private static final Map<String, List<String>> FIELDS = fields();
    private static final List<String> HIERARCHY_FIELDS = List.of(
            "system_name", "subsystem_name", "module_level_1", "module_level_2", "module_level_3", "module_level_4");
    private final DataFormatter formatter = new DataFormatter();
    private final FeatureAnalyzer analyzer = new FeatureAnalyzer();

    public Map<String, Object> inspect(Path path, String sourceName) throws IOException {
        List<Map<String, Object>> sheets = new ArrayList<>();
        try (InputStream stream = Files.newInputStream(path); Workbook workbook = WorkbookFactory.create(stream)) {
            for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
                Sheet sheet = workbook.getSheetAt(index);
                int headerRow = detectHeaderRow(sheet);
                List<String> headers = headerRow == 0 ? List.of() : rowValues(sheet, headerRow - 1);
                Map<String, Integer> suggestion = suggestMapping(headers);
                List<List<String>> samples = new ArrayList<>();
                int start = headerRow == 0 ? 0 : headerRow;
                for (int rowIndex = start; rowIndex <= sheet.getLastRowNum() && samples.size() < 10; rowIndex++) {
                    Row row = sheet.getRow(rowIndex);
                    if (row != null) samples.add(rowValues(sheet, rowIndex));
                }
                Map<String, Object> preview = new LinkedHashMap<>();
                preview.put("sheetName", sheet.getSheetName());
                preview.put("sheetIndex", index);
                preview.put("maxRow", sheet.getLastRowNum() + 1);
                preview.put("maxColumn", Math.max(0, sheet.getRow(0) == null ? 0 : sheet.getRow(0).getLastCellNum()));
                preview.put("detectedHeaderRow", headerRow);
                preview.put("headers", headers);
                preview.put("templateId", detectTemplate(headers));
                preview.put("suggestedMapping", suggestion);
                preview.put("sampleRows", samples);
                sheets.add(preview);
            }
        } catch (Exception exception) {
            if (exception instanceof IOException io) throw io;
            throw new IllegalArgumentException("无法读取工作簿，请确认文件未损坏且格式正确", exception);
        }
        return Map.of("sourceName", sourceName, "sheets", sheets);
    }

    public List<Map<String, Object>> extract(Path path, String sheetName, int headerRow,
                                              Map<String, Integer> mapping) throws IOException {
        if (headerRow < 1) throw new IllegalArgumentException("表头行号必须大于 0");
        if (mapping == null || mapping.isEmpty()) throw new IllegalArgumentException("请至少映射一个字段");
        for (String field : mapping.keySet()) {
            if (!FIELDS.containsKey(field)) throw new IllegalArgumentException("不支持的映射字段: " + field);
        }
        List<Map<String, Object>> records = new ArrayList<>();
        try (InputStream stream = Files.newInputStream(path); Workbook workbook = WorkbookFactory.create(stream)) {
            Sheet sheet = workbook.getSheet(sheetName);
            if (sheet == null) throw new IllegalArgumentException("选择的工作表不存在");
            for (int rowIndex = headerRow; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null) continue;
                Map<String, Object> record = new LinkedHashMap<>();
                record.put("source_row", rowIndex + 1);
                boolean hasData = false;
                for (Map.Entry<String, Integer> entry : mapping.entrySet()) {
                    Integer column = entry.getValue();
                    if (column == null || column < 1) throw new IllegalArgumentException("列映射编号无效");
                    String value = cellValue(sheet, rowIndex, column - 1);
                    record.put(entry.getKey(), value.isEmpty() ? null : value);
                    hasData |= !directCellValue(row, column - 1).isEmpty();
                }
                if (hasData) records.add(record);
            }
        }
        inheritHierarchy(records, mapping.keySet());
        analyzer.analyze(records);
        return records;
    }

    private void inheritHierarchy(List<Map<String, Object>> records, java.util.Set<String> mappedFields) {
        Map<String, String> carried = new LinkedHashMap<>();
        for (Map<String, Object> record : records) {
            boolean compatible = true;
            for (int level = 0; level < HIERARCHY_FIELDS.size(); level++) {
                String field = HIERARCHY_FIELDS.get(level);
                if (!mappedFields.contains(field)) {
                    compatible = false;
                    continue;
                }
                String explicit = valueOf(record.get(field));
                String previous = carried.get(field);
                if (!explicit.isEmpty()) {
                    if (previous != null && !previous.equals(explicit)) clearLevelsBelow(carried, level);
                    carried.put(field, explicit);
                    compatible = true;
                } else if (compatible && previous != null) {
                    record.put(field, previous);
                } else {
                    compatible = false;
                }
            }
        }
    }

    private String valueOf(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private void clearLevelsBelow(Map<String, String> carried, int level) {
        for (int deeper = level + 1; deeper < HIERARCHY_FIELDS.size(); deeper++) {
            carried.remove(HIERARCHY_FIELDS.get(deeper));
        }
    }

    private int detectHeaderRow(Sheet sheet) {
        int bestRow = 0;
        int bestScore = 0;
        for (int rowIndex = 0; rowIndex < Math.min(sheet.getLastRowNum() + 1, 30); rowIndex++) {
            List<String> values = rowValues(sheet, rowIndex);
            int score = 0;
            for (String value : values) {
                if (FIELDS.values().stream().flatMap(List::stream).anyMatch(alias -> alias.equals(normalize(value)))) {
                    score++;
                }
            }
            if (score > bestScore) {
                bestRow = rowIndex + 1;
                bestScore = score;
            }
        }
        return bestScore >= 2 ? bestRow : 0;
    }

    private Map<String, Integer> suggestMapping(List<String> headers) {
        Map<String, Integer> mapping = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> field : FIELDS.entrySet()) {
            for (int index = 0; index < headers.size(); index++) {
                if (field.getValue().contains(normalize(headers.get(index)))) {
                    mapping.put(field.getKey(), index + 1);
                    break;
                }
            }
        }
        return mapping;
    }

    private String detectTemplate(List<String> headers) {
        boolean hasModificationType = headers.stream().map(this::normalize).anyMatch("修改类型"::equals);
        return hasModificationType ? "modification" : "standard";
    }

    private List<String> rowValues(Sheet sheet, int rowIndex) {
        Row row = sheet.getRow(rowIndex);
        if (row == null) return List.of();
        int count = Math.max(0, row.getLastCellNum());
        List<String> values = new ArrayList<>(count);
        for (int column = 0; column < count; column++) {
            values.add(cellValue(sheet, rowIndex, column));
        }
        return values;
    }

    private String cellValue(Sheet sheet, int rowIndex, int columnIndex) {
        String direct = directCellValue(sheet.getRow(rowIndex), columnIndex);
        if (!direct.isEmpty()) return direct;
        for (CellRangeAddress region : sheet.getMergedRegions()) {
            if (region.isInRange(rowIndex, columnIndex)) {
                return directCellValue(sheet.getRow(region.getFirstRow()), region.getFirstColumn());
            }
        }
        return "";
    }

    private String directCellValue(Row row, int columnIndex) {
        if (row == null) return "";
        return formatter.formatCellValue(row.getCell(columnIndex)).trim();
    }

    private String normalize(String value) {
        return value == null ? "" : value.replace("\n", "").replace("\r", "").trim();
    }

    private static Map<String, List<String>> fields() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        result.put("system_name", List.of("系统"));
        result.put("subsystem_name", List.of("子系统"));
        result.put("module_level_1", List.of("一级功能模块", "一级模块"));
        result.put("module_level_2", List.of("二级功能模块", "二级模块"));
        result.put("module_level_3", List.of("三级功能模块", "三级模块"));
        result.put("module_level_4", List.of("四级功能模块", "四级模块"));
        result.put("original_description", List.of("功能项描述", "功能描述", "描述"));
        result.put("counting_item_name", List.of("功能点计数项名称", "计数项名称", "功能点名称"));
        result.put("function_category", List.of("类别", "功能类别"));
        result.put("complexity_level", List.of("复杂程度", "复杂度"));
        result.put("reuse_level", List.of("复用度系数", "复用程度", "复用度", "重用程度"));
        result.put("modification_type", List.of("修改类型", "变更类型"));
        result.put("remark", List.of("备注"));
        return Map.copyOf(result);
    }
}
