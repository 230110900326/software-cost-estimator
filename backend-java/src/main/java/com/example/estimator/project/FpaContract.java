package com.example.estimator.project;

import com.example.estimator.domain.EstimationEngine;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Versioned, report-oriented intermediate representation inspired by fp-control's .fpa.yaml contract. */
public final class FpaContract {
    public static final String SCHEMA_VERSION = "1.0";
    public static final String SNAPSHOT_TYPE = "fpa_analysis_snapshot";

    private FpaContract() {}

    public record ScopeItem(String sourceCode, String name, String category, String reason) {}

    public record FpaFunction(
            String id, String sourceFeatureId, String sourceCode, String parentSourceCode,
            String name, String category, String functionClass, String originalDescription,
            String systemName, String subsystemName, String moduleLevel1, String moduleLevel2,
            String moduleLevel3, String moduleLevel4, String complexity, String reuseLevel,
            String modificationType, String remark, boolean included, BigDecimal quantity,
            BigDecimal ufpOverride, BigDecimal usOverride, BigDecimal ufp, BigDecimal us,
            BigDecimal amountYuan, String basis, String evidence, Double confidence,
            String confirmationStatus, String sourceFile, String sourceLocation) {}

    public record Validation(boolean consistent, int checkedFunctions, List<String> errors,
                             List<String> warnings, BigDecimal recomputedUfp, BigDecimal recomputedUs,
                             BigDecimal recomputedCostWanMedian) {}

    public record StandardReference(String code, String title, String resultLabel, boolean fullyCompliant) {}

    public record Snapshot(
            String schemaVersion, String snapshotType, String projectId, String projectName,
            String systemBoundary, String generatedAt, String templateId, String scheme, StandardReference standard,
            List<FpaFunction> functions, List<ScopeItem> deferred, List<ScopeItem> rejected,
            List<String> assumptions, List<String> notes, Map<String, Object> parameters,
            EstimationEngine.Result result, Validation validation) {}
}
