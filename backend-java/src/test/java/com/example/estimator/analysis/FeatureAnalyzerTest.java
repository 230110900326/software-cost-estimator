package com.example.estimator.analysis;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeatureAnalyzerTest {
    private final FeatureAnalyzer analyzer = new FeatureAnalyzer();

    @Test
    void fillsEstimationFieldsOwnedByTheSystemAndRecordsEvidence() {
        List<Map<String, Object>> records = new ArrayList<>();
        records.add(record("办事指南查询", "根据条件检索并展示办事指南", "", "", "", ""));

        analyzer.analyze(records);

        Map<String, Object> row = records.get(0);
        assertEquals("EQ", row.get("function_category"));
        assertEquals("LOW", row.get("complexity_level"));
        assertEquals("LOW", row.get("reuse_level"));
        assertEquals("NEW", row.get("modification_type"));
        Map<String, Object> analysis = analysis(row);
        assertFalse((Boolean) analysis.get("excluded"));
        assertEquals("INFERRED", analysis.get("category_source"));
        assertEquals("DEFAULTED", analysis.get("complexity_source"));
        assertEquals("DEFAULTED", analysis.get("reuse_source"));
    }

    @Test
    void keepsImportedValuesInsteadOfOverwritingThem() {
        List<Map<String, Object>> records = new ArrayList<>();
        records.add(record("批量导出统计报表", "导出报表", "EO", "高", "高", ""));
        records.get(0).put("modification_type", "修改");

        analyzer.analyze(records);

        assertEquals("EO", records.get(0).get("function_category"));
        assertEquals("HIGH", records.get(0).get("complexity_level"));
        assertEquals("HIGH", records.get(0).get("reuse_level"));
        assertEquals("MODIFIED", records.get(0).get("modification_type"));
        assertEquals("IMPORTED", analysis(records.get(0)).get("category_source"));
    }

    @Test
    void excludesNonEstimationItemsInsteadOfAskingForMissingFields() {
        List<Map<String, Object>> records = new ArrayList<>();
        records.add(record("测试活动", "编制测试用例并记录结果", "", "", "", "非业务功能，测试活动"));

        analyzer.analyze(records);

        Map<String, Object> analysis = analysis(records.get(0));
        assertTrue((Boolean) analysis.get("excluded"));
        assertTrue(String.valueOf(analysis.get("exclusion_reason")).contains("非业务功能"));
    }

    @Test
    void learnsFromComparableRowsThatAlreadyHaveLabels() {
        List<Map<String, Object>> records = new ArrayList<>();
        records.add(record("办件收费统计报表", "按月汇总办件收费并输出报表", "EO", "", "", ""));
        records.add(record("处罚收费统计报表", "按月汇总处罚收费并输出报表", "EO", "", "", ""));
        records.add(record("办件收费汇总报表", "按月汇总办件收费并生成报表", "", "", "", ""));

        analyzer.analyze(records);

        assertEquals("EO", records.get(2).get("function_category"));
        assertTrue(String.valueOf(analysis(records.get(2)).get("category_basis")).contains("描述相近"));
    }

    private Map<String, Object> record(String item, String description, String category,
                                       String complexity, String reuse, String remark) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("counting_item_name", item);
        row.put("original_description", description);
        row.put("function_category", category);
        row.put("complexity_level", complexity);
        row.put("reuse_level", reuse);
        row.put("remark", remark);
        return row;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> analysis(Map<String, Object> row) {
        return (Map<String, Object>) row.get("analysis");
    }
}
