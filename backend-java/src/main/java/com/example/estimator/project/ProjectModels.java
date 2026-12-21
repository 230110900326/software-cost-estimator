package com.example.estimator.project;

import com.example.estimator.domain.EstimationEngine;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Persistent project records and API-facing views for the assessment workflow. */
public final class ProjectModels {
    private ProjectModels() {}

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_IN_REVIEW = "IN_REVIEW";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_ARCHIVED = "ARCHIVED";

    public static final String FEATURE_PENDING = "PENDING_IDENTIFICATION";
    public static final String FEATURE_IDENTIFIED = "IDENTIFIED";
    public static final String FEATURE_PENDING_CONFIRMATION = "PENDING_CONFIRMATION";
    public static final String FEATURE_CONFIRMED = "CONFIRMED";
    public static final String FEATURE_EXCLUDED = "EXCLUDED";
    public static final String FEATURE_INSUFFICIENT = "INSUFFICIENT_INFORMATION";

    public record ProjectSummary(
            String id, String name, String description, String status, String templateId, String templateName,
            String createdAt, String updatedAt, int featureCount, int includedCount,
            int confirmedCount, int pendingCount, double completionRate,
            BigDecimal costWanMedian, int versionCount, String lastReportName) {}

    public record ProjectFileRecord(
            String id, String projectId, String uploadId, String originalName, String sourceType,
            long sizeBytes, String status, String createdAt) {}

    public record ProjectFeature(
            String id, String code, String fpaId, String projectId, int seq, Integer sourceRow,
            String sourceFile, String sourceLocation,
            String systemName, String subsystemName, String moduleLevel1, String moduleLevel2,
            String moduleLevel3, String moduleLevel4, String originalDescription,
            String countingItemName, String functionCategory, String complexityLevel,
            String reuseLevel, String modificationType, String remark, boolean included,
            BigDecimal quantity, BigDecimal ufpOverride, BigDecimal usOverride,
            String identificationStatus, Double aiConfidence, String businessMeaning,
            String basis, String evidence, String uncertainty, Map<String, Object> analysis,
            String confirmedBy, String confirmedAt, String updatedAt) {}

    public record FeaturePatch(
            String id, String systemName, String subsystemName, String moduleLevel1,
            String moduleLevel2, String moduleLevel3, String moduleLevel4,
            String originalDescription, String countingItemName, String functionCategory,
            String complexityLevel, String reuseLevel, String modificationType, String remark,
            Boolean included, BigDecimal quantity, Boolean confirm, String reason) {}

    public record FeatureChange(
            String id, String featureId, String action, Map<String, Object> before,
            Map<String, Object> after, String reason, String actor, String occurredAt) {}

    public record VersionRecord(
            String id, String projectId, String projectName, int versionNumber, String label,
            String scheme, String templateId, List<ProjectFeature> features,
            Map<String, Object> parameters, EstimationEngine.Result result, String note,
            String createdBy, String createdAt, @JsonIgnore FpaContract.Snapshot snapshot) {}

    public record ReportRecord(
            String id, String projectId, String projectName, String versionId, String fileName,
            String format, String templateId, String templateName, boolean draft, long sizeBytes, String createdAt) {}

    public record ProjectDetail(
            ProjectSummary project, List<ProjectFileRecord> files, List<ProjectFeature> features,
            List<VersionRecord> versions, List<ReportRecord> reports,
            Map<String, Object> parameters, EstimationEngine.Result latestResult) {}
}
