package com.example.estimator.api;

import com.example.estimator.project.ProjectModels.FeaturePatch;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public final class ProjectDtos {
    private ProjectDtos() {}

    public record CreateProjectRequest(@NotBlank String name, String description, String templateId) {}
    public record UpdateProjectRequest(String name, String description, String templateId) {}
    public record AttachFileRequest(@NotBlank String uploadId, String originalName) {}
    public record SaveFeaturesRequest(@NotEmpty List<@Valid FeaturePatch> features, String reason, Boolean confirm) {}
    public record MergeFeaturesRequest(@NotEmpty List<String> featureIds, String targetName, String reason) {}
    public record AiAnalyzeRequest(List<String> featureIds) {}
    public record CalculateProjectRequest(@Valid ApiDtos.ParametersInput parameters, String template) {}
    public record CreateVersionRequest(@Valid ApiDtos.ParametersInput parameters, String template, String scheme, String note) {}
    public record GenerateReportRequest(String versionId, String format, Boolean draft, String fileName) {}
}
