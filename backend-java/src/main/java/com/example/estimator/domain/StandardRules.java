package com.example.estimator.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Single source of truth for GB/T 42449-2023 / ISO/IEC 20926:2009 IFPUG rules. */
public final class StandardRules {
    public static final String CODE = "GB/T 42449-2023 / ISO/IEC 20926:2009";
    public static final String TITLE = "系统与软件工程 功能规模测量 IFPUG 方法";
    public static final String REPORT_LABEL = "FP (IFPUG–GB/T 42449—2023)";
    public static final String LOCAL_ADAPTATION_LABEL = "FP (IFPUG–GB/T 42449—2023-c)";

    private static final List<String> TYPES = List.of("ILF", "EIF", "EI", "EO", "EQ");
    private static final List<String> LEVELS = List.of("LOW", "MEDIUM", "HIGH");
    private static final Map<String, BigDecimal> WEIGHTS = weights();

    private StandardRules() {}

    public static boolean isType(String value) {
        return value != null && TYPES.contains(value.trim().toUpperCase());
    }

    public static String normalizeLevel(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("complexity is required");
        return switch (value.trim().toUpperCase()) {
            case "LOW", "低" -> "LOW";
            case "MEDIUM", "中" -> "MEDIUM";
            case "HIGH", "高" -> "HIGH";
            default -> throw new IllegalArgumentException("unsupported complexity: " + value);
        };
    }

    /** Table 2 (data functions) and Table 8 (transaction functions). */
    public static BigDecimal weight(String functionType, String complexity) {
        if (!isType(functionType)) throw new IllegalArgumentException("unsupported function type: " + functionType);
        String type = functionType.trim().toUpperCase();
        String level = normalizeLevel(complexity);
        return WEIGHTS.get(type + "|" + level);
    }

    /** Table 1: data function complexity from RET x DET. */
    public static String dataComplexity(int ret, int det) {
        if (ret < 1) throw new IllegalArgumentException("RET must be >= 1");
        if (det < 1) throw new IllegalArgumentException("DET must be >= 1");
        int retBand = ret == 1 ? 0 : ret <= 5 ? 1 : 2;
        int detBand = det <= 19 ? 0 : det <= 50 ? 1 : 2;
        int score = switch (retBand) {
            case 0 -> detBand == 2 ? 1 : 0;
            case 1 -> detBand;
            default -> detBand == 0 ? 1 : 2;
        };
        return LEVELS.get(score);
    }

    /** Table 6: EI complexity from FTR x DET. */
    public static String eiComplexity(int ftr, int det) {
        if (ftr < 0) throw new IllegalArgumentException("FTR must be >= 0");
        if (det < 1) throw new IllegalArgumentException("DET must be >= 1");
        int detBand = det <= 4 ? 0 : det <= 15 ? 1 : 2;
        int score = switch (ftr) {
            case 0, 1 -> detBand == 2 ? 1 : 0;
            case 2 -> detBand;
            default -> detBand == 0 ? 1 : 2;
        };
        return LEVELS.get(score);
    }

    /** Table 7: EO/EQ complexity from FTR x DET. EQ requires at least one FTR. */
    public static String eoEqComplexity(int ftr, int det) {
        if (ftr < 0) throw new IllegalArgumentException("FTR must be >= 0");
        if (det < 1) throw new IllegalArgumentException("DET must be >= 1");
        int detBand = det <= 5 ? 0 : det <= 19 ? 1 : 2;
        int score = switch (ftr) {
            case 0, 1 -> detBand == 2 ? 1 : 0;
            case 2, 3 -> detBand;
            default -> detBand == 0 ? 1 : 2;
        };
        return LEVELS.get(score);
    }

    public static Map<String, Map<String, Integer>> weightTables() {
        Map<String, Map<String, Integer>> result = new LinkedHashMap<>();
        for (String type : TYPES) {
            Map<String, Integer> row = new LinkedHashMap<>();
            for (String level : LEVELS) row.put(level, WEIGHTS.get(type + "|" + level).intValueExact());
            result.put(type, row);
        }
        return result;
    }

    public static Map<String, Object> dataComplexityTable() {
        return complexityTable(List.of("1~19 DET", "20~50 DET", ">50 DET"),
                List.of("1 RET", "2~5 RET", ">5 RET"),
                List.of("低,低,中", "低,中,高", "中,高,高"));
    }

    public static Map<String, Object> eiComplexityTable() {
        return complexityTable(List.of("1~4 DET", "5~15 DET", ">15 DET"),
                List.of("0~1 FTR", "2 FTR", ">2 FTR"),
                List.of("低,低,中", "低,中,高", "中,高,高"));
    }

    public static Map<String, Object> eoEqComplexityTable() {
        return complexityTable(List.of("1~5 DET", "6~19 DET", ">19 DET"),
                List.of("0~1 FTR", "2~3 FTR", ">3 FTR"),
                List.of("低,低,中", "低,中,高", "中,高,高"));
    }

    private static Map<String, Object> complexityTable(List<String> columns, List<String> labels, List<String> rows) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("columns", columns);
        List<Map<String, Object>> resultRows = new ArrayList<>();
        for (int index = 0; index < rows.size(); index++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", labels.get(index));
            row.put("values", List.of(rows.get(index).split(",")));
            resultRows.add(row);
        }
        table.put("rows", List.copyOf(resultRows));
        return table;
    }

    private static Map<String, BigDecimal> weights() {
        Map<String, BigDecimal> values = new LinkedHashMap<>();
        add(values, "ILF", 7, 10, 15);
        add(values, "EIF", 5, 7, 10);
        add(values, "EI", 3, 4, 6);
        add(values, "EO", 4, 5, 7);
        add(values, "EQ", 3, 4, 6);
        return Map.copyOf(values);
    }

    private static void add(Map<String, BigDecimal> target, String type, int low, int medium, int high) {
        target.put(type + "|LOW", BigDecimal.valueOf(low));
        target.put(type + "|MEDIUM", BigDecimal.valueOf(medium));
        target.put(type + "|HIGH", BigDecimal.valueOf(high));
    }
}
