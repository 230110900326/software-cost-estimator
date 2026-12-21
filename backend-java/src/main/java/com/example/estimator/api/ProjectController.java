package com.example.estimator.api;

import com.example.estimator.api.ApiDtos.ExtractRequest;
import com.example.estimator.api.ProjectDtos.AiAnalyzeRequest;
import com.example.estimator.api.ProjectDtos.AttachFileRequest;
import com.example.estimator.api.ProjectDtos.CalculateProjectRequest;
import com.example.estimator.api.ProjectDtos.CreateProjectRequest;
import com.example.estimator.api.ProjectDtos.CreateVersionRequest;
import com.example.estimator.api.ProjectDtos.GenerateReportRequest;
import com.example.estimator.api.ProjectDtos.MergeFeaturesRequest;
import com.example.estimator.api.ProjectDtos.SaveFeaturesRequest;
import com.example.estimator.api.ProjectDtos.UpdateProjectRequest;
import com.example.estimator.domain.EstimationEngine;
import com.example.estimator.project.ProjectModels.ProjectDetail;
import com.example.estimator.project.ProjectModels.ProjectFeature;
import com.example.estimator.project.ProjectModels.ReportRecord;
import com.example.estimator.project.ProjectModels.VersionRecord;
import com.example.estimator.project.FpaContract;
import com.example.estimator.project.ProjectService;
import com.example.estimator.project.BudgetService;
import com.example.estimator.reporting.ReportService;
import jakarta.validation.Valid;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class ProjectController {
    private final ProjectService projects;
    private final BudgetService budgets;
    private final ReportService reports;
    private final EstimationEngine engine = new EstimationEngine();

    public ProjectController(ProjectService projects, ReportService reports, BudgetService budgets) {
        this.projects = projects;
        this.reports = reports;
        this.budgets = budgets;
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard() { return projects.dashboard(); }

    @GetMapping("/projects")
    public Object listProjects() { return projects.listProjects(); }

    @PostMapping("/projects")
    public ProjectDetail createProject(@Valid @RequestBody CreateProjectRequest request) {
        return projects.createProject(request.name(), request.description(), request.templateId());
    }

    @GetMapping("/projects/{projectId}")
    public ProjectDetail getProject(@PathVariable String projectId) { return projects.getProject(projectId); }

    public record BudgetRequest(BigDecimal lowWan, BigDecimal medianWan, BigDecimal highWan, String note) {}

    @GetMapping("/projects/{projectId}/budget")
    public BudgetService.Budget getBudget(@PathVariable String projectId) { return budgets.get(projectId); }

    @PutMapping("/projects/{projectId}/budget")
    public BudgetService.Budget saveBudget(@PathVariable String projectId, @RequestBody BudgetRequest request) {
        return budgets.save(projectId, request.lowWan(), request.medianWan(), request.highWan(), request.note());
    }

    @PutMapping("/projects/{projectId}")
    public ProjectDetail updateProject(@PathVariable String projectId, @RequestBody UpdateProjectRequest request) {
        return projects.updateProject(projectId, request.name(), request.description(), request.templateId());
    }

    @DeleteMapping("/projects/{projectId}")
    public Map<String, String> deleteProject(@PathVariable String projectId) {
        projects.deleteProject(projectId);
        return Map.of("status", "deleted");
    }

    @PostMapping("/projects/{projectId}/files")
    public ProjectDetail attachFile(@PathVariable String projectId, @Valid @RequestBody AttachFileRequest request)
            throws Exception {
        return projects.attachFile(projectId, request.uploadId(), request.originalName());
    }

    @DeleteMapping("/projects/{projectId}/files/{fileId}")
    public ProjectDetail removeFile(@PathVariable String projectId, @PathVariable String fileId) {
        return projects.removeFile(projectId, fileId);
    }

    @GetMapping("/projects/{projectId}/files/{fileId}/inspect")
    public Map<String, Object> inspectFile(@PathVariable String projectId, @PathVariable String fileId) throws Exception {
        return projects.inspectFile(projectId, fileId);
    }

    @PostMapping("/projects/{projectId}/imports/{uploadId}/extract")
    public Map<String, Object> extractIntoProject(@PathVariable String projectId, @PathVariable String uploadId,
                                                  @Valid @RequestBody ExtractRequest request) throws Exception {
        var features = projects.extractIntoProject(projectId, uploadId, request.sheetName(), request.headerRow(),
                request.resolvedDataStartRow(), request.mapping());
        ProjectDetail detail = projects.getProject(projectId);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("features", features);
        output.put("count", features.size());
        output.put("project", detail);
        return output;
    }

    @PostMapping("/projects/{projectId}/features/save")
    public Map<String, Object> saveFeatures(@PathVariable String projectId, @Valid @RequestBody SaveFeaturesRequest request) {
        var features = projects.saveFeatures(projectId, request.features(), request.reason(), request.confirm());
        return featureResponse(projectId, features);
    }

    @PostMapping("/projects/{projectId}/features/merge")
    public Map<String, Object> mergeFeatures(@PathVariable String projectId, @Valid @RequestBody MergeFeaturesRequest request) {
        var features = projects.mergeFeatures(projectId, request.featureIds(), request.targetName(), request.reason());
        return featureResponse(projectId, features);
    }

    @PostMapping("/projects/{projectId}/ai/analyze")
    public Map<String, Object> analyzeWithAi(@PathVariable String projectId, @RequestBody(required = false) AiAnalyzeRequest request) {
        return projects.analyzeWithAi(projectId, request == null ? java.util.List.of() : request.featureIds());
    }

    @PostMapping("/projects/{projectId}/estimate")
    public EstimationEngine.Result calculate(@PathVariable String projectId,
                                             @RequestBody(required = false) CalculateProjectRequest request) {
        EstimationEngine.Parameters parameters = request == null || request.parameters() == null
                ? null : request.parameters().toDomain();
        return projects.calculate(projectId, parameters, request == null ? null : request.template());
    }

    @PostMapping("/projects/{projectId}/versions")
    public VersionRecord createVersion(@PathVariable String projectId, @RequestBody CreateVersionRequest request) {
        EstimationEngine.Parameters parameters = request.parameters() == null ? null : request.parameters().toDomain();
        return projects.createVersion(projectId, parameters, request.template(), request.scheme(), request.note());
    }

    @GetMapping("/projects/{projectId}/versions")
    public Object versions(@PathVariable String projectId) { return projects.versions(projectId); }

    @GetMapping("/projects/{projectId}/versions/compare")
    public Map<String, Object> compareVersions(@PathVariable String projectId, @RequestParam String from, @RequestParam String to) {
        return projects.compareVersions(projectId, from, to);
    }

    @GetMapping("/projects/{projectId}/versions/{versionId}/snapshot")
    public FpaContract.Snapshot snapshot(@PathVariable String projectId, @PathVariable String versionId) {
        VersionRecord version = projects.version(projectId, versionId);
        if (version.snapshot() == null) throw new IllegalArgumentException("该历史版本尚未生成标准化 FPA 快照，请重新保存版本");
        return version.snapshot();
    }

    @GetMapping("/history")
    public Object history() { return projects.allVersions(); }

    @GetMapping("/projects/{projectId}/audit")
    public Map<String, Object> audit(@PathVariable String projectId, @RequestParam(defaultValue = "100") int limit) {
        return projects.auditBundle(projectId, limit);
    }

    @PostMapping("/projects/{projectId}/reports")
    public ReportRecord generateReport(@PathVariable String projectId, @RequestBody GenerateReportRequest request) throws Exception {
        return reports.generate(projectId, request.versionId(), request.format(), Boolean.TRUE.equals(request.draft()), request.fileName());
    }

    @GetMapping("/projects/{projectId}/reports")
    public Object projectReports(@PathVariable String projectId) { return projects.reports(projectId); }

    @GetMapping("/reports")
    public Object reports(@RequestParam(required = false) String projectId) { return projects.reports(projectId); }

    @GetMapping("/reports/{reportId}/download")
    public ResponseEntity<Resource> download(@PathVariable String reportId) {
        ReportRecord record = projects.report(reportId);
        Path path = reports.reportPath(reportId);
        MediaType mediaType = switch (record.format()) {
            case "docx" -> MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            case "pdf" -> MediaType.APPLICATION_PDF;
            default -> MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        };
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(record.fileName(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(mediaType).header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(new FileSystemResource(path));
    }

    @GetMapping("/system-info")
    public Map<String, Object> systemInfo() { return projects.systemInfo(); }

    private Map<String, Object> featureResponse(String projectId, java.util.List<ProjectFeature> features) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("features", features);
        output.put("project", projects.getProject(projectId));
        return output;
    }
}
