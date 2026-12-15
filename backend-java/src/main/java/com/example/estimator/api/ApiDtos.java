package com.example.estimator.api;

import com.example.estimator.domain.EstimationEngine;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.List;

public final class ApiDtos {
    private ApiDtos() {}

    public record FeatureInput(
            @NotBlank String id,
            String systemName,
            String subsystemName,
            String moduleLevel1,
            String moduleLevel2,
            String originalDescription,
            String countingItemName,
            String functionCategory,
            String complexityLevel,
            String reuseLevel,
            String remark,
            @DecimalMin(value = "0.000001", inclusive = true) BigDecimal quantity,
            BigDecimal ufpOverride,
            BigDecimal usOverride,
            Boolean included,
            String modificationType,
            String moduleLevel3,
            String moduleLevel4) {
        public FeatureInput(String id, String systemName, String subsystemName, String moduleLevel1,
                            String moduleLevel2, String originalDescription, String countingItemName,
                            String functionCategory, String complexityLevel, String reuseLevel, String remark,
                            BigDecimal quantity, BigDecimal ufpOverride, BigDecimal usOverride, Boolean included) {
            this(id, systemName, subsystemName, moduleLevel1, moduleLevel2, originalDescription,
                    countingItemName, functionCategory, complexityLevel, reuseLevel, remark,
                    quantity, ufpOverride, usOverride, included, null, null, null);
        }
        public FeatureInput(String id, String systemName, String subsystemName, String moduleLevel1,
                            String moduleLevel2, String originalDescription, String countingItemName,
                            String functionCategory, String complexityLevel, String reuseLevel, String remark,
                            BigDecimal quantity, BigDecimal ufpOverride, BigDecimal usOverride, Boolean included,
                            String modificationType) {
            this(id, systemName, subsystemName, moduleLevel1, moduleLevel2, originalDescription,
                    countingItemName, functionCategory, complexityLevel, reuseLevel, remark,
                    quantity, ufpOverride, usOverride, included, modificationType, null, null);
        }
        public EstimationEngine.Feature toDomain() {
            return new EstimationEngine.Feature(
                    id, functionCategory, complexityLevel, reuseLevel,
                    quantity == null ? BigDecimal.ONE : quantity,
                    ufpOverride, usOverride, included == null || included, modificationType);
        }
    }

    public record ParametersInput(
            BigDecimal stageFactor,
            BigDecimal applicationFactor,
            BigDecimal languageFactor,
            BigDecimal productivityMedianHoursPerFp,
            BigDecimal hoursPerPersonMonth,
            BigDecimal costPerPersonMonthWan,
            BigDecimal lowProductivityMultiplier,
            BigDecimal highProductivityMultiplier) {
        public EstimationEngine.Parameters toDomain() {
            EstimationEngine.Parameters d = EstimationEngine.Parameters.defaults();
            return new EstimationEngine.Parameters(
                    value(stageFactor, d.stageFactor()), value(applicationFactor, d.applicationFactor()),
                    value(languageFactor, d.languageFactor()),
                    value(productivityMedianHoursPerFp, d.productivityMedianHoursPerFp()),
                    value(hoursPerPersonMonth, d.hoursPerPersonMonth()),
                    value(costPerPersonMonthWan, d.costPerPersonMonthWan()),
                    value(lowProductivityMultiplier, d.lowProductivityMultiplier()),
                    value(highProductivityMultiplier, d.highProductivityMultiplier()));
        }
        private static BigDecimal value(BigDecimal value, BigDecimal fallback) {
            return value == null ? fallback : value;
        }
    }

    public record CalculateRequest(
            @NotEmpty List<@Valid FeatureInput> features,
            @Valid ParametersInput parameters,
            String template) {}

    public record ExtractRequest(
            @NotBlank String sheetName,
            @NotNull @DecimalMin("1") Integer headerRow,
            @NotNull java.util.Map<String, Integer> mapping) {}

    public record CompleteUploadRequest(@NotBlank String originalName, @NotNull Integer totalChunks) {}

    public record ChunkUploadRequest(@NotBlank String contentBase64) {}

    public record ExportRequest(
            @NotBlank String template,
            String projectName,
            @NotEmpty List<@Valid FeatureInput> features,
            @Valid ParametersInput parameters) {}
}
