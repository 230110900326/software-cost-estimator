package com.example.estimator.importing;

import com.example.estimator.analysis.FeatureAnalyzer;
import com.example.estimator.analysis.FunctionItemSplitter;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Comparator;

@Service
public class WorkbookImportService {
    private static final Map<String, List<String>> FIELDS = fields();
    private static final List<String> HIERARCHY_FIELDS = List.of(
            "system_name", "subsystem_name", "module_level_1", "module_level_2", "module_level_3", "module_level_4");
    private final DataFormatter formatter = new DataFormatter();
    private final FeatureAnalyzer analyzer = new FeatureAnalyzer();
    private FunctionItemSplitter splitter = new FunctionItemSplitter();

    @Autowired
    void setSplitter(FunctionItemSplitter splitter) { this.splitter = splitter; }

    public Map<String, Object> inspect(Path path, String sourceName) throws IOException {
        if (sourceName.toLowerCase().endsWith(".docx")) return inspectDocx(path, sourceName);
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
                preview.put("detectedDataStartRow", headerRow == 0 ? 1 : headerRow + 1);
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
        return extract(path, sheetName, headerRow, headerRow + 1, mapping);
    }

    public List<Map<String, Object>> extract(Path path, String sheetName, int headerRow, int dataStartRow,
                                              Map<String, Integer> mapping) throws IOException {
        if (headerRow < 1) throw new IllegalArgumentException("表头行号必须大于 0");
        if (dataStartRow < 1 || dataStartRow <= headerRow) {
            throw new IllegalArgumentException("数据起始行必须大于表头行");
        }
        if (mapping == null || mapping.isEmpty()) throw new IllegalArgumentException("请至少映射一个字段");
        for (String field : mapping.keySet()) {
            if (!FIELDS.containsKey(field)) throw new IllegalArgumentException("不支持的映射字段: " + field);
        }
        if (sheetName != null && sheetName.startsWith("Word表格 ")) {
            return extractDocx(path, sheetName, headerRow, dataStartRow, mapping);
        }
        List<Map<String, Object>> records = new ArrayList<>();
        try (InputStream stream = Files.newInputStream(path); Workbook workbook = WorkbookFactory.create(stream)) {
            Sheet sheet = workbook.getSheet(sheetName);
            if (sheet == null) throw new IllegalArgumentException("选择的工作表不存在");
            for (int rowIndex = dataStartRow - 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null) continue;
                Map<String, Object> record = new LinkedHashMap<>();
                record.put("source_row", rowIndex + 1);
                record.put("source_location", cellLocation(sheetName, rowIndex,
                        mapping.values().stream().filter(java.util.Objects::nonNull).min(Integer::compareTo).orElse(1)));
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
        return splitter.split(records);
    }

    private Map<String, Object> inspectDocx(Path path, String sourceName) throws IOException {
        List<Map<String, Object>> previews = new ArrayList<>();
        try (InputStream stream = Files.newInputStream(path); XWPFDocument document = new XWPFDocument(stream)) {
            for (int index = 0; index < document.getTables().size(); index++) {
                List<List<String>> rows = docxRows(document.getTables().get(index));
                int headerRow = detectDocxHeaderRow(rows);
                List<String> headers = headerRow == 0 ? List.of() : padded(rows.get(headerRow - 1));
                Map<String, Integer> suggestion = suggestDocxMapping(headers);
                int mappingScore = suggestion.size() + (suggestion.containsKey("system_name") ? 2 : 0)
                        + (suggestion.containsKey("original_description") ? 2 : 0);
                List<List<String>> samples = new ArrayList<>();
                for (int rowIndex = headerRow; rowIndex < rows.size() && samples.size() < 10; rowIndex++) {
                    if (!isTotalRow(rows.get(rowIndex))) samples.add(padded(rows.get(rowIndex)));
                }
                Map<String, Object> preview = new LinkedHashMap<>();
                preview.put("sheetName", "Word表格 " + (index + 1));
                preview.put("title", tableTitle(headers, index + 1));
                preview.put("sheetIndex", index);
                preview.put("sourceType", "docx");
                preview.put("maxRow", rows.size());
                preview.put("maxColumn", rows.stream().mapToInt(List::size).max().orElse(0));
                preview.put("detectedHeaderRow", headerRow);
                preview.put("detectedDataStartRow", headerRow == 0 ? 1 : headerRow + 1);
                preview.put("headers", headers);
                preview.put("templateId", "standard");
                preview.put("suggestedMapping", suggestion);
                preview.put("sampleRows", samples);
                preview.put("mappingScore", mappingScore);
                previews.add(preview);
            }
        } catch (Exception exception) {
            if (exception instanceof IOException io) throw io;
            throw new IllegalArgumentException("无法读取 Word 技术方案，请确认文档为有效的 .docx 文件", exception);
        }
        previews.sort(Comparator.comparingInt((Map<String, Object> item) -> (Integer) item.get("mappingScore")).reversed());
        for (Map<String, Object> preview : previews) preview.remove("mappingScore");
        return Map.of("sourceName", sourceName, "sheets", previews);
    }

    private List<Map<String, Object>> extractDocx(Path path, String sheetName, int headerRow, int dataStartRow,
                                                   Map<String, Integer> mapping) throws IOException {
        int tableIndex;
        try {
            tableIndex = Integer.parseInt(sheetName.substring("Word表格 ".length()).trim()) - 1;
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Word 表格编号无效");
        }
        try (InputStream stream = Files.newInputStream(path); XWPFDocument document = new XWPFDocument(stream)) {
            if (tableIndex < 0 || tableIndex >= document.getTables().size()) {
                throw new IllegalArgumentException("选择的 Word 表格不存在");
            }
            List<List<String>> rows = docxRows(document.getTables().get(tableIndex));
            if (headerRow < 1 || headerRow > rows.size()) throw new IllegalArgumentException("表头行号无效");
            if (dataStartRow <= headerRow || dataStartRow > rows.size() + 1) {
                throw new IllegalArgumentException("数据起始行无效");
            }
            List<Map<String, Object>> records = new ArrayList<>();
            for (int rowIndex = dataStartRow - 1; rowIndex < rows.size(); rowIndex++) {
                List<String> row = rows.get(rowIndex);
                if (isTotalRow(row)) continue;
                Map<String, Object> record = new LinkedHashMap<>();
                record.put("source_row", rowIndex + 1);
                int firstColumn = mapping.values().stream().filter(java.util.Objects::nonNull)
                        .min(Integer::compareTo).orElse(1);
                record.put("source_location", sheetName + "!" + columnName(Math.max(1, firstColumn)) + (rowIndex + 1));
                boolean hasData = false;
                for (Map.Entry<String, Integer> entry : mapping.entrySet()) {
                    Integer column = entry.getValue();
                    if (column == null || column < 1) throw new IllegalArgumentException("列映射编号无效");
                    String value = column - 1 < row.size() ? row.get(column - 1).trim() : "";
                    record.put(entry.getKey(), value.isEmpty() ? null : value);
                    hasData |= !value.isEmpty();
                }
                if (hasData) records.add(record);
            }
            inheritHierarchy(records, mapping.keySet());
            analyzer.analyze(records);
            return splitter.split(records);
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            if (exception instanceof IOException io) throw io;
            throw new IllegalArgumentException("无法读取 Word 技术方案", exception);
        }
    }

    private List<List<String>> docxRows(XWPFTable table) {
        List<List<String>> rows = new ArrayList<>();
        for (var row : table.getRows()) {
            List<String> values = new ArrayList<>();
            for (var cell : row.getTableCells()) {
                values.add(cell.getText().replace('\u00a0', ' ').replaceAll("\\s+", " ").trim());
            }
            rows.add(values);
        }
        return rows;
    }

    private String cellLocation(String sheetName, int zeroBasedRow, int oneBasedColumn) {
        return sheetName + "!" + columnName(oneBasedColumn) + (zeroBasedRow + 1);
    }

    private String columnName(int oneBasedColumn) {
        StringBuilder name = new StringBuilder();
        int value = Math.max(1, oneBasedColumn);
        while (value > 0) {
            value--;
            name.insert(0, (char) ('A' + value % 26));
            value /= 26;
        }
        return name.toString();
    }

    private int detectDocxHeaderRow(List<List<String>> rows) {
        int bestRow = 0;
        int bestScore = 0;
        for (int rowIndex = 0; rowIndex < Math.min(rows.size(), 10); rowIndex++) {
            int score = 0;
            for (String value : rows.get(rowIndex)) {
                if (FIELDS.values().stream().flatMap(List::stream).anyMatch(alias -> alias.equals(normalize(value)))) score++;
            }
            if (score > bestScore) {
                bestScore = score;
                bestRow = rowIndex + 1;
            }
        }
        return bestScore >= 2 ? bestRow : 0;
    }

    private Map<String, Integer> suggestDocxMapping(List<String> headers) {
        Map<String, Integer> mapping = new LinkedHashMap<>(suggestMapping(headers));
        if (!mapping.containsKey("counting_item_name") && mapping.containsKey("module_level_2")) {
            mapping.put("counting_item_name", mapping.get("module_level_2"));
        }
        return mapping;
    }

    private boolean isTotalRow(List<String> row) {
        String first = row.isEmpty() ? "" : row.get(0).trim();
        if (first.equals("合计")) return true;
        boolean markedTotalInLeadingColumns = row.stream().limit(5).map(this::normalize).anyMatch("合计"::equals);
        if (markedTotalInLeadingColumns && !first.matches("\\d+")) return true;
        List<String> values = row.stream().map(this::normalize).filter(value -> !value.isEmpty()).distinct().toList();
        return values.size() == 1 && values.get(0).equals("合计");
    }

    private List<String> padded(List<String> values) {
        return values == null ? List.of() : new ArrayList<>(values);
    }

    private String tableTitle(List<String> headers, int index) {
        boolean investment = headers.stream().map(this::normalize).anyMatch(value -> value.contains("主要功能和性能"));
        return investment ? "项目建设软件投资总表" : "Word 文档表格 " + index;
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
        if (!mapping.containsKey("counting_item_name") && mapping.containsKey("module_level_2")) {
            mapping.put("counting_item_name", mapping.get("module_level_2"));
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
        result.put("original_description", List.of("功能项描述", "功能描述", "主要功能和性能", "主要功能", "描述"));
        result.put("counting_item_name", List.of("功能点计数项名称", "计数项名称", "功能点名称"));
        result.put("function_category", List.of("类别", "功能类别"));
        result.put("complexity_level", List.of("复杂程度", "复杂度"));
        result.put("reuse_level", List.of("复用度系数", "复用程度", "复用度", "重用程度"));
        result.put("modification_type", List.of("修改类型", "变更类型", "建设性质"));
        result.put("remark", List.of("备注"));
        return Map.copyOf(result);
    }
}
