package com.example.estimator.analysis;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Hybrid decomposition entry point. Deterministic rules are loaded from an external resource and
 * produce reviewable evidence; an optional semantic advisor handles ambiguous descriptions.
 */
@Service
public class FunctionItemSplitter {
    private enum Action { CREATE, READ, UPDATE, DELETE }

    private record ActionDefinition(String label, String category, List<String> terms,
                                    Map<String, String> termLabels) {}

    private record Rules(List<String> supportCues, String clauseBoundaries,
                         List<String> subjectSuffixes, List<String> aiSplitCues,
                         Map<String, ActionDefinition> actions) {}

    private final Rules rules;
    private final Map<Action, List<Pattern>> patterns;
    private final FunctionDecompositionAdvisor advisor;

    public FunctionItemSplitter() { this((FunctionDecompositionAdvisor) null); }

    @Autowired
    public FunctionItemSplitter(Optional<FunctionDecompositionAdvisor> advisor) {
        this(advisor.orElse(null));
    }

    FunctionItemSplitter(FunctionDecompositionAdvisor advisor) {
        this.rules = loadRules();
        this.patterns = new EnumMap<>(Action.class);
        for (Action action : Action.values()) {
            ActionDefinition definition = rules.actions().get(action.name());
            patterns.put(action, definition.terms().stream().map(Pattern::compile).toList());
        }
        this.advisor = advisor;
    }

    public List<Map<String, Object>> split(List<Map<String, Object>> records) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> record : records) {
            if (isExcluded(record)) { result.add(record); continue; }
            result.addAll(ruleSplit(record));
        }
        return result;
    }

    /** Returns true when a still-unnamed feature has enough action signals for semantic AI decomposition. */
    public boolean shouldRequestAiSplit(Map<String, Object> record) {
        String base = text(record.get("counting_item_name"));
        String module = text(record.get("module_level_2"));
        if (!base.isEmpty() && !module.isEmpty() && !base.equals(module)) return false;
        String description = text(record.get("original_description"));
        if (description.isBlank() || description.length() > 1800) return false;
        long cues = rules.aiSplitCues().stream().distinct().filter(description::contains).count();
        return cues >= 2;
    }

    public boolean acceptableSuggestions(List<FunctionDecompositionAdvisor.Suggestion> suggestions) {
        return validAdvisorCategories(suggestions);
    }

    private List<Map<String, Object>> ruleSplit(Map<String, Object> record) {
        String base = text(record.get("counting_item_name"));
        String module = text(record.get("module_level_2"));
        if (base.isEmpty() || !base.equals(module)) return List.of(record);
        String description = text(record.get("original_description"));
        Set<Action> baseActions = detect(base);
        Set<Action> explicitActions = detectExplicitActions(description);
        Set<Action> actions = baseActions.size() >= 2 ? baseActions : explicitActions;
        boolean split = actions.size() >= 2;
        if (!split) {
            if (advisor != null && detect(description).size() >= 2) {
                Optional<List<FunctionDecompositionAdvisor.Suggestion>> suggestion = advisor.suggest(record);
                if (suggestion.isPresent() && validAdvisorCategories(suggestion.get())) {
                    return fromAdvisor(record, suggestion.get());
                }
            }
            Map<String, Object> refined = copy(record);
            refined.put("counting_item_name", singleName(base, actions));
            return List.of(refined);
        }
        String subject = subject(base);
        boolean fromBase = baseActions.size() >= 2;
        List<Map<String, Object>> children = new ArrayList<>();
        for (Action action : actions) {
            ActionDefinition definition = definition(action);
            String label = fromBase ? baseLabel(action, base) : definition.label();
            Map<String, Object> child = copy(record);
            child.put("counting_item_name", subject + label);
            child.put("function_category", definition.category());
            Map<String, Object> analysis = new LinkedHashMap<>(analysis(record));
            analysis.put("category_source", "SPLIT_RULE");
            analysis.put("category_basis", "依据外部规则识别出明确的操作清单：" + label);
            analysis.put("rule_confidence", fromBase ? 0.90 : 0.82);
            analysis.put("split_from", base);
            child.put("analysis", analysis);
            children.add(child);
        }
        return children;
    }

    private List<Map<String, Object>> fromAdvisor(Map<String, Object> record,
                                                  List<FunctionDecompositionAdvisor.Suggestion> suggestions) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (var suggestion : suggestions) {
            Map<String, Object> child = copy(record);
            child.put("counting_item_name", suggestion.countingItemName());
            child.put("function_category", suggestion.functionCategory());
            Map<String, Object> analysis = new LinkedHashMap<>(analysis(record));
            analysis.put("category_source", "SEMANTIC_ADVISOR");
            analysis.put("category_basis", suggestion.basis());
            analysis.put("semantic_confidence", suggestion.confidence());
            analysis.put("semantic_evidence", suggestion.evidence());
            analysis.put("split_from", text(record.get("counting_item_name")));
            child.put("analysis", analysis);
            result.add(child);
        }
        return result;
    }

    private boolean validAdvisorCategories(List<FunctionDecompositionAdvisor.Suggestion> suggestions) {
        if (suggestions.size() < 2 || suggestions.size() > 4) return false;
        for (var suggestion : suggestions) {
            for (Action action : Action.values()) {
                ActionDefinition definition = definition(action);
                boolean matches = suggestion.countingItemName().endsWith(definition.label())
                        || definition.terms().stream().anyMatch(suggestion.countingItemName()::endsWith);
                if (matches && !definition.category().equals(suggestion.functionCategory())) return false;
            }
        }
        return true;
    }

    private Set<Action> detect(String text) {
        Set<Action> actions = EnumSet.noneOf(Action.class);
        for (Action action : Action.values()) {
            if (patterns.get(action).stream().anyMatch(pattern -> pattern.matcher(text).find())) actions.add(action);
        }
        return actions;
    }

    private Set<Action> detectExplicitActions(String description) {
        String cleaned = description.replaceAll("（[^）]*）|\\([^)]*\\)", " ");
        List<ActionHit> hits = new ArrayList<>();
        for (Action action : Action.values()) {
            for (String term : definition(action).terms()) {
                int start = 0;
                while ((start = cleaned.indexOf(term, start)) >= 0) {
                    hits.add(new ActionHit(start, start + term.length(), action));
                    start += term.length();
                }
            }
        }
        hits.sort((left, right) -> Integer.compare(left.start(), right.start()));
        Set<Action> result = EnumSet.noneOf(Action.class);
        for (int index = 1; index < hits.size(); index++) {
            ActionHit left = hits.get(index - 1);
            ActionHit right = hits.get(index);
            if (left.action() == right.action() || right.start() < left.end()) continue;
            String gap = cleaned.substring(left.end(), right.start());
            boolean listGap = gap.length() <= 8 && gap.matches(".*[、，,/及和或并].*");
            boolean purposeGap = gap.matches(".*(后|用于|以便|便于|后续|然后|再).*");
            if (gap.matches("[\\s、，,/及和或并]{1,4}") || (listGap && !purposeGap)) {
                result.add(left.action());
                result.add(right.action());
            }
        }
        return result;
    }

    private String singleName(String base, Set<Action> actions) {
        if (actions.isEmpty()) return base;
        Action action = actions.iterator().next();
        ActionDefinition definition = definition(action);
        String label = definition.label();
        for (var entry : definition.termLabels().entrySet()) {
            if (base.contains(entry.getKey())) { label = entry.getValue(); break; }
        }
        return base.endsWith(label) ? base : subject(base) + label;
    }

    private String baseLabel(Action action, String base) {
        ActionDefinition definition = definition(action);
        for (var entry : definition.termLabels().entrySet()) {
            if (base.contains(entry.getKey())) return entry.getValue();
        }
        return definition.label();
    }

    private String subject(String base) {
        String value = base;
        List<String> terms = rules.actions().values().stream().flatMap(definition -> definition.terms().stream())
                .sorted((left, right) -> Integer.compare(right.length(), left.length())).toList();
        for (String term : terms) value = value.replace(term, "");
        value = value.replaceAll("[、，,/与和及\\s]+", "");
        for (String suffix : rules.subjectSuffixes()) {
            if (value.endsWith(suffix) && value.length() > suffix.length()) value = value.substring(0, value.length() - suffix.length());
        }
        return value.isBlank() ? base : value;
    }

    private ActionDefinition definition(Action action) { return rules.actions().get(action.name()); }
    private Map<String, Object> copy(Map<String, Object> record) { return new LinkedHashMap<>(record); }

    @SuppressWarnings("unchecked")
    private Map<String, Object> analysis(Map<String, Object> record) {
        Object value = record.get("analysis");
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }
    private boolean isExcluded(Map<String, Object> record) { return Boolean.TRUE.equals(analysis(record).get("excluded")); }
    private String text(Object value) { return value == null ? "" : value.toString().trim(); }

    private record ActionHit(int start, int end, Action action) {}

    private Rules loadRules() {
        try (InputStream input = new ClassPathResource("analysis/function-splitting-rules.json").getInputStream()) {
            return new ObjectMapper().readValue(input, Rules.class);
        } catch (Exception exception) {
            throw new IllegalStateException("无法加载功能项拆分规则", exception);
        }
    }
}
