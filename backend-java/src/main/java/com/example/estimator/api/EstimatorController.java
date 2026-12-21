package com.example.estimator.api;

import com.example.estimator.api.ApiDtos.CalculateRequest;
import com.example.estimator.api.ApiDtos.CompleteUploadRequest;
import com.example.estimator.api.ApiDtos.ChunkUploadRequest;
import com.example.estimator.api.ApiDtos.ExportRequest;
import com.example.estimator.api.ApiDtos.ExtractRequest;
import com.example.estimator.collaboration.CollaborationContext;
import com.example.estimator.collaboration.CollaborationPorts.AuditAction;
import com.example.estimator.collaboration.CollaborationPorts.Permission;
import com.example.estimator.collaboration.CollaborationPorts.ResourceType;
import com.example.estimator.domain.EstimationEngine;
import com.example.estimator.importing.WorkbookImportService;
import com.example.estimator.importing.WorkbookStore;
import com.example.estimator.reporting.TemplateExportService;
import com.example.estimator.settings.AppSettingsService;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class EstimatorController {
    private static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private final WorkbookStore workbookStore;
    private final WorkbookImportService importService;
    private final EstimationEngine engine = new EstimationEngine();
    private final TemplateExportService exportService;
    private final AppSettingsService settingsService;
    private final CollaborationContext collaboration;

    public EstimatorController(WorkbookStore workbookStore, WorkbookImportService importService,
                               TemplateExportService exportService, AppSettingsService settingsService,
                               CollaborationContext collaboration) {
        this.workbookStore = workbookStore;
        this.importService = importService;
        this.exportService = exportService;
        this.settingsService = settingsService;
        this.collaboration = collaboration;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok", "service", "software-cost-estimator");
    }

    @GetMapping("/templates")
    public List<Map<String, String>> templates() {
        List<Map<String, String>> result = new ArrayList<>();
        for (Map.Entry<String, Object> entry : settingsService.templates().entrySet()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> preset = (Map<String, Object>) entry.getValue();
            result.add(Map.of("id", entry.getKey(), "name", String.valueOf(preset.get("name"))));
        }
        return result;
    }

    @GetMapping("/options")
    public Map<String, Object> options() throws Exception {
        return settingsService.pricingResponse();
    }

    @PostMapping(value = "/imports/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> upload(@RequestPart("file") MultipartFile file) throws Exception {
        WorkbookStore.StoredFile stored = workbookStore.save(file);
        return inspectStored(stored, file.getSize());
    }

    private Map<String, Object> inspectStored(WorkbookStore.StoredFile stored, long size) throws Exception {
        try {
            collaboration.require(Permission.EDIT, ResourceType.UPLOAD, stored.id());
            Map<String, Object> preview = new LinkedHashMap<>(importService.inspect(stored.path(), stored.originalName()));
            preview.put("uploadId", stored.id());
            collaboration.record(AuditAction.UPLOAD_ACCEPTED, ResourceType.UPLOAD, stored.id(), null,
                    Map.of("originalName", stored.originalName(), "sizeBytes", size));
            return preview;
        } catch (Exception exception) {
            Files.deleteIfExists(stored.path());
            throw exception;
        }
    }

    @PostMapping("/imports/upload/chunks/{token}/{index}")
    public Map<String, Object> uploadChunk(@PathVariable String token, @PathVariable int index,
                                           @Valid @RequestBody ChunkUploadRequest request) throws Exception {
        byte[] content;
        try { content = Base64.getDecoder().decode(request.contentBase64()); }
        catch (IllegalArgumentException exception) { throw new IllegalArgumentException("上传分片编码无效"); }
        workbookStore.saveChunk(token, index, content);
        return Map.of("received", index, "size", content.length);
    }

    @PostMapping("/imports/upload/chunks/{token}/complete")
    public Map<String, Object> completeUpload(@PathVariable String token,
                                              @Valid @RequestBody CompleteUploadRequest request) throws Exception {
        WorkbookStore.StoredFile stored = workbookStore.completeChunks(token, request.originalName(), request.totalChunks());
        return inspectStored(stored, Files.size(stored.path()));
    }

    @PostMapping("/imports/{uploadId}/extract")
    public Map<String, Object> extract(@PathVariable String uploadId, @Valid @RequestBody ExtractRequest request)
            throws Exception {
        collaboration.require(Permission.EDIT, ResourceType.UPLOAD, uploadId);
        List<Map<String, Object>> rows = importService.extract(
                workbookStore.resolve(uploadId), request.sheetName(), request.headerRow(),
                request.resolvedDataStartRow(), request.mapping());
        collaboration.record(AuditAction.FEATURES_EXTRACTED, ResourceType.UPLOAD, uploadId, null,
                Map.of("sheetName", request.sheetName(), "rowCount", rows.size()));
        return Map.of("rows", rows, "count", rows.size());
    }

    @DeleteMapping("/imports/{uploadId}")
    public Map<String, String> deleteUpload(@PathVariable String uploadId) throws Exception {
        collaboration.require(Permission.DELETE, ResourceType.UPLOAD, uploadId);
        workbookStore.delete(uploadId);
        collaboration.record(AuditAction.UPLOAD_DELETED, ResourceType.UPLOAD, uploadId, null, Map.of());
        return Map.of("status", "deleted");
    }

    @PostMapping("/estimates/calculate")
    public EstimationEngine.Result calculate(@Valid @RequestBody CalculateRequest request) {
        List<EstimationEngine.Feature> features = request.features().stream().map(ApiDtos.FeatureInput::toDomain).toList();
        EstimationEngine.Parameters parameters = request.parameters() == null
                ? settingsService.defaultParameters() : request.parameters().toDomain(settingsService.defaultParameters());
        EstimationEngine.Result result = "modification".equals(request.template())
                ? engine.calculateModification(features, parameters)
                : engine.calculate(features, parameters);
        collaboration.record(AuditAction.ESTIMATE_CALCULATED, ResourceType.PROJECT_VERSION,
                "calculation", null, Map.of("featureCount", features.size(), "template",
                        request.template() == null ? "standard" : request.template()));
        return result;
    }

    @PostMapping("/imports/{uploadId}/export")
    public ResponseEntity<byte[]> export(@PathVariable String uploadId, @Valid @RequestBody ExportRequest request)
            throws Exception {
        workbookStore.resolve(uploadId);
        collaboration.require(Permission.GENERATE_REPORT, ResourceType.UPLOAD, uploadId);
        if (!request.template().equals("standard") && !request.template().equals("modification")) {
            throw new IllegalArgumentException("请选择有效的评估模板");
        }
        EstimationEngine.Parameters parameters = request.parameters() == null
                ? settingsService.defaultParameters() : request.parameters().toDomain(settingsService.defaultParameters());
        List<EstimationEngine.Feature> features = request.features().stream().map(ApiDtos.FeatureInput::toDomain).toList();
        EstimationEngine.Result result = request.template().equals("modification")
                ? engine.calculateModification(features, parameters)
                : engine.calculate(features, parameters);
        byte[] content = exportService.write(request.template(), request.projectName(), request.features(), result, parameters);
        collaboration.record(AuditAction.REPORT_GENERATED, ResourceType.REPORT, uploadId, null,
                Map.of("featureCount", request.features().size(), "template", request.template()));
        String project = request.projectName() == null ? "" : request.projectName().replaceAll("[\\\\/:*?\"<>|]", "").trim();
        String filename = (project.isBlank() ? "软件造价评估" : project) + "-造价评估.xlsx";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(XLSX_MIME));
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(content);
    }
}
