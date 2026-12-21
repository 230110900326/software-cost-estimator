package com.example.estimator.analysis;

import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;

class FunctionItemSplitterAiTest {
    private static final String MODULE = "\u8d26\u53f7\u7ba1\u7406";
    private static final String DESCRIPTION = "\u652f\u6301\u521b\u5efa\u8d26\u53f7\u540e\u53ef\u5728\u5217\u8868\u4e2d\u67e5\u8be2\u8d26\u53f7";
    private static final String CREATE = "\u8d26\u53f7\u65b0\u589e";
    private static final String QUERY = "\u8d26\u53f7\u67e5\u8be2";

    @Test
    void explicitCrudUsesRulesWithoutCallingAi() {
        var splitter = new FunctionItemSplitter(row -> { fail("Explicit CRUD must use rules"); return Optional.empty(); });
        var input = record();
        input.put("original_description", "\u652f\u6301\u65b0\u589e\u3001\u67e5\u8be2\u3001\u4fee\u6539\u548c\u5220\u9664\u8d26\u53f7");
        assertEquals(4, splitter.split(List.of(input)).size());
    }

    @Test
    void rejectsQueryItemsIncorrectlyClassifiedAsInput() {
        var input = record();
        var splitter = new FunctionItemSplitter(row -> Optional.of(List.of(
                new FunctionDecompositionAdvisor.Suggestion(CREATE, "EI", 0.95, "Create"),
                new FunctionDecompositionAdvisor.Suggestion(QUERY, "EI", 0.95, "Query"))));
        var result = splitter.split(List.of(input));
        assertEquals(1, result.size());
        assertEquals(MODULE, result.get(0).get("counting_item_name"));
        assertEquals(input.get("analysis"), result.get(0).get("analysis"));
    }

    @Test
    void retainsEvidenceSourceAndModuleWhenAcceptingAi() {
        var splitter = new FunctionItemSplitter(row -> Optional.of(List.of(
                new FunctionDecompositionAdvisor.Suggestion(CREATE, "EI", 0.95, "Create", "\u521b\u5efa\u8d26\u53f7"),
                new FunctionDecompositionAdvisor.Suggestion(QUERY, "EQ", 0.95, "Query", "\u67e5\u8be2\u8d26\u53f7"))));
        var result = splitter.split(List.of(record()));
        assertEquals(List.of(CREATE, QUERY), result.stream().map(row -> row.get("counting_item_name")).toList());
        assertEquals(MODULE, result.get(0).get("module_level_2"));
        var analysis = (Map<?, ?>) result.get(0).get("analysis");
        assertEquals("SEMANTIC_ADVISOR", analysis.get("category_source"));
        assertEquals("\u521b\u5efa\u8d26\u53f7", analysis.get("semantic_evidence"));
        assertEquals(MODULE, analysis.get("split_from"));
    }

    @Test
    void retainsOriginalWhenAiCannotValidateAGroup() {
        var input = record();
        var splitter = new FunctionItemSplitter(row -> Optional.empty());
        assertEquals(input, splitter.split(List.of(input)).get(0));
    }

    @Test
    void excludedAndAlreadyNamedItemsBypassAi() {
        var splitter = new FunctionItemSplitter(row -> { fail("Item must bypass AI"); return Optional.empty(); });
        var excluded = record();
        excluded.put("analysis", Map.of("excluded", true));
        var named = record();
        named.put("counting_item_name", CREATE);
        var result = splitter.split(List.of(excluded, named));
        assertSame(excluded, result.get(0));
        assertSame(named, result.get(1));
    }

    private Map<String, Object> record() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("module_level_2", MODULE);
        row.put("counting_item_name", MODULE);
        row.put("original_description", DESCRIPTION);
        row.put("analysis", Map.of("excluded", false));
        return row;
    }
}
