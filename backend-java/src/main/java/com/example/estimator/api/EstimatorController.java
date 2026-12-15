package com.example.estimator.api;

import com.example.estimator.api.ApiDtos.CalculateRequest;
import com.example.estimator.api.ApiDtos.ExportRequest;
import com.example.estimator.api.ApiDtos.ExtractRequest;
import com.example.estimator.domain.EstimationEngine;
import com.example.estimator.importing.WorkbookImportService;
import com.example.estimator.importing.WorkbookStore;
import com.example.estimator.reporting.TemplateExportService;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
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

    public EstimatorController(WorkbookStore workbookStore, WorkbookImportService importService,
                               TemplateExportService exportService) {
        this.workbookStore = workbookStore;
        this.importService = importService;
        this.exportService = exportService;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok", "service", "software-cost-estimator");
    }

    @GetMapping("/templates")
    public List<Map<String, String>> templates() {
        return List.of(
                Map.of("id", "standard", "name", "软件造价评估标准模板（含子系统）"),
                Map.of("id", "modification", "name", "软件造价评估模板（重用程度与修改类型）"));
    }

    @GetMapping("/options")
    public Map<String, Object> options() throws Exception {
        return exportService.options();
    }

    @PostMapping(value = "/imports/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> upload(@RequestPart("file") MultipartFile file) throws Exception {
        WorkbookStore.StoredFile stored = workbookStore.save(file);
        try {
            Map<String, Object> preview = new LinkedHashMap<>(importService.inspect(stored.path(), stored.originalName()));
            preview.put("uploadId", stored.id());
            return preview;
        } catch (Exception exception) {
            Files.deleteIfExists(stored.path());
            throw exception;
        }
    }

    @PostMapping("/imports/{uploadId}/extract")
    public Map<String, Object> extract(@PathVariable String uploadId, @Valid @RequestBody ExtractRequest request)
            throws Exception {
        List<Map<String, Object>> rows = importService.extract(
                workbookStore.resolve(uploadId), request.sheetName(), request.headerRow(), request.mapping());
        return Map.of("rows", rows, "count", rows.size());
    }

    @DeleteMapping("/imports/{uploadId}")
    public Map<String, String> deleteUpload(@PathVariable String uploadId) throws Exception {
        workbookStore.delete(uploadId);
        return Map.of("status", "deleted");
    }

    @PostMapping("/estimates/calculate")
    public EstimationEngine.Result calculate(@Valid @RequestBody CalculateRequest request) {
        List<EstimationEngine.Feature> features = request.features().stream().map(ApiDtos.FeatureInput::toDomain).toList();
        EstimationEngine.Parameters parameters = request.parameters() == null
                ? EstimationEngine.Parameters.defaults() : request.parameters().toDomain();
        return "modification".equals(request.template())
                ? engine.calculateModification(features, parameters)
                : engine.calculate(features, parameters);
    }

    @PostMapping("/imports/{uploadId}/export")
    public ResponseEntity<byte[]> export(@PathVariable String uploadId, @Valid @RequestBody ExportRequest request)
            throws Exception {
        workbookStore.resolve(uploadId);
        if (!request.template().equals("standard") && !request.template().equals("modification")) {
            throw new IllegalArgumentException("请选择有效的评估模板");
        }
        EstimationEngine.Parameters parameters = request.parameters() == null
                ? EstimationEngine.Parameters.defaults() : request.parameters().toDomain();
        List<EstimationEngine.Feature> features = request.features().stream().map(ApiDtos.FeatureInput::toDomain).toList();
        EstimationEngine.Result result = request.template().equals("modification")
                ? engine.calculateModification(features, parameters)
                : engine.calculate(features, parameters);
        byte[] content = exportService.write(request.template(), request.projectName(), request.features(), result, parameters);
        String project = request.projectName() == null ? "" : request.projectName().replaceAll("[\\\\/:*?\"<>|]", "").trim();
        String filename = (project.isBlank() ? "软件造价评估" : project) + "-造价评估.xlsx";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(XLSX_MIME));
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(content);
    }
}
