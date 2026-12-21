package com.example.estimator.analysis;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunctionItemSplitterTest {
    private final FunctionItemSplitter splitter = new FunctionItemSplitter();

    @Test
    void splitsExplicitCrudActionsAndDerivesCountingItemNamesFromTheBusinessObject() {
        var input = record("账号信息", "支持新增、编辑、查看、搜索和删除账号信息");

        var result = splitter.split(List.of(input));

        assertEquals(List.of("账号新增", "账号查询", "账号修改", "账号删除"),
                result.stream().map(row -> row.get("counting_item_name")).toList());
        assertEquals(List.of("EI", "EQ", "EI", "EI"),
                result.stream().map(row -> row.get("function_category")).toList());
        assertEquals(4, result.stream().map(row -> row.get("original_description")).distinct().count() == 1 ? 4 : 0);
    }

    @Test
    void splitsTwoActionsExplicitlyCombinedInTheModuleName() {
        var result = splitter.split(List.of(record("预约信息查看与修改", "支持查看预约记录并修改预约信息")));

        assertEquals(List.of("预约查询", "预约修改"),
                result.stream().map(row -> row.get("counting_item_name")).toList());
    }

    @Test
    void splitsRepeatedBusinessObjectsAcrossAListOfActions() {
        var result = splitter.split(List.of(record("账号服务", "支持创建账号、查询账号、修改账号和删除账号")));

        assertEquals(List.of("账号新增", "账号查询", "账号修改", "账号删除"),
                result.stream().map(row -> row.get("counting_item_name")).toList());
        assertEquals(List.of("EI", "EQ", "EI", "EI"),
                result.stream().map(row -> row.get("function_category")).toList());
    }

    @Test
    void doesNotTreatLongPurposeClausesAsOperationLists() {
        var result = splitter.split(List.of(record("申请提交", "提交申请后生成业务编号，编号用于后续查询账号")));

        assertEquals(1, result.size());
        assertEquals("申请提交", result.get(0).get("counting_item_name"));
    }

    @Test
    void doesNotSplitIncidentalReadOnlyMentionsInAnOrdinarySubmitFunction() {
        var result = splitter.split(List.of(record("申请提交", "提交申请后生成业务编号，编号用于后续查询")));

        assertEquals(1, result.size());
        assertEquals("申请提交", result.get(0).get("counting_item_name"));
    }

    @Test
    void preservesCountingItemNamesAlreadyDifferentFromTheSourceModule() {
        var input = record("账号信息", "支持新增、查看、修改和删除账号");
        input.put("counting_item_name", "账号新增");

        var result = splitter.split(List.of(input));

        assertEquals(1, result.size());
        assertEquals("账号新增", result.get(0).get("counting_item_name"));
    }

    @Test
    void requestsAiSplitForUnnamedDescriptionsWithMultipleActionSignals() {
        Map<String, Object> unnamed = new LinkedHashMap<>();
        unnamed.put("module_level_2", "");
        unnamed.put("counting_item_name", "");
        unnamed.put("original_description", "采集、编辑养殖区边界矢量数据，支持多格式导入");
        assertTrue(splitter.shouldRequestAiSplit(unnamed));

        unnamed.put("original_description", "展示养殖区分布、风险监测与理赔状态");
        assertTrue(splitter.shouldRequestAiSplit(unnamed));

        unnamed.put("original_description", "展示养殖区分布");
        assertFalse(splitter.shouldRequestAiSplit(unnamed));

        unnamed.put("counting_item_name", "人工命名计数项");
        unnamed.put("module_level_2", "养殖区管理");
        unnamed.put("original_description", "采集、编辑养殖区边界矢量数据，支持多格式导入");
        assertFalse(splitter.shouldRequestAiSplit(unnamed));
    }

    @Test
    void acceptsEvidenceBearingSuggestionsFromAnOptionalSemanticAdvisor() {
        FunctionDecompositionAdvisor advisor = row -> Optional.of(List.of(
                new FunctionDecompositionAdvisor.Suggestion("账号开户", "EI", 0.93, "创建账号"),
                new FunctionDecompositionAdvisor.Suggestion("账号停用", "EI", 0.91, "停用账号")));
        var splitter = new FunctionItemSplitter(advisor);

        var result = splitter.split(List.of(record("账号管理", "支持创建账号后可在列表中查询账号")));

        assertEquals(List.of("账号开户", "账号停用"),
                result.stream().map(row -> row.get("counting_item_name")).toList());
        @SuppressWarnings("unchecked")
        Map<String, Object> analysis = (Map<String, Object>) result.get(0).get("analysis");
        assertEquals("SEMANTIC_ADVISOR", analysis.get("category_source"));
    }

    private Map<String, Object> record(String module, String description) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("module_level_2", module);
        row.put("counting_item_name", module);
        row.put("original_description", description);
        row.put("complexity_level", "LOW");
        row.put("reuse_level", "LOW");
        row.put("analysis", new LinkedHashMap<>(Map.of("excluded", false)));
        return row;
    }
}
