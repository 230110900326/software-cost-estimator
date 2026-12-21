package com.example.estimator.project;

import com.example.estimator.domain.EstimationEngine;
import com.example.estimator.domain.StandardRules;
import com.example.estimator.project.FpaContract.FpaFunction;
import com.example.estimator.project.FpaContract.ScopeItem;
import com.example.estimator.project.FpaContract.StandardReference;
import com.example.estimator.project.FpaContract.Snapshot;
import com.example.estimator.project.FpaContract.Validation;
import com.example.estimator.project.ProjectModels.ProjectFeature;
import com.example.estimator.settings.AppSettingsService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Builds and deterministically validates the versioned FPA analysis snapshot. */
@Service
public class FpaContractService {
    private static final Set<String> CATEGORIES = Set.of("ILF", "EIF", "EI", "EO", "EQ");
    private static final Set<String> LEVELS = Set.of("LOW", "MEDIUM", "HIGH");
    private static final Set<String> MODIFICATIONS = Set.of("NEW", "MODIFIED", "DELETED");
    private final EstimationEngine engine = new EstimationEngine();
    private final AppSettingsService settings;

    public FpaContractService(AppSettingsService settings) { this.settings = settings; }

    public Snapshot build(String projectId, String projectName, String description,
                          List<ProjectFeature> features, Map<String, Object> parameters,
                          EstimationEngine.Parameters domainParameters, EstimationEngine.Result result,
                          String templateId, String scheme, String generatedAt) {
        Map<String, EstimationEngine.ItemResult> items = new HashMap<>();
        if (result != null) for (EstimationEngine.ItemResult item : result.itemResults()) items.put(item.id(), item);
        List<FpaFunction> functions = new ArrayList<>();
        List<ScopeItem> deferred = new ArrayList<>();
        List<ScopeItem> rejected = new ArrayList<>();
        Set<String> assumptions = new LinkedHashSet<>();
        for (ProjectFeature feature : features) {
            if (!feature.included()) {
                String reason = excludedReason(feature);
                ScopeItem scope = new ScopeItem(feature.code(), feature.countingItemName(), feature.functionCategory(), reason);
                if (looksDeferred(feature, reason)) deferred.add(scope); else rejected.add(scope);
                continue;
            }
            EstimationEngine.ItemResult item = items.get(feature.id());
            String category = upper(feature.functionCategory());
            Map<String, Object> analysis = feature.analysis() == null ? Map.of() : feature.analysis();
            functions.add(new FpaFunction(
                    feature.fpaId() == null || feature.fpaId().isBlank() ? "FN-" + feature.code() : feature.fpaId(),
                    feature.id(), feature.code(), text(analysis.get("split_from_code")), feature.countingItemName(),
                    category, dataFunction(category) ? "DATA" : "TRANSACTION", feature.originalDescription(),
                    feature.systemName(), feature.subsystemName(), feature.moduleLevel1(), feature.moduleLevel2(),
                    feature.moduleLevel3(), feature.moduleLevel4(), upper(feature.complexityLevel()), upper(feature.reuseLevel()),
                    upper(feature.modificationType()), feature.remark(), true, feature.quantity(), feature.ufpOverride(),
                    feature.usOverride(), item == null ? null : item.ufpTotal(), item == null ? null : item.usTotal(),
                    item == null ? null : item.amountYuanMedian(), firstNonBlank(feature.basis(), text(analysis.get("category_basis"))),
                    firstNonBlank(feature.evidence(), text(analysis.get("semantic_evidence"))), feature.aiConfidence(),
                    feature.identificationStatus(), feature.sourceFile(), feature.sourceLocation()));
            String uncertainty = firstNonBlank(feature.uncertainty(), text(analysis.get("ai_uncertainty")));
            if (!uncertainty.isBlank()) assumptions.add(uncertainty);
            String needs = text(analysis.get("needs_reanalysis"));
            if ("true".equalsIgnoreCase(needs)) assumptions.add("部分AI结果已过期，需重新分析：" + feature.code());
        }
        boolean fullyCompliant = !"modification".equals(settings.baseTemplateId(templateId));
        StandardReference standard = new StandardReference(StandardRules.CODE, StandardRules.TITLE,
                fullyCompliant ? StandardRules.REPORT_LABEL : StandardRules.LOCAL_ADAPTATION_LABEL, fullyCompliant);
        Snapshot skeleton = new Snapshot(FpaContract.SCHEMA_VERSION, FpaContract.SNAPSHOT_TYPE, projectId,
                projectName, defaultBoundary(description, projectName), generatedAt, templateId, scheme, standard,
                List.copyOf(functions), List.copyOf(deferred), List.copyOf(rejected), List.copyOf(assumptions),
                List.of(), parameters == null ? Map.of() : new LinkedHashMap<>(parameters), result, null);
        Validation validation = validate(skeleton, domainParameters);
        return new Snapshot(skeleton.schemaVersion(), skeleton.snapshotType(), skeleton.projectId(), skeleton.projectName(),
                skeleton.systemBoundary(), skeleton.generatedAt(), skeleton.templateId(), skeleton.scheme(), skeleton.standard(),
                skeleton.functions(), skeleton.deferred(), skeleton.rejected(), skeleton.assumptions(), skeleton.notes(),
                skeleton.parameters(), skeleton.result(), validation);
    }

    public Validation validate(Snapshot snapshot, EstimationEngine.Parameters parameters) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        Set<String> namesByCategory = new LinkedHashSet<>();
        List<EstimationEngine.Feature> domain = new ArrayList<>();
        List<FpaFunction> functions = snapshot.functions() == null ? List.of() : snapshot.functions();
        for (FpaFunction function : functions) {
            if (function.id() == null || function.id().isBlank()) errors.add("存在空的功能编号");
            else if (!ids.add(function.id())) errors.add("功能编号重复：" + function.id());
            if (!CATEGORIES.contains(upper(function.category()))) errors.add(function.id() + " 类别无效：" + function.category());
            if (function.name() == null || function.name().isBlank()) errors.add(function.id() + " 缺少计数项名称");
            else if (!namesByCategory.add(upper(function.category()) + "|" + function.name().trim().toLowerCase(Locale.ROOT))) {
                warnings.add("同类计数项名称重复：" + function.name());
            }
            if (!LEVELS.contains(upper(function.complexity()))) errors.add(function.id() + " 复杂程度无效");
            if (!LEVELS.contains(upper(function.reuseLevel()))) errors.add(function.id() + " 复用程度无效");
            if (!MODIFICATIONS.contains(upper(function.modificationType()))) errors.add(function.id() + " 修改类型无效");
            if (function.quantity() == null || function.quantity().signum() <= 0) errors.add(function.id() + " 数量必须大于 0");
            if (function.ufp() != null && function.ufp().signum() < 0) errors.add(function.id() + " UFP 不能为负");
            if (function.us() != null && function.us().signum() < 0) errors.add(function.id() + " US 不能为负");
            if (function.amountYuan() != null && function.amountYuan().signum() < 0) errors.add(function.id() + " 金额不能为负");
            domain.add(new EstimationEngine.Feature(function.sourceFeatureId(), function.category(), function.complexity(),
                    function.reuseLevel(), function.quantity() == null ? BigDecimal.ONE : function.quantity(),
                    function.ufpOverride(), function.usOverride(), true, function.modificationType()));
        }
        EstimationEngine.Parameters p = parameters == null ? EstimationEngine.Parameters.defaults() : parameters;
        BigDecimal recomputedUfp = BigDecimal.ZERO;
        BigDecimal recomputedUs = BigDecimal.ZERO;
        BigDecimal recomputedCost = BigDecimal.ZERO;
        try {
            EstimationEngine.Result recalculated = snapshot.standard() != null && !snapshot.standard().fullyCompliant()
                    ? engine.calculateModification(domain, p) : engine.calculate(domain, p);
            recomputedUfp = recalculated.ufpTotal();
            recomputedUs = recalculated.usTotal();
            recomputedCost = recalculated.costWan().get("median");
            if (snapshot.result() == null) {
                errors.add("快照缺少计算结果");
            } else {
                if (snapshot.result().ufpTotal().compareTo(recomputedUfp) != 0) errors.add("UFP 合计与功能明细复算不一致");
                if (snapshot.result().usTotal().compareTo(recomputedUs) != 0) errors.add("US 合计与功能明细复算不一致");
                if (snapshot.result().costWan().get("median").compareTo(recomputedCost) != 0) errors.add("中位费用与功能明细复算不一致");
                if (snapshot.result().itemResults().size() != domain.size()) errors.add("计费明细数量与纳入功能项数量不一致");
            }
        } catch (RuntimeException exception) {
            errors.add("规则引擎复算失败：" + exception.getMessage());
        }
        return new Validation(errors.isEmpty(), functions.size(), List.copyOf(errors), List.copyOf(warnings),
                recomputedUfp, recomputedUs, recomputedCost);
    }

    public EstimationEngine.Parameters parametersFromMap(Map<String, Object> values) {
        EstimationEngine.Parameters d = EstimationEngine.Parameters.defaults();
        Map<String, Object> safe = values == null ? Map.of() : values;
        return new EstimationEngine.Parameters(decimal(safe.get("stageFactor"), d.stageFactor()),
                decimal(safe.get("applicationFactor"), d.applicationFactor()),
                decimal(safe.get("languageFactor"), d.languageFactor()),
                decimal(safe.get("productivityMedianHoursPerFp"), d.productivityMedianHoursPerFp()),
                decimal(safe.get("hoursPerPersonMonth"), d.hoursPerPersonMonth()),
                decimal(safe.get("costPerPersonMonthWan"), d.costPerPersonMonthWan()),
                decimal(safe.get("lowProductivityMultiplier"), d.lowProductivityMultiplier()),
                decimal(safe.get("highProductivityMultiplier"), d.highProductivityMultiplier()),
                decimal(safe.get("distributedProcessing"), BigDecimal.ZERO).intValueExact(),
                decimal(safe.get("performance"), BigDecimal.ZERO).intValueExact(),
                decimal(safe.get("reliability"), BigDecimal.ZERO).intValueExact(),
                decimal(safe.get("multipleSites"), BigDecimal.ZERO).intValueExact(),
                decimal(safe.get("integrityFactor"), BigDecimal.ONE),
                decimal(safe.get("teamFactor"), BigDecimal.ONE));
    }

    private BigDecimal decimal(Object value, BigDecimal fallback) {
        if (value == null) return fallback;
        try { return new BigDecimal(value.toString()); }
        catch (RuntimeException exception) { return fallback; }
    }

    private boolean dataFunction(String category) { return "ILF".equals(category) || "EIF".equals(category); }
    private String upper(String value) { return value == null ? "" : value.trim().toUpperCase(Locale.ROOT); }
    private String text(Object value) { return value == null ? "" : value.toString().trim(); }
    private String firstNonBlank(String first, String second) { return first != null && !first.isBlank() ? first : second == null ? "" : second; }
    private String excludedReason(ProjectFeature feature) {
        if (feature.remark() != null && !feature.remark().isBlank()) return feature.remark();
        Map<String, Object> analysis = feature.analysis() == null ? Map.of() : feature.analysis();
        return firstNonBlank(text(analysis.get("exclusion_reason")), "人工排除");
    }
    private boolean looksDeferred(ProjectFeature feature, String reason) {
        String text = (reason + " " + feature.originalDescription() + " " + feature.remark()).toLowerCase(Locale.ROOT);
        return text.contains("后续") || text.contains("二期") || text.contains("暂缓") || text.contains("待定") || text.contains("未来");
    }
    private String defaultBoundary(String description, String projectName) {
        if (description != null && !description.isBlank()) return description.trim();
        return "系统：" + (projectName == null ? "" : projectName);
    }
}
