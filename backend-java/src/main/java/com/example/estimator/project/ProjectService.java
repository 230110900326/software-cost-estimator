package com.example.estimator.project;

import com.example.estimator.analysis.FunctionDecompositionAdvisor;
import com.example.estimator.analysis.FunctionIdentificationAdvisor;
import com.example.estimator.analysis.FunctionItemSplitter;
import com.example.estimator.domain.EstimationEngine;
import com.example.estimator.importing.WorkbookImportService;
import com.example.estimator.importing.WorkbookStore;
import com.example.estimator.settings.AppSettingsService;
import com.example.estimator.project.ProjectModels.FeatureChange;
import com.example.estimator.project.ProjectModels.FeaturePatch;
import com.example.estimator.project.ProjectModels.ProjectDetail;
import com.example.estimator.project.ProjectModels.ProjectFeature;
import com.example.estimator.project.ProjectModels.ProjectFileRecord;
import com.example.estimator.project.ProjectModels.ProjectSummary;
import com.example.estimator.project.ProjectModels.ReportRecord;
import com.example.estimator.project.ProjectModels.VersionRecord;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.example.estimator.project.ProjectModels.FEATURE_CONFIRMED;
import static com.example.estimator.project.ProjectModels.FEATURE_EXCLUDED;
import static com.example.estimator.project.ProjectModels.FEATURE_IDENTIFIED;
import static com.example.estimator.project.ProjectModels.FEATURE_INSUFFICIENT;
import static com.example.estimator.project.ProjectModels.FEATURE_PENDING_CONFIRMATION;
import static com.example.estimator.project.ProjectModels.STATUS_ARCHIVED;
import static com.example.estimator.project.ProjectModels.STATUS_COMPLETED;
import static com.example.estimator.project.ProjectModels.STATUS_DRAFT;
import static com.example.estimator.project.ProjectModels.STATUS_IN_REVIEW;
import static com.example.estimator.project.ProjectModels.STATUS_READY;

@Service
public class ProjectService {
    private static final String ACTOR = "local-user";
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkbookStore workbookStore;
    private final WorkbookImportService importService;
    private final FunctionItemSplitter splitter;
    private final ProjectSchemaMigrator schemaMigrator;
    private final FpaContractService fpaContractService;
    private final AppSettingsService settingsService;
    private final EstimationEngine engine = new EstimationEngine();
    private final Optional<FunctionIdentificationAdvisor> identificationAdvisor;
    private final Optional<FunctionDecompositionAdvisor> decompositionAdvisor;
    private final double identificationConfidence;
    private final boolean aiEnabled;
    private final String modelLabel;
    private final int aiConcurrency;
    private final String datasourceUrl;
    private final String uploadDir;
    private final Path reportDir;

    public ProjectService(JdbcTemplate jdbc, ObjectMapper mapper, WorkbookStore workbookStore,
                          WorkbookImportService importService, FunctionItemSplitter splitter,
                          ProjectSchemaMigrator schemaMigrator, FpaContractService fpaContractService,
                          AppSettingsService settingsService,
                          Optional<FunctionIdentificationAdvisor> identificationAdvisor,
                          Optional<FunctionDecompositionAdvisor> decompositionAdvisor,
                          @Value("${app.ai.identification-confidence:0.65}") double identificationConfidence,
                          @Value("${app.ai.enabled:false}") boolean aiEnabled,
                          @Value("${app.ai.model-label:@cf/meta/llama-3.1-8b-instruct-fast}") String modelLabel,
                          @Value("${app.ai.identify-concurrency:6}") int aiConcurrency,
                          @Value("${spring.datasource.url:}") String datasourceUrl,
                          @Value("${app.upload-dir:../data/uploads}") String uploadDir,
                          @Value("${app.report-dir:../data/reports}") String reportDir) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.workbookStore = workbookStore;
        this.importService = importService;
        this.splitter = splitter;
        this.schemaMigrator = schemaMigrator;
        this.fpaContractService = fpaContractService;
        this.settingsService = settingsService;
        this.identificationAdvisor = identificationAdvisor;
        this.decompositionAdvisor = decompositionAdvisor;
        this.identificationConfidence = identificationConfidence;
        this.aiEnabled = aiEnabled;
        this.modelLabel = modelLabel;
        this.aiConcurrency = Math.max(1, aiConcurrency);
        this.datasourceUrl = datasourceUrl;
        this.uploadDir = uploadDir;
        this.reportDir = Path.of(reportDir).toAbsolutePath().normalize();
    }

    public List<ProjectSummary> listProjects() {
        List<ProjectCore> cores = jdbc.query("select * from projects order by updated_at desc",
                (rs, row) -> core(rs));
        List<ProjectSummary> result = new ArrayList<>();
        for (ProjectCore project : cores) result.add(summary(project));
        return List.copyOf(result);
    }

    public ProjectDetail createProject(String name, String description, String templateId) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty()) throw new IllegalArgumentException("项目名称不能为空");
        if (cleanName.length() > 120) throw new IllegalArgumentException("项目名称不能超过 120 个字符");
        String template = normalizeTemplate(templateId);
        String now = now();
        String id = UUID.randomUUID().toString();
        jdbc.update("insert into projects(id,name,description,status,template_id,template_name,parameters_json,created_at,updated_at) values(?,?,?,?,?,?,?,?,?)",
                id, cleanName, clean(description), STATUS_DRAFT, template, settingsService.templateName(template),
                json(settingsService.templateParameters(template)), now, now);
        audit(id, "PROJECT_CREATED", "PROJECT", id, Map.of("name", cleanName));
        return getProject(id);
    }

    public ProjectDetail updateProject(String id, String name, String description, String templateId) {
        ProjectCore existing = core(id);
        String cleanName = name == null ? existing.name() : name.trim();
        if (cleanName.isEmpty()) throw new IllegalArgumentException("项目名称不能为空");
        if (cleanName.length() > 120) throw new IllegalArgumentException("项目名称不能超过 120 个字符");
        String template = templateId == null ? existing.templateId() : normalizeTemplate(templateId);
        String desc = description == null ? existing.description() : clean(description);
        String templateName = template.equals(existing.templateId()) ? existing.templateName() : settingsService.templateName(template);
        jdbc.update("update projects set name=?, description=?, template_id=?, template_name=?, updated_at=? where id=?",
                cleanName, desc, template, templateName, now(), id);
        audit(id, "PROJECT_UPDATED", "PROJECT", id, Map.of("name", cleanName, "templateId", template));
        return getProject(id);
    }

    public void deleteProject(String id) {
        core(id);
        List<String> uploadIds = jdbc.query("select upload_id from project_files where project_id=?",
                (rs, row) -> rs.getString(1), id);
        List<String> reportFiles = jdbc.query("select storage_name from report_records where project_id=?",
                (rs, row) -> rs.getString(1), id);
        for (String storage : reportFiles) {
            try { Files.deleteIfExists(reportDir.resolve(storage).normalize()); } catch (IOException ignored) {}
        }
        jdbc.update("delete from projects where id=?", id);
        for (String uploadId : uploadIds) {
            if (uploadId == null || uploadId.isBlank()) continue;
            Integer remaining = jdbc.queryForObject("select count(1) from project_files where upload_id=?", Integer.class, uploadId);
            if (remaining != null && remaining == 0) {
                try { workbookStore.delete(uploadId); } catch (Exception ignored) {}
            }
        }
        audit(null, "PROJECT_DELETED", "PROJECT", id, Map.of("projectId", id));
    }

    public ProjectDetail getProject(String id) {
        ProjectCore core = core(id);
        List<ProjectFileRecord> files = jdbc.query("select * from project_files where project_id=? order by created_at desc",
                (rs, row) -> new ProjectFileRecord(rs.getString("id"), rs.getString("project_id"),
                        rs.getString("upload_id"), rs.getString("original_name"), rs.getString("source_type"),
                        rs.getLong("size_bytes"), rs.getString("status"), rs.getString("created_at")), id);
        List<ProjectFeature> features = features(id);
        List<VersionRecord> versions = versions(id);
        List<ReportRecord> reports = reports(id);
        Map<String, Object> parameters = parametersMap(core.parametersJson());
        EstimationEngine.Result latestResult = versions.isEmpty() ? null : versions.get(0).result();
        return new ProjectDetail(summary(core), files, features, versions, reports, parameters, latestResult);
    }

    @Transactional
    public ProjectDetail attachFile(String projectId, String uploadId, String originalName) throws IOException {
        core(projectId);
        Path path = workbookStore.resolve(uploadId);
        String name = originalName == null || originalName.isBlank() ? path.getFileName().toString() : originalName.trim();
        String type = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT) : "FILE";
        String id = UUID.randomUUID().toString();
        String now = now();
        jdbc.update("insert into project_files(id,project_id,upload_id,original_name,source_type,size_bytes,status,created_at) values(?,?,?,?,?,?,?,?)",
                id, projectId, uploadId, name, type, Files.size(path), "PARSED", now);
        touch(projectId);
        audit(projectId, "FILE_ATTACHED", "UPLOAD", uploadId, Map.of("fileName", name, "sizeBytes", Files.size(path)));
        return getProject(projectId);
    }

    @Transactional
    public ProjectDetail removeFile(String projectId, String fileId) {
        core(projectId);
        List<String> uploadIds = jdbc.query("select upload_id from project_files where id=? and project_id=?",
                (rs, row) -> rs.getString(1), fileId, projectId);
        if (uploadIds.isEmpty()) throw new IllegalArgumentException("文件记录不存在");
        jdbc.update("delete from project_files where id=? and project_id=?", fileId, projectId);
        String uploadId = uploadIds.get(0);
        if (uploadId != null && !uploadId.isBlank()) {
            Integer remaining = jdbc.queryForObject("select count(1) from project_files where upload_id=?", Integer.class, uploadId);
            if (remaining != null && remaining == 0) {
                try { workbookStore.delete(uploadId); } catch (Exception ignored) {}
            }
        }
        touch(projectId);
        audit(projectId, "FILE_REMOVED", "UPLOAD", fileId, Map.of());
        return getProject(projectId);
    }

    public Map<String, Object> inspectFile(String projectId, String fileId) throws IOException {
        core(projectId);
        List<String[]> rows = jdbc.query("select upload_id, original_name from project_files where id=? and project_id=?",
                (rs, row) -> new String[]{rs.getString(1), rs.getString(2)}, fileId, projectId);
        if (rows.isEmpty()) throw new IllegalArgumentException("文件记录不存在");
        String uploadId = rows.get(0)[0];
        String originalName = rows.get(0)[1];
        Map<String, Object> preview = new LinkedHashMap<>(importService.inspect(workbookStore.resolve(uploadId), originalName));
        preview.put("uploadId", uploadId);
        preview.put("fileId", fileId);
        return preview;
    }

    @Transactional
    public List<ProjectFeature> extractIntoProject(String projectId, String uploadId, String sheetName,
                                                   int headerRow, int dataStartRow,
                                                   Map<String, Integer> mapping) throws IOException {
        core(projectId);
        Path path = workbookStore.resolve(uploadId);
        List<String> fileNames = jdbc.query(
                "select original_name from project_files where project_id=? and upload_id=? order by created_at desc limit 1",
                (rs, row) -> rs.getString(1), projectId, uploadId);
        String originalName = fileNames.isEmpty() ? path.getFileName().toString() : fileNames.get(0);
        List<Map<String, Object>> rows = importService.extract(path, sheetName, headerRow, dataStartRow, mapping);
        jdbc.update("delete from project_features where project_id=?", projectId);
        int seq = 1;
        for (Map<String, Object> row : rows) {
            insertImportedFeature(projectId, seq++, originalName, row);
        }
        jdbc.update("update projects set status=?, updated_at=? where id=?",
                rows.isEmpty() ? STATUS_IN_REVIEW : STATUS_IN_REVIEW, now(), projectId);
        audit(projectId, "FEATURES_EXTRACTED", "PROJECT", projectId,
                Map.of("fileName", originalName, "sheetName", sheetName, "rowCount", rows.size()));
        return features(projectId);
    }

    public List<ProjectFeature> features(String projectId) {
        return jdbc.query("select * from project_features where project_id=? order by seq", (rs, row) -> feature(rs), projectId);
    }

    @Transactional
    public List<ProjectFeature> saveFeatures(String projectId, List<FeaturePatch> patches, String reason, Boolean confirmAll) {
        ProjectCore core = core(projectId);
        Map<String, ProjectFeature> current = new LinkedHashMap<>();
        for (ProjectFeature feature : features(projectId)) current.put(feature.id(), feature);
        int changed = 0;
        String now = now();
        for (FeaturePatch patch : patches == null ? List.<FeaturePatch>of() : patches) {
            if (patch.id() == null || !current.containsKey(patch.id())) continue;
            ProjectFeature before = current.get(patch.id());
            boolean included = patch.included() == null ? before.included() : patch.included();
            String system = valueOrKeep(patch.systemName(), before.systemName());
            String subsystem = valueOrKeep(patch.subsystemName(), before.subsystemName());
            String level1 = valueOrKeep(patch.moduleLevel1(), before.moduleLevel1());
            String level2 = valueOrKeep(patch.moduleLevel2(), before.moduleLevel2());
            String level3 = valueOrKeep(patch.moduleLevel3(), before.moduleLevel3());
            String level4 = valueOrKeep(patch.moduleLevel4(), before.moduleLevel4());
            String description = valueOrKeep(patch.originalDescription(), before.originalDescription());
            String name = valueOrKeep(patch.countingItemName(), before.countingItemName());
            String category = patch.functionCategory() == null ? before.functionCategory()
                    : normalizeCategory(patch.functionCategory());
            String complexity = patch.complexityLevel() == null ? before.complexityLevel()
                    : normalizeLevel(patch.complexityLevel());
            String reuse = patch.reuseLevel() == null ? before.reuseLevel() : normalizeLevel(patch.reuseLevel());
            String modification = patch.modificationType() == null ? before.modificationType()
                    : normalizeModification(patch.modificationType());
            String remark = valueOrKeep(patch.remark(), before.remark());
            BigDecimal quantity = patch.quantity() == null ? before.quantity() : patch.quantity();

            Map<String, Object> beforeValues = new LinkedHashMap<>();
            Map<String, Object> afterValues = new LinkedHashMap<>();
            compare(beforeValues, afterValues, "systemName", before.systemName(), system);
            compare(beforeValues, afterValues, "subsystemName", before.subsystemName(), subsystem);
            compare(beforeValues, afterValues, "moduleLevel1", before.moduleLevel1(), level1);
            compare(beforeValues, afterValues, "moduleLevel2", before.moduleLevel2(), level2);
            compare(beforeValues, afterValues, "moduleLevel3", before.moduleLevel3(), level3);
            compare(beforeValues, afterValues, "moduleLevel4", before.moduleLevel4(), level4);
            compare(beforeValues, afterValues, "originalDescription", before.originalDescription(), description);
            compare(beforeValues, afterValues, "countingItemName", before.countingItemName(), name);
            compare(beforeValues, afterValues, "functionCategory", before.functionCategory(), category);
            compare(beforeValues, afterValues, "complexityLevel", before.complexityLevel(), complexity);
            compare(beforeValues, afterValues, "reuseLevel", before.reuseLevel(), reuse);
            compare(beforeValues, afterValues, "modificationType", before.modificationType(), modification);
            compare(beforeValues, afterValues, "remark", before.remark(), remark);
            compare(beforeValues, afterValues, "included", before.included(), included);
            compare(beforeValues, afterValues, "quantity", before.quantity(), quantity);

            boolean wantsConfirm = Boolean.TRUE.equals(patch.confirm()) || Boolean.TRUE.equals(confirmAll);
            String status = before.identificationStatus();
            String confirmedBy = before.confirmedBy();
            String confirmedAt = before.confirmedAt();
            if (!included) {
                status = FEATURE_EXCLUDED;
                confirmedBy = null;
                confirmedAt = null;
            } else if (wantsConfirm) {
                status = FEATURE_CONFIRMED;
                confirmedBy = ACTOR;
                confirmedAt = now;
            } else if (!beforeValues.isEmpty() || FEATURE_CONFIRMED.equals(status)) {
                status = FEATURE_PENDING_CONFIRMATION;
                confirmedBy = null;
                confirmedAt = null;
            } else if (FEATURE_EXCLUDED.equals(status)) {
                status = FEATURE_PENDING_CONFIRMATION;
                confirmedBy = null;
                confirmedAt = null;
            }
            String beforeStatus = before.identificationStatus();
            if (!Objects.equals(beforeStatus, status)) {
                beforeValues.put("identificationStatus", beforeStatus);
                afterValues.put("identificationStatus", status);
            }
            if (beforeValues.isEmpty()) continue;

            Map<String, Object> analysis = new LinkedHashMap<>(before.analysis() == null ? Map.of() : before.analysis());
            boolean textChanged = beforeValues.containsKey("originalDescription") || beforeValues.containsKey("countingItemName");
            Double aiConfidence = before.aiConfidence();
            String businessMeaning = before.businessMeaning();
            String basis = before.basis();
            String evidence = before.evidence();
            String uncertainty = before.uncertainty();
            if (textChanged) {
                aiConfidence = null;
                businessMeaning = null;
                basis = null;
                evidence = null;
                uncertainty = null;
                analysis.put("needs_reanalysis", true);
            }
            if (beforeValues.containsKey("functionCategory") && !wantsConfirm) {
                analysis.put("category_source", "MANUAL");
                if (category != null && !category.isBlank()) analysis.put("category_basis", "评估人员人工修改");
            }
            ProjectFeature updated = new ProjectFeature(before.id(), before.code(), before.fpaId(), projectId, before.seq(),
                    before.sourceRow(), before.sourceFile(), before.sourceLocation(), system, subsystem, level1, level2,
                    level3, level4, description, name, category, complexity, reuse, modification, remark, included,
                    quantity, before.ufpOverride(), before.usOverride(), status, aiConfidence, businessMeaning,
                    basis, evidence, uncertainty, analysis, confirmedBy, confirmedAt, now);
            updateFeature(updated);
            if (FEATURE_CONFIRMED.equals(status)) saveAiExample(updated);
            current.put(updated.id(), updated);
            String action = !included ? "EXCLUDED" : wantsConfirm && beforeValues.size() == 1
                    && beforeValues.containsKey("identificationStatus") ? "CONFIRM"
                    : wantsConfirm ? "EDIT_AND_CONFIRM" : "EDIT";
            if (!included && beforeValues.size() == 1 && beforeValues.containsKey("included")) action = "EXCLUDED";
            insertChange(projectId, before.id(), action, beforeValues, afterValues,
                    cleanReason(patch.reason() == null ? reason : patch.reason()), now);
            changed++;
        }
        if (changed > 0) {
            touch(projectId);
            refreshProjectStatus(core.id());
            audit(projectId, "FEATURES_UPDATED", "PROJECT", projectId,
                    Map.of("changed", changed, "confirmed", Boolean.TRUE.equals(confirmAll) || patches.stream()
                            .anyMatch(patch -> Boolean.TRUE.equals(patch.confirm()))));
        }
        return features(projectId);
    }

    @Transactional
    public List<ProjectFeature> mergeFeatures(String projectId, List<String> ids, String targetName, String reason) {
        if (ids == null || ids.size() < 2) throw new IllegalArgumentException("至少选择两个功能项进行合并");
        Map<String, ProjectFeature> all = new LinkedHashMap<>();
        for (ProjectFeature feature : features(projectId)) all.put(feature.id(), feature);
        List<ProjectFeature> selected = new ArrayList<>();
        for (String id : ids) {
            if (all.containsKey(id)) selected.add(all.get(id));
        }
        if (selected.size() < 2) throw new IllegalArgumentException("选择的合并功能项不存在");
        ProjectFeature target = selected.get(0);
        Set<String> descriptions = new LinkedHashSet<>();
        if (target.originalDescription() != null && !target.originalDescription().isBlank()) descriptions.add(target.originalDescription().trim());
        StringBuilder remarks = new StringBuilder(target.remark() == null ? "" : target.remark().trim());
        String now = now();
        for (int index = 1; index < selected.size(); index++) {
            ProjectFeature duplicate = selected.get(index);
            if (duplicate.originalDescription() != null && !duplicate.originalDescription().isBlank()) {
                descriptions.add(duplicate.originalDescription().trim());
            }
            if (duplicate.remark() != null && !duplicate.remark().isBlank() && !remarks.toString().contains(duplicate.remark().trim())) {
                if (remarks.length() > 0) remarks.append("；");
                remarks.append(duplicate.remark().trim());
            }
            Map<String, Object> before = new LinkedHashMap<>();
            before.put("mergedInto", target.code());
            before.put("countingItemName", duplicate.countingItemName());
            insertChange(projectId, duplicate.id(), "MERGED", before, Map.of("targetId", target.id()), cleanReason(reason), now);
            jdbc.update("delete from project_features where id=? and project_id=?", duplicate.id(), projectId);
        }
        ProjectFeature merged = new ProjectFeature(target.id(), target.code(), target.fpaId(), target.projectId(), target.seq(),
                target.sourceRow(), target.sourceFile(), target.sourceLocation(), target.systemName(), target.subsystemName(),
                target.moduleLevel1(), target.moduleLevel2(), target.moduleLevel3(), target.moduleLevel4(),
                String.join("\n", descriptions), targetName == null || targetName.isBlank() ? target.countingItemName() : targetName.trim(),
                target.functionCategory(), target.complexityLevel(), target.reuseLevel(), target.modificationType(),
                remarks.toString(), true, target.quantity(), target.ufpOverride(), target.usOverride(),
                FEATURE_PENDING_CONFIRMATION, target.aiConfidence(), target.businessMeaning(), target.basis(),
                target.evidence(), target.uncertainty(), target.analysis(), null, null, now);
        updateFeature(merged);
        Map<String, Object> beforeTarget = new LinkedHashMap<>();
        beforeTarget.put("mergedFeatureIds", selected.stream().skip(1).map(ProjectFeature::id).toList());
        beforeTarget.put("countingItemName", target.countingItemName());
        insertChange(projectId, target.id(), "MERGE_TARGET", beforeTarget,
                Map.of("countingItemName", merged.countingItemName()), cleanReason(reason), now);
        touch(projectId);
        refreshProjectStatus(projectId);
        audit(projectId, "FEATURES_MERGED", "PROJECT", projectId, Map.of("removed", selected.size() - 1));
        return features(projectId);
    }

    public Map<String, Object> analyzeWithAi(String projectId, List<String> featureIds) {
        core(projectId);
        Map<String, ProjectFeature> all = new LinkedHashMap<>();
        for (ProjectFeature feature : features(projectId)) all.put(feature.id(), feature);
        List<ProjectFeature> candidates;
        if (featureIds == null || featureIds.isEmpty()) {
            // 不设条数上限：处理全部待分析项（AI 调用内部仍按每批 8 项分批）
            candidates = all.values().stream().filter(feature -> feature.included()
                    && !FEATURE_CONFIRMED.equals(feature.identificationStatus())).toList();
        } else {
            candidates = featureIds.stream().map(all::get).filter(Objects::nonNull)
                    .filter(ProjectFeature::included)
                    .filter(feature -> !FEATURE_CONFIRMED.equals(feature.identificationStatus())).toList();
        }
        Map<String, Object> output = new LinkedHashMap<>();
        if (!aiEnabled || (identificationAdvisor.isEmpty() && decompositionAdvisor.isEmpty())) {
            output.put("enabled", false);
            output.put("analyzed", 0);
            output.put("failed", candidates.size());
            output.put("message", "当前环境未配置 Workers AI 智能识别");
            output.put("features", features(projectId));
            return output;
        }
        int analyzed = 0;
        int failed = 0;
        int splitCount = 0;
        int splitInto = 0;
        String currentTime = now();
        Map<String, Map<String, Object>> featureMaps = new LinkedHashMap<>();
        List<ProjectFeature> splitCandidates = new ArrayList<>();
        for (ProjectFeature feature : candidates) {
            Map<String, Object> featureMap = new LinkedHashMap<>();
            featureMap.put("id", feature.id());
            featureMap.put("module_level_2", feature.moduleLevel2());
            featureMap.put("counting_item_name", feature.countingItemName());
            featureMap.put("original_description", feature.originalDescription());
            featureMap.put("examples", examplesFor(feature.originalDescription()));
            featureMaps.put(feature.id(), featureMap);
            if (decompositionAdvisor.isPresent() && splitter.shouldRequestAiSplit(featureMap)) {
                splitCandidates.add(feature);
            }
        }
        Map<String, Optional<List<FunctionDecompositionAdvisor.Suggestion>>> splitResults = new LinkedHashMap<>();
        if (!splitCandidates.isEmpty()) {
            ExecutorService executor = Executors.newFixedThreadPool(Math.min(4, splitCandidates.size()));
            try {
                List<Future<Optional<List<FunctionDecompositionAdvisor.Suggestion>>>> futures = new ArrayList<>();
                for (ProjectFeature feature : splitCandidates) {
                    Map<String, Object> featureMap = featureMaps.get(feature.id());
                    Callable<Optional<List<FunctionDecompositionAdvisor.Suggestion>>> task = () -> decompositionAdvisor.get().suggest(featureMap);
                    futures.add(executor.submit(task));
                }
                for (int index = 0; index < splitCandidates.size(); index++) {
                    Optional<List<FunctionDecompositionAdvisor.Suggestion>> result = Optional.empty();
                    try { result = futures.get(index).get(); }
                    catch (ExecutionException | InterruptedException ignored) {
                        if (ignored instanceof InterruptedException) Thread.currentThread().interrupt();
                    }
                    splitResults.put(splitCandidates.get(index).id(), result);
                }
            } finally { executor.shutdownNow(); }
        }
        List<ProjectFeature> toIdentify = new ArrayList<>();
        for (ProjectFeature feature : candidates) {
            boolean split = false;
            Optional<List<FunctionDecompositionAdvisor.Suggestion>> splitSuggestions = splitResults.getOrDefault(feature.id(), Optional.empty());
            if (splitSuggestions.isPresent() && splitter.acceptableSuggestions(splitSuggestions.get())) {
                int children = applyAiSplit(projectId, feature, splitSuggestions.get(), currentTime);
                if (children >= 2) {
                    splitCount++;
                    splitInto += children;
                    analyzed++;
                    split = true;
                }
            } else if (splitSuggestions.isPresent() && splitSuggestions.get().size() == 1) {
                applyAiSingle(projectId, feature, splitSuggestions.get().get(0), currentTime);
                analyzed++;
                split = true;
            }
            if (!split) toIdentify.add(feature);
        }

        int identifyBatches = (toIdentify.size() + 7) / 8;
        List<List<ProjectFeature>> identifyBatchList = new ArrayList<>();
        for (int start = 0; start < toIdentify.size(); start += 8) {
            identifyBatchList.add(toIdentify.subList(start, Math.min(start + 8, toIdentify.size())));
        }
        Map<Integer, Optional<Map<String, FunctionIdentificationAdvisor.Identification>>> identified = new LinkedHashMap<>();
        if (!identifyBatchList.isEmpty() && identificationAdvisor.isPresent()) {
            ExecutorService identifyExecutor = Executors.newFixedThreadPool(
                    Math.min(aiConcurrency, identifyBatchList.size()));
            try {
                List<Future<Optional<Map<String, FunctionIdentificationAdvisor.Identification>>>> identifyFutures =
                        new ArrayList<>();
                for (List<ProjectFeature> batch : identifyBatchList) {
                    List<Map<String, Object>> request = new ArrayList<>();
                    for (ProjectFeature feature : batch) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", feature.id());
                        item.put("module_level_2", feature.moduleLevel2());
                        item.put("counting_item_name", feature.countingItemName());
                        item.put("original_description", feature.originalDescription());
                        request.add(item);
                    }
                    Callable<Optional<Map<String, FunctionIdentificationAdvisor.Identification>>> task =
                            () -> identificationAdvisor.get().identify(request);
                    identifyFutures.add(identifyExecutor.submit(task));
                }
                for (int index = 0; index < identifyFutures.size(); index++) {
                    Optional<Map<String, FunctionIdentificationAdvisor.Identification>> batchResult;
                    try {
                        batchResult = identifyFutures.get(index).get();
                    } catch (ExecutionException | InterruptedException exception) {
                        if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
                        batchResult = Optional.empty();
                    }
                    identified.put(index, batchResult);
                }
            } finally {
                identifyExecutor.shutdownNow();
            }
        }

        for (int batchIndex = 0; batchIndex < identifyBatches; batchIndex++) {
            List<ProjectFeature> batch = identifyBatchList.get(batchIndex);
            Optional<Map<String, FunctionIdentificationAdvisor.Identification>> suggestions =
                    identified.getOrDefault(batchIndex, Optional.empty());
            if (suggestions.isEmpty()) {
                failed += batch.size();
                continue;
            }
            for (ProjectFeature feature : batch) {
                FunctionIdentificationAdvisor.Identification suggestion = suggestions.get().get(feature.id());
                if (suggestion == null) { failed++; continue; }
                Map<String, Object> analysis = new LinkedHashMap<>(feature.analysis() == null ? Map.of() : feature.analysis());
                String currentSource = String.valueOf(analysis.getOrDefault("category_source", ""));
                boolean keepCategory = Set.of("IMPORTED", "SPLIT_RULE", "SEMANTIC_ADVISOR", "MANUAL").contains(currentSource);
                String category = keepCategory ? feature.functionCategory() : suggestion.category();
                if (!keepCategory) {
                    analysis.put("category_source", "AI_IDENTIFICATION");
                    analysis.put("category_basis", suggestion.basis());
                } else {
                    analysis.put("ai_suggested_category", suggestion.category());
                }
                analysis.put("ai_analyzed_at", now());
                analysis.put("ai_model", modelLabel);
                analysis.put("ai_confidence", suggestion.confidence());
                analysis.put("ai_suggested_name", suggestion.countingItemName());
                analysis.put("ai_business_meaning", suggestion.businessMeaning());
                analysis.put("ai_basis", suggestion.basis());
                analysis.put("ai_evidence", suggestion.evidence());
                analysis.put("ai_uncertainty", suggestion.uncertainty());
                analysis.remove("needs_reanalysis");
                String status = suggestion.confidence() >= identificationConfidence
                        ? FEATURE_PENDING_CONFIRMATION : FEATURE_INSUFFICIENT;
                String newName = feature.countingItemName();
                if (newName == null || newName.isBlank() || Objects.equals(newName, feature.moduleLevel2())) {
                    newName = suggestion.countingItemName();
                }
                ProjectFeature updated = new ProjectFeature(feature.id(), feature.code(), feature.fpaId(), projectId, feature.seq(),
                        feature.sourceRow(), feature.sourceFile(), feature.sourceLocation(), feature.systemName(),
                        feature.subsystemName(), feature.moduleLevel1(), feature.moduleLevel2(), feature.moduleLevel3(),
                        feature.moduleLevel4(), feature.originalDescription(), newName, category,
                        feature.complexityLevel(), feature.reuseLevel(), feature.modificationType(), feature.remark(),
                        feature.included(), feature.quantity(), feature.ufpOverride(), feature.usOverride(), status,
                        suggestion.confidence(), suggestion.businessMeaning(), suggestion.basis(), suggestion.evidence(),
                        suggestion.uncertainty(), analysis, null, null, now());
                updateFeature(updated);
                Map<String, Object> before = new LinkedHashMap<>();
                before.put("countingItemName", feature.countingItemName());
                before.put("functionCategory", feature.functionCategory());
                before.put("identificationStatus", feature.identificationStatus());
                Map<String, Object> after = new LinkedHashMap<>();
                after.put("countingItemName", newName);
                after.put("functionCategory", category);
                after.put("identificationStatus", status);
                after.put("confidence", suggestion.confidence());
                after.put("basis", suggestion.basis());
                insertChange(projectId, feature.id(), "AI_ANALYSIS", before, after, "AI 智能识别建议", now());
                analyzed++;
            }
        }
        if (analyzed + failed > 0) {
            resequenceFeatures(projectId);
            touch(projectId);
            refreshProjectStatus(projectId);
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("analyzed", analyzed);
            metadata.put("failed", failed);
            metadata.put("split", splitCount);
            metadata.put("splitInto", splitInto);
            metadata.put("model", modelLabel);
            audit(projectId, "AI_ANALYZED", "PROJECT", projectId, metadata);
        }
        output.put("enabled", true);
        output.put("analyzed", analyzed);
        output.put("failed", failed);
        output.put("split", splitCount);
        output.put("splitInto", splitInto);
        output.put("features", features(projectId));
        return output;
    }

    private int applyAiSplit(String projectId, ProjectFeature original,
                             List<FunctionDecompositionAdvisor.Suggestion> suggestions, String currentTime) {
        // 先在内存里把子项全部构造完成，最后才删父项。
        // 原实现（先 delete 父项，再逐条构造并插入）在构造阶段一旦抛异常——例如
        // countingItemName 为 null 导致 isBlank() 空指针——父项已被删除且子项未插入，
        // 属不可恢复的数据丢失。构造阶段不访问数据库，失败时原功能项保持完整。
        List<ProjectFeature> built = new ArrayList<>();
        List<Map<String, Object>> children = new ArrayList<>();
        int index = 0;
        for (FunctionDecompositionAdvisor.Suggestion suggestion : suggestions) {
            index++;
            Map<String, Object> analysis = new LinkedHashMap<>(original.analysis() == null ? Map.of() : original.analysis());
            analysis.put("category_source", "SEMANTIC_SPLIT");
            analysis.put("category_basis", suggestion.basis());
            analysis.put("semantic_confidence", suggestion.confidence());
            analysis.put("semantic_evidence", suggestion.evidence());
            String originalName = original.countingItemName();
            analysis.put("split_from", originalName == null || originalName.isBlank() ? original.code() : originalName);
            analysis.put("ai_model", modelLabel);
            analysis.put("ai_analyzed_at", currentTime);
            analysis.remove("needs_reanalysis");
            String status = suggestion.confidence() >= identificationConfidence
                    ? FEATURE_PENDING_CONFIRMATION : FEATURE_INSUFFICIENT;
            String childCategory = suggestion.functionCategory().trim().toUpperCase(Locale.ROOT);
            String childId = UUID.randomUUID().toString();
            String childCode = original.code() + "-" + index;
            ProjectFeature child = new ProjectFeature(childId, childCode, schemaMigrator.allocateFpaId(projectId, childCategory), projectId, original.seq() * 100 + index,
                    original.sourceRow(), original.sourceFile(), original.sourceLocation(), original.systemName(),
                    original.subsystemName(), original.moduleLevel1(), original.moduleLevel2(), original.moduleLevel3(),
                    original.moduleLevel4(), original.originalDescription(), suggestion.countingItemName().trim(),
                    childCategory, original.complexityLevel(), original.reuseLevel(), original.modificationType(),
                    original.remark(), original.included(), original.quantity(), original.ufpOverride(),
                    original.usOverride(), status, suggestion.confidence(), null, suggestion.basis(),
                    suggestion.evidence(), null, analysis, null, null, currentTime);
            built.add(child);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("id", childId);
            summary.put("code", childCode);
            summary.put("name", child.countingItemName());
            summary.put("category", childCategory);
            summary.put("confidence", suggestion.confidence());
            children.add(summary);
        }
        if (built.isEmpty()) return 0;
        jdbc.update("delete from project_features where id=? and project_id=?", original.id(), projectId);
        for (ProjectFeature child : built) insertFeature(child);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("code", original.code());
        before.put("countingItemName", original.countingItemName());
        before.put("originalDescription", original.originalDescription());
        before.put("functionCategory", original.functionCategory());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("children", children);
        insertChange(projectId, original.id(), "AI_SPLIT", before, after, "AI 智能拆分功能项", currentTime);
        return built.size();
    }

    private void applyAiSingle(String projectId, ProjectFeature original,
                               FunctionDecompositionAdvisor.Suggestion suggestion, String currentTime) {
        Map<String, Object> analysis = new LinkedHashMap<>(original.analysis() == null ? Map.of() : original.analysis());
        analysis.put("category_source", "SEMANTIC_ADVISOR");
        analysis.put("category_basis", suggestion.basis());
        analysis.put("semantic_confidence", suggestion.confidence());
        analysis.put("semantic_evidence", suggestion.evidence());
        analysis.put("ai_model", modelLabel);
        analysis.put("ai_analyzed_at", currentTime);
        analysis.remove("needs_reanalysis");
        String category = suggestion.functionCategory().trim().toUpperCase(Locale.ROOT);
        String status = suggestion.confidence() >= identificationConfidence
                ? FEATURE_PENDING_CONFIRMATION : FEATURE_INSUFFICIENT;
        ProjectFeature updated = new ProjectFeature(original.id(), original.code(), original.fpaId(), projectId, original.seq(),
                original.sourceRow(), original.sourceFile(), original.sourceLocation(), original.systemName(),
                original.subsystemName(), original.moduleLevel1(), original.moduleLevel2(), original.moduleLevel3(),
                original.moduleLevel4(), original.originalDescription(), suggestion.countingItemName().trim(), category,
                original.complexityLevel(), original.reuseLevel(), original.modificationType(), original.remark(),
                original.included(), original.quantity(), original.ufpOverride(), original.usOverride(), status,
                suggestion.confidence(), null, suggestion.basis(), suggestion.evidence(), null, analysis, null, null,
                currentTime);
        updateFeature(updated);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("countingItemName", original.countingItemName());
        before.put("functionCategory", original.functionCategory());
        before.put("identificationStatus", original.identificationStatus());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("countingItemName", updated.countingItemName());
        after.put("functionCategory", category);
        after.put("identificationStatus", status);
        after.put("confidence", suggestion.confidence());
        after.put("basis", suggestion.basis());
        insertChange(projectId, original.id(), "AI_ANALYSIS", before, after, "AI 智能识别建议", currentTime);
    }

    private void resequenceFeatures(String projectId) {
        List<String> ids = jdbc.query("select id from project_features where project_id=? order by seq, feature_code",
                (rs, row) -> rs.getString(1), projectId);
        int sequence = 1;
        for (String id : ids) {
            jdbc.update("update project_features set seq=? where id=? and project_id=?", sequence++, id, projectId);
        }
    }

    private void saveAiExample(ProjectFeature feature) {
        String description = text(feature.originalDescription());
        String name = text(feature.countingItemName());
        if (description.isBlank() || name.isBlank()) return;
        String category = normalizeCategory(text(feature.functionCategory()));
        if (!Set.of("ILF", "EIF", "EI", "EO", "EQ").contains(category)) return;
        Integer exists = jdbc.queryForObject("select count(1) from ai_examples where description=? and counting_item_name=? and function_category=?",
                Integer.class, description, name, category);
        if (exists != null && exists > 0) return;
        jdbc.update("insert into ai_examples(id,description,counting_item_name,function_category,basis,evidence,created_at) values(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), description, name, category, clean(feature.basis()), clean(feature.evidence()), now());
    }

    private List<Map<String, Object>> examplesFor(String description) {
        if (description == null || description.isBlank()) return List.of();
        Set<String> targetTokens = tokenSet(description);
        if (targetTokens.isEmpty()) return List.of();
        List<Map<String, Object>> examples = jdbc.query(
                "select description,counting_item_name,function_category,basis,evidence from ai_examples order by created_at desc limit 200",
                (rs, row) -> {
                    Map<String, Object> example = new LinkedHashMap<>();
                    example.put("description", rs.getString(1));
                    example.put("name", rs.getString(2));
                    example.put("category", rs.getString(3));
                    example.put("basis", rs.getString(4));
                    example.put("evidence", rs.getString(5));
                    example.put("score", similarity(targetTokens, tokenSet(rs.getString(1))));
                    return example;
                });
        return examples.stream().filter(example -> ((Double) example.get("score")) > 0.08)
                .sorted((left, right) -> Double.compare((Double) right.get("score"), (Double) left.get("score")))
                .limit(3).map(example -> {
                    Map<String, Object> safe = new LinkedHashMap<>(example);
                    safe.remove("score");
                    return safe;
                }).toList();
    }

    private Set<String> tokenSet(String value) {
        String compact = value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{S}\\s]+", "");
        Set<String> tokens = new LinkedHashSet<>();
        for (int index = 0; index < compact.length(); index++) {
            tokens.add(String.valueOf(compact.charAt(index)));
            if (index + 1 < compact.length()) tokens.add(compact.substring(index, index + 2));
        }
        return tokens;
    }

    private double similarity(Set<String> left, Set<String> right) {
        if (left.isEmpty() || right.isEmpty()) return 0;
        int shared = 0;
        for (String token : left) if (right.contains(token)) shared++;
        return shared / Math.sqrt((double) left.size() * right.size());
    }

    public EstimationEngine.Result calculate(String projectId, EstimationEngine.Parameters parameters, String template) {
        ProjectCore core = core(projectId);
        EstimationEngine.Parameters p = parameters == null ? toParameters(parametersMap(core.parametersJson())) : parameters;
        String chosen = normalizeTemplate(template == null ? core.templateId() : template);
        EstimationEngine.Result result = "modification".equals(settingsService.baseTemplateId(chosen))
                ? engine.calculateModification(domainFeatures(features(projectId)), p)
                : engine.calculate(domainFeatures(features(projectId)), p);
        jdbc.update("update projects set template_id=?, template_name=?, parameters_json=?, updated_at=? where id=?",
                chosen, chosen.equals(core.templateId()) ? core.templateName() : settingsService.templateName(chosen),
                json(parametersToMap(p)), now(), projectId);
        audit(projectId, "ESTIMATE_CALCULATED", "PROJECT", projectId,
                Map.of("template", chosen, "usTotal", result.usTotal(), "costWanMedian", result.costWan().get("median")));
        return result;
    }

    @Transactional
    public VersionRecord createVersion(String projectId, EstimationEngine.Parameters parameters, String template,
                                       String scheme, String note) {
        ProjectCore core = core(projectId);
        EstimationEngine.Parameters p = parameters == null ? toParameters(parametersMap(core.parametersJson())) : parameters;
        String chosen = normalizeTemplate(template == null ? core.templateId() : template);
        List<ProjectFeature> features = features(projectId);
        EstimationEngine.Result result = "modification".equals(settingsService.baseTemplateId(chosen))
                ? engine.calculateModification(domainFeatures(features), p)
                : engine.calculate(domainFeatures(features), p);
        Integer max = jdbc.queryForObject("select coalesce(max(version_number),0) from project_versions where project_id=?", Integer.class, projectId);
        int number = (max == null ? 0 : max) + 1;
        String id = UUID.randomUUID().toString();
        String now = now();
        String chosenScheme = scheme == null || scheme.isBlank() ? "standard" : scheme.trim();
        Map<String, Object> parameterMap = parametersToMap(p);
        FpaContract.Snapshot snapshot = fpaContractService.build(projectId, core.name(), core.description(), features,
                parameterMap, p, result, chosen, chosenScheme, now);
        jdbc.update("insert into project_versions(id,project_id,version_number,label,scheme,template_id,parameters_json,features_json,result_json,note,created_by,created_at,fpa_snapshot_json) values(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, projectId, number, "V" + number, chosenScheme, chosen, json(parameterMap), json(features), json(result),
                clean(note), ACTOR, now, json(snapshot));
        jdbc.update("update projects set status=?, template_id=?, template_name=?, parameters_json=?, updated_at=? where id=?",
                STATUS_COMPLETED, chosen,
                chosen.equals(core.templateId()) ? core.templateName() : settingsService.templateName(chosen),
                json(parameterMap), now, projectId);
        audit(projectId, "VERSION_CREATED", "PROJECT_VERSION", id,
                Map.of("version", "V" + number, "scheme", chosenScheme, "usTotal", result.usTotal(),
                        "snapshotSchema", snapshot.schemaVersion(), "validationConsistent", snapshot.validation().consistent()));
        return new VersionRecord(id, projectId, core.name(), number, "V" + number, chosenScheme, chosen,
                features, parameterMap, result, clean(note), ACTOR, now, snapshot);
    }

    public List<VersionRecord> versions(String projectId) {
        return jdbc.query("select v.*, p.name as project_name from project_versions v join projects p on p.id=v.project_id "
                + "where v.project_id=? order by v.version_number desc", (rs, row) -> version(rs), projectId);
    }

    public VersionRecord version(String projectId, String versionId) {
        List<VersionRecord> result = jdbc.query("select v.*, p.name as project_name from project_versions v join projects p on p.id=v.project_id "
                + "where v.project_id=? and v.id=?", (rs, row) -> version(rs), projectId, versionId);
        if (result.isEmpty()) throw new IllegalArgumentException("评估版本不存在");
        return result.get(0);
    }

    public List<VersionRecord> allVersions() {
        return jdbc.query("select v.*, p.name as project_name from project_versions v join projects p on p.id=v.project_id "
                + "order by v.created_at desc limit 200", (rs, row) -> version(rs));
    }

    public Map<String, Object> compareVersions(String projectId, String fromId, String toId) {
        VersionRecord from = version(projectId, fromId);
        VersionRecord to = version(projectId, toId);
        Map<String, ProjectFeature> left = new LinkedHashMap<>();
        Map<String, ProjectFeature> right = new LinkedHashMap<>();
        for (ProjectFeature feature : from.features()) left.put(feature.id(), feature);
        for (ProjectFeature feature : to.features()) right.put(feature.id(), feature);
        List<ProjectFeature> added = right.values().stream().filter(feature -> !left.containsKey(feature.id())).toList();
        List<ProjectFeature> removed = left.values().stream().filter(feature -> !right.containsKey(feature.id())).toList();
        List<Map<String, Object>> changed = new ArrayList<>();
        for (ProjectFeature before : left.values()) {
            ProjectFeature after = right.get(before.id());
            if (after == null) continue;
            Map<String, Object> diffBefore = new LinkedHashMap<>();
            Map<String, Object> diffAfter = new LinkedHashMap<>();
            compare(diffBefore, diffAfter, "countingItemName", before.countingItemName(), after.countingItemName());
            compare(diffBefore, diffAfter, "functionCategory", before.functionCategory(), after.functionCategory());
            compare(diffBefore, diffAfter, "complexityLevel", before.complexityLevel(), after.complexityLevel());
            compare(diffBefore, diffAfter, "reuseLevel", before.reuseLevel(), after.reuseLevel());
            compare(diffBefore, diffAfter, "modificationType", before.modificationType(), after.modificationType());
            compare(diffBefore, diffAfter, "originalDescription", before.originalDescription(), after.originalDescription());
            compare(diffBefore, diffAfter, "included", before.included(), after.included());
            compare(diffBefore, diffAfter, "identificationStatus", before.identificationStatus(), after.identificationStatus());
            if (!diffBefore.isEmpty()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", before.id());
                row.put("code", before.code());
                row.put("name", after.countingItemName());
                row.put("before", diffBefore);
                row.put("after", diffAfter);
                changed.add(row);
            }
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("from", Map.of("id", from.id(), "label", from.label(), "createdAt", from.createdAt()));
        output.put("to", Map.of("id", to.id(), "label", to.label(), "createdAt", to.createdAt()));
        output.put("added", added);
        output.put("removed", removed);
        output.put("changed", changed);
        output.put("ufpDelta", to.result().ufpTotal().subtract(from.result().ufpTotal()));
        output.put("costMedianDelta", to.result().costWan().get("median").subtract(from.result().costWan().get("median")));
        return output;
    }

    public ReportRecord saveReportRecord(String projectId, String versionId, String fileName, String format,
                                         String templateId, boolean draft, String storageName, long sizeBytes) {
        ProjectCore core = core(projectId);
        String id = UUID.randomUUID().toString();
        String now = now();
        String templateName = templateId.equals(core.templateId()) && core.templateName() != null && !core.templateName().isBlank()
                ? core.templateName() : settingsService.templateName(templateId);
        jdbc.update("insert into report_records(id,project_id,version_id,file_name,format,template_id,template_name,is_draft,storage_name,size_bytes,created_at) values(?,?,?,?,?,?,?,?,?,?,?)",
                id, projectId, versionId, fileName, format, templateId, templateName, draft ? 1 : 0, storageName, sizeBytes, now);
        if (!draft) {
            jdbc.update("update projects set status=?, updated_at=? where id=?", STATUS_COMPLETED, now, projectId);
        }
        audit(projectId, "REPORT_GENERATED", "REPORT", id,
                Map.of("format", format, "draft", draft, "fileName", fileName));
        return new ReportRecord(id, projectId, core.name(), versionId, fileName, format, templateId, templateName, draft, sizeBytes, now);
    }

    public ReportRecord report(String id) {
        List<ReportRecord> rows = jdbc.query("select r.*, p.name as project_name, p.template_name as project_template_name, p.template_id as project_template_id from report_records r join projects p on p.id=r.project_id where r.id=?",
                (rs, row) -> report(rs), id);
        if (rows.isEmpty()) throw new IllegalArgumentException("报告记录不存在");
        return rows.get(0);
    }

    public String reportStorageName(String reportId) {
        List<String> rows = jdbc.query("select storage_name from report_records where id=?", (rs, row) -> rs.getString(1), reportId);
        if (rows.isEmpty()) throw new IllegalArgumentException("报告记录不存在");
        return rows.get(0);
    }

    public List<ReportRecord> reports(String projectId) {
        if (projectId == null) {
            return jdbc.query("select r.*, p.name as project_name, p.template_name as project_template_name, p.template_id as project_template_id from report_records r join projects p on p.id=r.project_id order by r.created_at desc limit 100",
                    (rs, row) -> report(rs));
        }
        return jdbc.query("select r.*, p.name as project_name, p.template_name as project_template_name, p.template_id as project_template_id from report_records r join projects p on p.id=r.project_id where r.project_id=? order by r.created_at desc",
                (rs, row) -> report(rs), projectId);
    }

    public Map<String, Object> dashboard() {
        List<ProjectSummary> projects = listProjects();
        List<ProjectSummary> recent = projects.stream().limit(6).toList();
        int pendingProjects = (int) projects.stream().filter(p -> !STATUS_COMPLETED.equals(p.status()) && !STATUS_ARCHIVED.equals(p.status())).count();
        int pendingFeatures = projects.stream().mapToInt(ProjectSummary::pendingCount).sum();
        int completed = (int) projects.stream().filter(p -> STATUS_COMPLETED.equals(p.status())).count();
        int readyToVersion = (int) projects.stream().filter(p -> STATUS_READY.equals(p.status())).count();
        int draftProjects = (int) projects.stream().filter(p -> STATUS_DRAFT.equals(p.status())).count();
        long draftReports = reports(null).stream().filter(ReportRecord::draft).count();
        List<Map<String, Object>> todos = new ArrayList<>();
        if (pendingFeatures > 0) todos.add(Map.of("count", pendingFeatures, "text", "条功能待人工确认", "type", "review"));
        if (readyToVersion > 0) todos.add(Map.of("count", readyToVersion, "text", "个项目待保存方案版本", "type", "cost"));
        if (draftReports > 0) todos.add(Map.of("count", draftReports, "text", "份草稿报告待生成正式版", "type", "reports"));
        if (draftProjects > 0) todos.add(Map.of("count", draftProjects, "text", "个项目尚未导入功能清单", "type", "import"));
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("projectCount", projects.size());
        output.put("pendingProjects", pendingProjects);
        output.put("pendingFeatures", pendingFeatures);
        output.put("completedProjects", completed);
        output.put("recentProjects", recent);
        output.put("todos", todos);
        output.put("recentReports", reports(null).stream().limit(5).toList());
        return output;
    }

    public Map<String, Object> auditBundle(String projectId, int limit) {
        int bounded = Math.max(1, Math.min(limit, 300));
        List<Map<String, Object>> events = jdbc.query(
                "select * from audit_events where project_id=? order by occurred_at desc limit ?", (rs, row) -> {
                    Map<String, Object> event = new LinkedHashMap<>();
                    event.put("id", rs.getString("id"));
                    event.put("projectId", rs.getString("project_id"));
                    event.put("actor", rs.getString("actor"));
                    event.put("action", rs.getString("action"));
                    event.put("resourceType", rs.getString("resource_type"));
                    event.put("resourceId", rs.getString("resource_id"));
                    event.put("metadata", readMap(rs.getString("metadata_json")));
                    event.put("occurredAt", rs.getString("occurred_at"));
                    return event;
                }, projectId, bounded);
        List<FeatureChange> changes = jdbc.query(
                "select * from feature_changes where project_id=? order by occurred_at desc limit ?", (rs, row) ->
                        new FeatureChange(rs.getString("id"), rs.getString("feature_id"), rs.getString("action"),
                                readMap(rs.getString("before_json")), readMap(rs.getString("after_json")),
                                rs.getString("reason"), rs.getString("actor"), rs.getString("occurred_at")),
                projectId, bounded);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("events", events);
        output.put("changes", changes);
        return output;
    }

    public Map<String, Object> systemInfo() {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("storageMode", "SQLite");
        output.put("databaseUrl", datasourceUrl);
        output.put("uploadDir", uploadDir);
        output.put("reportDir", reportDir.toString());
        output.put("aiEnabled", aiEnabled);
        output.put("aiConfigured", aiEnabled && identificationAdvisor.isPresent());
        output.put("modelLabel", modelLabel);
        output.put("projectCount", listProjects().size());
        output.put("versionCount", allVersions().size());
        output.put("reportCount", reports(null).size());
        return output;
    }

    public void audit(String projectId, String action, String resourceType, String resourceId, Map<String, Object> metadata) {
        jdbc.update("insert into audit_events(id,project_id,actor,action,resource_type,resource_id,metadata_json,occurred_at) values(?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), projectId, ACTOR, action, resourceType, resourceId,
                json(metadata == null ? Map.of() : metadata), now());
    }

    private void insertImportedFeature(String projectId, int seq, String sourceFile, Map<String, Object> row) {
        @SuppressWarnings("unchecked")
        Map<String, Object> analysis = row.get("analysis") instanceof Map<?, ?> map
                ? new LinkedHashMap<>((Map<String, Object>) map) : new LinkedHashMap<>();
        boolean excluded = Boolean.TRUE.equals(analysis.get("excluded"));
        String categorySource = String.valueOf(analysis.getOrDefault("category_source", ""));
        String status = excluded ? FEATURE_EXCLUDED
                : ("SEMANTIC_ADVISOR".equals(categorySource) || "SPLIT_RULE".equals(categorySource)
                ? FEATURE_PENDING_CONFIRMATION : FEATURE_IDENTIFIED);
        Integer sourceRow = intOrNull(row.get("source_row"));
        String location = text(row.get("source_location"));
        if (location.isEmpty() && sourceRow != null) location = sourceFile + "!第" + sourceRow + "行";
        Double confidence = decimalOrNull(analysis.get("semantic_confidence"));
        String basis = text(analysis.get("semantic_basis"));
        if (basis.isEmpty()) basis = text(analysis.get("category_basis"));
        String evidence = text(analysis.get("semantic_evidence"));
        String id = UUID.randomUUID().toString();
        String normalizedCategory = normalizeCategory(text(row.get("function_category")));
        ProjectFeature feature = new ProjectFeature(id, String.format("F-%04d", seq),
                schemaMigrator.allocateFpaId(projectId, normalizedCategory), projectId, seq, sourceRow,
                sourceFile, location, text(row.get("system_name")), text(row.get("subsystem_name")),
                text(row.get("module_level_1")), text(row.get("module_level_2")), text(row.get("module_level_3")),
                text(row.get("module_level_4")), text(row.get("original_description")), text(row.get("counting_item_name")),
                normalizedCategory, normalizeLevel(text(row.get("complexity_level"))),
                normalizeLevel(text(row.get("reuse_level"))), normalizeModification(text(row.get("modification_type"))),
                text(row.get("remark")), !excluded, decimalOrBig(row.get("quantity"), BigDecimal.ONE),
                decimalOrBig(row.get("ufp_override"), null), decimalOrBig(row.get("us_override"), null), status,
                confidence, "SEMANTIC_ADVISOR".equals(categorySource) ? basis : null, basis.isEmpty() ? null : basis,
                evidence.isEmpty() ? null : evidence, text(analysis.get("ai_uncertainty")).isEmpty() ? null : text(analysis.get("ai_uncertainty")),
                analysis, null, null, now());
        insertFeature(feature);
    }

    private void insertFeature(ProjectFeature f) {
        jdbc.update("insert into project_features(id,project_id,feature_code,seq,source_row,source_file,source_location,"
                        + "system_name,subsystem_name,module_level_1,module_level_2,module_level_3,module_level_4,"
                        + "original_description,counting_item_name,function_category,complexity_level,reuse_level,"
                        + "modification_type,remark,included,quantity,ufp_override,us_override,identification_status,"
                        + "ai_confidence,business_meaning,basis,evidence,uncertainty,analysis_json,confirmed_by,confirmed_at,updated_at,fpa_id) "
                        + "values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                f.id(), f.projectId(), f.code(), f.seq(), f.sourceRow(), f.sourceFile(), f.sourceLocation(),
                f.systemName(), f.subsystemName(), f.moduleLevel1(), f.moduleLevel2(), f.moduleLevel3(), f.moduleLevel4(),
                f.originalDescription(), f.countingItemName(), f.functionCategory(), f.complexityLevel(), f.reuseLevel(),
                f.modificationType(), f.remark(), f.included() ? 1 : 0, f.quantity(), f.ufpOverride(), f.usOverride(),
                f.identificationStatus(), f.aiConfidence(), f.businessMeaning(), f.basis(), f.evidence(), f.uncertainty(),
                json(f.analysis() == null ? Map.of() : f.analysis()), f.confirmedBy(), f.confirmedAt(), f.updatedAt(), f.fpaId());
    }

    private void updateFeature(ProjectFeature f) {
        jdbc.update("update project_features set system_name=?,subsystem_name=?,module_level_1=?,module_level_2=?,"
                        + "module_level_3=?,module_level_4=?,original_description=?,counting_item_name=?,function_category=?,"
                        + "complexity_level=?,reuse_level=?,modification_type=?,remark=?,included=?,quantity=?,ufp_override=?,"
                        + "us_override=?,identification_status=?,ai_confidence=?,business_meaning=?,basis=?,evidence=?,"
                        + "uncertainty=?,analysis_json=?,confirmed_by=?,confirmed_at=?,updated_at=? where id=? and project_id=?",
                f.systemName(), f.subsystemName(), f.moduleLevel1(), f.moduleLevel2(), f.moduleLevel3(), f.moduleLevel4(),
                f.originalDescription(), f.countingItemName(), f.functionCategory(), f.complexityLevel(), f.reuseLevel(),
                f.modificationType(), f.remark(), f.included() ? 1 : 0, f.quantity(), f.ufpOverride(), f.usOverride(),
                f.identificationStatus(), f.aiConfidence(), f.businessMeaning(), f.basis(), f.evidence(), f.uncertainty(),
                json(f.analysis() == null ? Map.of() : f.analysis()), f.confirmedBy(), f.confirmedAt(), f.updatedAt(),
                f.id(), f.projectId());
    }

    private ProjectFeature feature(java.sql.ResultSet rs) throws java.sql.SQLException {
        Integer sourceRow = rs.getInt("source_row");
        if (rs.wasNull()) sourceRow = null;
        Object confidenceValue = rs.getObject("ai_confidence");
        Double confidence = confidenceValue == null ? null : ((Number) confidenceValue).doubleValue();
        return new ProjectFeature(rs.getString("id"), rs.getString("feature_code"), rs.getString("fpa_id"), rs.getString("project_id"),
                rs.getInt("seq"), sourceRow, rs.getString("source_file"), rs.getString("source_location"),
                rs.getString("system_name"), rs.getString("subsystem_name"), rs.getString("module_level_1"),
                rs.getString("module_level_2"), rs.getString("module_level_3"), rs.getString("module_level_4"),
                rs.getString("original_description"), rs.getString("counting_item_name"), rs.getString("function_category"),
                rs.getString("complexity_level"), rs.getString("reuse_level"), rs.getString("modification_type"),
                rs.getString("remark"), rs.getInt("included") == 1, rs.getBigDecimal("quantity"),
                rs.getBigDecimal("ufp_override"), rs.getBigDecimal("us_override"), rs.getString("identification_status"),
                confidence, rs.getString("business_meaning"), rs.getString("basis"), rs.getString("evidence"),
                rs.getString("uncertainty"), readMap(rs.getString("analysis_json")), rs.getString("confirmed_by"),
                rs.getString("confirmed_at"), rs.getString("updated_at"));
    }

    private ProjectCore core(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ProjectCore(rs.getString("id"), rs.getString("name"), rs.getString("description"),
                rs.getString("status"), rs.getString("template_id"), rs.getString("template_name"), rs.getString("parameters_json"),
                rs.getString("created_at"), rs.getString("updated_at"));
    }

    private ProjectCore core(String id) {
        List<ProjectCore> rows = jdbc.query("select * from projects where id=?", (rs, row) -> core(rs), id);
        if (rows.isEmpty()) throw new IllegalArgumentException("项目不存在或已删除");
        return rows.get(0);
    }

    private ProjectSummary summary(ProjectCore core) {
        List<ProjectFeature> rows = features(core.id());
        int included = (int) rows.stream().filter(ProjectFeature::included).count();
        int confirmed = (int) rows.stream().filter(f -> f.included() && FEATURE_CONFIRMED.equals(f.identificationStatus())).count();
        int pending = (int) rows.stream().filter(f -> f.included() && !FEATURE_CONFIRMED.equals(f.identificationStatus())).count();
        int completedRows = (int) rows.stream().filter(f -> !f.included() || FEATURE_CONFIRMED.equals(f.identificationStatus())).count();
        double rate = rows.isEmpty() ? 0 : Math.round(completedRows * 1000.0 / rows.size()) / 10.0;
        List<String> resultRows = jdbc.query("select result_json from project_versions where project_id=? order by version_number desc limit 1",
                (rs, row) -> rs.getString(1), core.id());
        BigDecimal costMedian = null;
        if (!resultRows.isEmpty()) {
            EstimationEngine.Result result = readResult(resultRows.get(0));
            costMedian = result == null || result.costWan() == null ? null : result.costWan().get("median");
        }
        Integer versions = jdbc.queryForObject("select count(1) from project_versions where project_id=?", Integer.class, core.id());
        List<String> reports = jdbc.query("select file_name from report_records where project_id=? order by created_at desc limit 1",
                (rs, row) -> rs.getString(1), core.id());
        return new ProjectSummary(core.id(), core.name(), core.description(), core.status(), core.templateId(),
                core.templateName() == null || core.templateName().isBlank()
                        ? settingsService.templateName(core.templateId()) : core.templateName(),
                core.createdAt(), core.updatedAt(), rows.size(), included, confirmed, pending, rate,
                costMedian, versions == null ? 0 : versions, reports.isEmpty() ? null : reports.get(0));
    }

    private VersionRecord version(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new VersionRecord(rs.getString("id"), rs.getString("project_id"), rs.getString("project_name"),
                rs.getInt("version_number"), rs.getString("label"), rs.getString("scheme"), rs.getString("template_id"),
                readFeatures(rs.getString("features_json")), readMap(rs.getString("parameters_json")),
                readResult(rs.getString("result_json")), rs.getString("note"), rs.getString("created_by"),
                rs.getString("created_at"), readSnapshot(rs.getString("fpa_snapshot_json")));
    }

    private FpaContract.Snapshot readSnapshot(String json) {
        if (json == null || json.isBlank()) return null;
        try { return mapper.readValue(json, FpaContract.Snapshot.class); }
        catch (Exception exception) { throw new IllegalStateException("无法读取 FPA 分析快照", exception); }
    }

    private ReportRecord report(java.sql.ResultSet rs) throws java.sql.SQLException {
        String templateId = rs.getString("template_id");
        String templateName = rs.getString("template_name");
        if (templateName == null || templateName.isBlank()) {
            String projectTemplateName = rs.getString("project_template_name");
            templateName = templateId.equals(rs.getString("project_template_id")) && projectTemplateName != null && !projectTemplateName.isBlank()
                    ? projectTemplateName : settingsService.templateName(templateId);
        }
        return new ReportRecord(rs.getString("id"), rs.getString("project_id"), rs.getString("project_name"),
                rs.getString("version_id"), rs.getString("file_name"), rs.getString("format"),
                templateId, templateName, rs.getInt("is_draft") == 1, rs.getLong("size_bytes"),
                rs.getString("created_at"));
    }

    private void refreshProjectStatus(String projectId) {
        List<ProjectFeature> rows = features(projectId);
        List<ProjectFeature> included = rows.stream().filter(ProjectFeature::included).toList();
        String status;
        if (rows.isEmpty()) status = STATUS_DRAFT;
        else if (!included.isEmpty() && included.stream().allMatch(f -> FEATURE_CONFIRMED.equals(f.identificationStatus()))) {
            status = STATUS_READY;
        } else status = STATUS_IN_REVIEW;
        jdbc.update("update projects set status=?, updated_at=? where id=?", status, now(), projectId);
    }

    private void touch(String projectId) {
        jdbc.update("update projects set updated_at=? where id=?", now(), projectId);
    }

    private void compare(Map<String, Object> before, Map<String, Object> after, String key, Object left, Object right) {
        if (!Objects.equals(left, right)) {
            before.put(key, left);
            after.put(key, right);
        }
    }

    private void insertChange(String projectId, String featureId, String action, Map<String, Object> before,
                              Map<String, Object> after, String reason, String now) {
        jdbc.update("insert into feature_changes(id,project_id,feature_id,action,before_json,after_json,reason,actor,occurred_at) values(?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), projectId, featureId, action, json(before), json(after),
                cleanReason(reason), ACTOR, now);
    }

    private List<EstimationEngine.Feature> domainFeatures(List<ProjectFeature> features) {
        return features.stream().filter(ProjectFeature::included).map(f -> new EstimationEngine.Feature(
                f.id(), f.functionCategory(), f.complexityLevel(), f.reuseLevel(), f.quantity() == null ? BigDecimal.ONE : f.quantity(),
                f.ufpOverride(), f.usOverride(), true, f.modificationType())).toList();
    }

    public Map<String, Object> parametersMap(String json) {
        EstimationEngine.Parameters defaults = settingsService.defaultParameters();
        Map<String, Object> result = parametersToMap(defaults);
        if (json != null && !json.isBlank()) {
            result.putAll(readMap(json));
        }
        return result;
    }

    public Map<String, Object> parametersToMap(EstimationEngine.Parameters p) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stageFactor", p.stageFactor());
        result.put("applicationFactor", p.applicationFactor());
        result.put("languageFactor", p.languageFactor());
        result.put("productivityMedianHoursPerFp", p.productivityMedianHoursPerFp());
        result.put("hoursPerPersonMonth", p.hoursPerPersonMonth());
        result.put("costPerPersonMonthWan", p.costPerPersonMonthWan());
        result.put("lowProductivityMultiplier", p.lowProductivityMultiplier());
        result.put("highProductivityMultiplier", p.highProductivityMultiplier());
        result.put("distributedProcessing", p.distributedProcessing());
        result.put("performance", p.performance());
        result.put("reliability", p.reliability());
        result.put("multipleSites", p.multipleSites());
        result.put("integrityFactor", p.integrityFactor());
        result.put("teamFactor", p.teamFactor());
        return result;
    }

    public EstimationEngine.Parameters toParameters(Map<String, Object> values) {
        EstimationEngine.Parameters d = settingsService.defaultParameters();
        Map<String, Object> safe = values == null ? Map.of() : values;
        return new EstimationEngine.Parameters(
                decimalOrBig(safe.get("stageFactor"), d.stageFactor()),
                decimalOrBig(safe.get("applicationFactor"), d.applicationFactor()),
                decimalOrBig(safe.get("languageFactor"), d.languageFactor()),
                decimalOrBig(safe.get("productivityMedianHoursPerFp"), d.productivityMedianHoursPerFp()),
                decimalOrBig(safe.get("hoursPerPersonMonth"), d.hoursPerPersonMonth()),
                decimalOrBig(safe.get("costPerPersonMonthWan"), d.costPerPersonMonthWan()),
                decimalOrBig(safe.get("lowProductivityMultiplier"), d.lowProductivityMultiplier()),
                decimalOrBig(safe.get("highProductivityMultiplier"), d.highProductivityMultiplier()),
                decimalOrBig(safe.get("distributedProcessing"), BigDecimal.ZERO).intValueExact(),
                decimalOrBig(safe.get("performance"), BigDecimal.ZERO).intValueExact(),
                decimalOrBig(safe.get("reliability"), BigDecimal.ZERO).intValueExact(),
                decimalOrBig(safe.get("multipleSites"), BigDecimal.ZERO).intValueExact(),
                decimalOrBig(safe.get("integrityFactor"), BigDecimal.ONE),
                decimalOrBig(safe.get("teamFactor"), BigDecimal.ONE));
    }

    private List<ProjectFeature> readFeatures(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return mapper.readValue(json, new TypeReference<List<ProjectFeature>>() {}); }
        catch (Exception exception) { throw new IllegalStateException("无法读取功能项快照", exception); }
    }

    private Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try { return mapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {}); }
        catch (Exception exception) { return Map.of(); }
    }

    private EstimationEngine.Result readResult(String json) {
        if (json == null || json.isBlank()) return null;
        try { return mapper.readValue(json, EstimationEngine.Result.class); }
        catch (Exception exception) { throw new IllegalStateException("无法读取测算结果快照", exception); }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception exception) { throw new IllegalStateException("无法序列化项目数据", exception); }
    }

    private String normalizeTemplate(String value) {
        if (value == null || value.isBlank()) return settingsService.defaultTemplate();
        if (settingsService.hasTemplate(value)) return value;
        throw new IllegalArgumentException("请选择有效的评估模板");
    }

    private String normalizeCategory(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "内部逻辑文件", "ILF" -> "ILF";
            case "外部接口文件", "EIF" -> "EIF";
            case "外部输入", "EI" -> "EI";
            case "外部输出", "EO" -> "EO";
            case "外部查询", "EQ" -> "EQ";
            default -> normalized;
        };
    }

    private String normalizeLevel(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "LOW", "低" -> "LOW";
            case "MEDIUM", "中" -> "MEDIUM";
            case "HIGH", "高" -> "HIGH";
            default -> normalized;
        };
    }

    private String normalizeModification(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "NEW", "新增", "新建" -> "NEW";
            case "MODIFIED", "MODIFY", "修改", "改造" -> "MODIFIED";
            case "DELETED", "DELETE", "删除", "下线" -> "DELETED";
            default -> normalized;
        };
    }

    private String valueOrKeep(String incoming, String existing) {
        return incoming == null ? existing : incoming.trim();
    }

    private String clean(String value) { return value == null ? "" : value.trim(); }
    private String cleanReason(String value) { return value == null || value.isBlank() ? "评估人员调整" : value.trim(); }
    private String text(Object value) { return value == null ? "" : value.toString().trim(); }
    private String now() { return Instant.now().toString(); }
    private Integer intOrNull(Object value) { try { return value == null ? null : Integer.valueOf(value.toString().trim()); } catch (Exception e) { return null; } }
    private Double decimalOrNull(Object value) { try { return value == null ? null : Double.valueOf(value.toString().trim()); } catch (Exception e) { return null; } }
    private BigDecimal decimalOrBig(Object value, BigDecimal fallback) {
        if (value == null) return fallback;
        try { return new BigDecimal(value.toString().trim()); } catch (Exception e) { return fallback; }
    }

    private record ProjectCore(String id, String name, String description, String status, String templateId, String templateName,
                               String parametersJson, String createdAt, String updatedAt) {}
}

