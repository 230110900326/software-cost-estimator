package com.example.estimator.project;

import com.example.estimator.importing.WorkbookStore;
import com.example.estimator.domain.StandardRules;
import com.example.estimator.project.ProjectModels.FeatureChange;
import com.example.estimator.project.ProjectModels.FeaturePatch;
import com.example.estimator.project.ProjectModels.ProjectFeature;
import com.example.estimator.project.ProjectModels.VersionRecord;
import com.example.estimator.reporting.ReportService;
import com.example.estimator.settings.AppSettingsService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"app.ai.enabled=false"})
class ProjectWorkflowIntegrationTest {
    private static final Path ROOT = createRoot();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String db = ROOT.resolve("estimator-test.db").toAbsolutePath().toString().replace('\\', '/');
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + db);
        registry.add("app.upload-dir", () -> ROOT.resolve("uploads").toString());
        registry.add("app.report-dir", () -> ROOT.resolve("reports").toString());
    }

    @Autowired ProjectService projects;
    @Autowired ReportService reports;
    @Autowired WorkbookStore workbookStore;
    @Autowired BudgetService budgets;
    @Autowired AppSettingsService settings;
    @Autowired JdbcTemplate jdbc;

    @Test
    void customTemplatesCanBeCreatedEditedAndDeletedWithoutBreakingProjects() throws Exception {
        Map<String, Object> input = new java.util.LinkedHashMap<>(settings.templateParameters("standard"));
        input.put("name", "地区标准模板测试");
        input.put("baseTemplateId", "standard");
        String id = null;
        String projectId = null;
        try {
            Map<String, Object> created = settings.createTemplate(input);
            id = (String) created.get("id");
            assertTrue(id.startsWith("custom-"));
            assertTrue(settings.templates().containsKey(id));
            assertEquals("standard", settings.baseTemplateId(id));
            Map<String, Object> duplicateInput = input;
            assertThrows(IllegalArgumentException.class, () -> settings.createTemplate(duplicateInput));
            input.put("name", "地区标准模板修订");
            input.put("costPerPersonMonthWan", 2.8);
            settings.updateTemplateParameters(id, input);
            settings.updateGeneralConfig(Map.of("defaultTemplate", id));
            assertEquals(id, settings.defaultTemplate());
            String defaultId = id;
            assertThrows(IllegalArgumentException.class, () -> settings.deleteTemplate(defaultId));
            settings.resetGeneralConfig();
            projectId = projects.createProject("自定义模板项目", "", id).project().id();
            assertEquals("地区标准模板修订", projects.getProject(projectId).project().templateName());
            assertEquals(2.8, ((Number) projects.getProject(projectId).parameters().get("costPerPersonMonthWan")).doubleValue());
            assertEquals("地区标准模板修订", settings.templateName(id));
            String usedId = id;
            assertThrows(IllegalArgumentException.class, () -> settings.deleteTemplate(usedId));
            projects.deleteProject(projectId);
            projectId = null;
            settings.deleteTemplate(id);
            assertFalse(settings.templates().containsKey(id));
            assertFalse(settings.hasTemplate(id));
            id = null;

            input = new java.util.LinkedHashMap<>(settings.templateParameters("modification"));
            input.put("name", "地区修改模板测试");
            input.put("baseTemplateId", "modification");
            id = (String) settings.createTemplate(input).get("id");
            assertEquals("modification", settings.baseTemplateId(id));
            projectId = projects.createProject("修改口径项目", "", id).project().id();
            assertEquals(id, projects.getProject(projectId).project().templateId());
            assertEquals(0, projects.calculate(projectId, null, id).usTotal().signum());
            var report = reports.generate(projectId, null, "xlsx", true, null);
            assertEquals(id, report.templateId());
            try (var workbook = new XSSFWorkbook(Files.newInputStream(reports.reportPath(report.id())))) {
                assertNotNull(workbook.getSheet("规模估算"));
            }
        } finally {
            settings.resetGeneralConfig();
            if (projectId != null) projects.deleteProject(projectId);
            if (id != null && settings.hasTemplate(id)) settings.deleteTemplate(id);
        }
    }

    @Test
    void templatePresetIsCopiedIntoNewProjectAndBudgetIsProjectScoped() {
        Map<String, Object> preset = settings.templateParameters("standard");
        Map<String, Object> customized = new java.util.LinkedHashMap<>(preset);
        customized.put("costPerPersonMonthWan", 2.5);
        customized.put("distributedProcessing", 1);
        customized.put("integrityFactor", 1.1);
        customized.put("teamFactor", 1.2);
        customized.put("name", "江西省标准开发评估模板");
        String first = null;
        String second = null;
        try {
            settings.updateTemplateParameters("standard", customized);
            first = projects.createProject("预设预算测试一", "", "standard").project().id();
            assertEquals(2.5, ((Number) projects.getProject(first).parameters().get("costPerPersonMonthWan")).doubleValue());
            assertEquals(1, ((Number) projects.getProject(first).parameters().get("distributedProcessing")).intValue());
            assertEquals(1.1, ((Number) projects.getProject(first).parameters().get("integrityFactor")).doubleValue());
            assertEquals("江西省标准开发评估模板", projects.getProject(first).project().templateName());
            var report = projects.saveReportRecord(first, null, "测试报告.xlsx", "xlsx", "standard", true, "test-report.xlsx", 1);
            assertEquals("江西省标准开发评估模板", report.templateName());
            BudgetService.Budget saved = budgets.save(first, new BigDecimal("80"),
                    new BigDecimal("100"), new BigDecimal("120.5"), "初始预算");
            assertEquals(0, saved.highWan().compareTo(new BigDecimal("120.5")));
            assertEquals(0, budgets.get(first).medianWan().compareTo(new BigDecimal("100")));
            assertEquals("初始预算", saved.note());
            assertThrows(IllegalArgumentException.class, () -> budgets.save(saved.projectId(),
                    new BigDecimal("110"), new BigDecimal("100"), new BigDecimal("120"), ""));
            assertThrows(IllegalArgumentException.class, () -> budgets.save(saved.projectId(),
                    new BigDecimal("-1"), BigDecimal.ZERO, BigDecimal.ONE, ""));

            customized.put("costPerPersonMonthWan", 3.5);
            customized.put("distributedProcessing", -1);
            customized.put("name", "浙江省标准开发评估模板");
            settings.updateTemplateParameters("standard", customized);
            second = projects.createProject("预设预算测试二", "", "standard").project().id();
            assertEquals(2.5, ((Number) projects.getProject(first).parameters().get("costPerPersonMonthWan")).doubleValue());
            assertEquals(1, ((Number) projects.getProject(first).parameters().get("distributedProcessing")).intValue());
            assertEquals(-1, ((Number) projects.getProject(second).parameters().get("distributedProcessing")).intValue());
            assertEquals(3.5, ((Number) projects.getProject(second).parameters().get("costPerPersonMonthWan")).doubleValue());
            assertEquals("江西省标准开发评估模板", projects.getProject(first).project().templateName());
            assertEquals("浙江省标准开发评估模板", projects.getProject(second).project().templateName());
            assertEquals("江西省标准开发评估模板", projects.report(report.id()).templateName());
            assertEquals("江西省标准开发评估模板", projects.reports(first).get(0).templateName());
            jdbc.update("update report_records set template_name=null where id=?", report.id());
            assertEquals("江西省标准开发评估模板", projects.report(report.id()).templateName());
            assertNull(budgets.get(second).lowWan());
            projects.deleteProject(first);
            assertThrows(IllegalArgumentException.class, () -> budgets.get(saved.projectId()));
            first = null;
        } finally {
            if (first != null) projects.deleteProject(first);
            if (second != null) projects.deleteProject(second);
            settings.resetTemplateParameters("standard");
        }
    }

    @Test
    void completesPersistentAssessmentWorkflowWithManualReviewAndReports() throws Exception {
        String uploadId = "a".repeat(32);
        byte[] excel = workbook();
        workbookStore.saveChunk(uploadId, 0, excel);
        workbookStore.completeChunks(uploadId, "功能清单.xlsx", 1);

        var created = projects.createProject("端到端测试项目", "验证项目、确认、版本、报告与追溯", "standard");
        String projectId = created.project().id();
        projects.attachFile(projectId, uploadId, "功能清单.xlsx");
        Map<String, Integer> mapping = Map.of(
                "system_name", 1, "subsystem_name", 2, "module_level_1", 3, "module_level_2", 4,
                "counting_item_name", 4, "original_description", 5, "remark", 6);

        List<ProjectFeature> features = projects.extractIntoProject(projectId, uploadId, "功能清单", 1, 2, mapping);
        assertEquals(6, features.size());
        assertEquals(4, features.stream().filter(feature -> "账号".equals(subject(feature)) && feature.included()).count());
        assertTrue(features.stream().anyMatch(feature -> !feature.included()
                && feature.identificationStatus().equals("EXCLUDED")));
        assertTrue(features.stream().allMatch(feature -> feature.sourceLocation() != null
                && feature.sourceLocation().contains("功能清单!")));
        assertTrue(features.stream().allMatch(feature -> feature.fpaId() != null
                && feature.fpaId().matches("(ILF|EIF|EI|EO|EQ|FN)-\\d{3}")));
        assertEquals(features.size(), features.stream().map(ProjectFeature::fpaId).distinct().count());

        Map<String, Object> ai = projects.analyzeWithAi(projectId, List.of());
        assertEquals(false, ai.get("enabled"));

        var draft = reports.generate(projectId, null, "docx", true, "草稿验证");
        assertTrue(draft.draft());
        assertTrue(draft.fileName().contains("草稿"));
        assertTrue(Files.size(reports.reportPath(draft.id())) > 1000);
        assertThrows(IllegalArgumentException.class, () -> reports.generate(projectId, null, "xlsx", false, null));

        VersionRecord preReviewVersion = projects.createVersion(projectId, null, null, "standard", "未人工复核版本");
        var preReviewReport = reports.generate(projectId, preReviewVersion.id(), "xlsx", false, "人工复核前报告");
        assertFalse(preReviewReport.draft());
        assertTrue(Files.size(reports.reportPath(preReviewReport.id())) > 1000);

        List<FeaturePatch> confirmations = new ArrayList<>();
        for (ProjectFeature feature : features) {
            confirmations.add(new FeaturePatch(feature.id(), feature.systemName(), feature.subsystemName(),
                    feature.moduleLevel1(), feature.moduleLevel2(), feature.moduleLevel3(), feature.moduleLevel4(),
                    feature.originalDescription(), feature.countingItemName(), feature.functionCategory(),
                    feature.complexityLevel(), feature.reuseLevel(), feature.modificationType(), feature.remark(),
                    feature.included(), feature.quantity(), true, "客户资料核对后确认"));
        }
        projects.saveFeatures(projectId, confirmations, "批量确认", false);
        var detail = projects.getProject(projectId);
        assertEquals("READY", detail.project().status());
        assertEquals(detail.project().includedCount(), detail.project().confirmedCount());

        var audit = projects.auditBundle(projectId, 100);
        assertFalse(((List<?>) audit.get("changes")).isEmpty());
        assertFalse(((List<?>) audit.get("events")).isEmpty());

        VersionRecord version = projects.createVersion(projectId, null, null, "standard", "初始确认方案");
        assertEquals(2, version.versionNumber());
        assertEquals(5, version.features().stream().filter(ProjectFeature::included).count());
        assertTrue(version.snapshot() != null);
        assertEquals("1.0", version.snapshot().schemaVersion());
        assertTrue(version.snapshot().validation().consistent(), () -> version.snapshot().validation().errors().toString());
        assertEquals(StandardRules.CODE, version.snapshot().standard().code());
        assertEquals(StandardRules.REPORT_LABEL, version.snapshot().standard().resultLabel());
        assertTrue(version.snapshot().standard().fullyCompliant());
        assertEquals(5, version.snapshot().functions().size());
        assertEquals(5, version.snapshot().functions().stream().map(item -> item.id()).distinct().count());
        assertEquals(1, version.snapshot().rejected().size());
        assertEquals("COMPLETED", projects.getProject(projectId).project().status());

        for (String format : List.of("xlsx", "docx", "pdf")) {
            var report = reports.generate(projectId, version.id(), format, false, "正式评估报告");
            assertFalse(report.draft());
            assertEquals("正式评估报告." + format, report.fileName());
            assertTrue(Files.size(reports.reportPath(report.id())) > 1000, format);
        }

        var history = projects.allVersions();
        assertTrue(history.stream().anyMatch(item -> item.id().equals(version.id())));
        assertEquals(4, projects.reports(projectId).stream().filter(report -> !report.draft()).count());
    }

    @Test
    void recordsHumanEditsAndDuplicateMergesWithBeforeAndAfterTrace() throws Exception {
        String uploadId = "b".repeat(32);
        workbookStore.saveChunk(uploadId, 0, workbook());
        workbookStore.completeChunks(uploadId, "功能清单.xlsx", 1);
        String projectId = projects.createProject("人工调整与合并测试", "", "standard").project().id();
        projects.attachFile(projectId, uploadId, "功能清单.xlsx");
        Map<String, Integer> mapping = Map.of(
                "system_name", 1, "subsystem_name", 2, "module_level_1", 3, "module_level_2", 4,
                "counting_item_name", 4, "original_description", 5, "remark", 6);
        List<ProjectFeature> before = projects.extractIntoProject(projectId, uploadId, "功能清单", 1, 2, mapping);
        ProjectFeature first = before.get(0);

        projects.saveFeatures(projectId, List.of(new FeaturePatch(first.id(), first.systemName(), first.subsystemName(),
                first.moduleLevel1(), first.moduleLevel2(), first.moduleLevel3(), first.moduleLevel4(),
                first.originalDescription(), "账号新增维护", first.functionCategory(), "HIGH", first.reuseLevel(),
                "NEW", "人工复核调整", true, first.quantity(), false, "确认复杂度和计数项名称")), "人工复核", false);
        ProjectFeature edited = projects.features(projectId).stream().filter(item -> item.id().equals(first.id())).findFirst().orElseThrow();
        assertEquals("账号新增维护", edited.countingItemName());
        assertEquals("HIGH", edited.complexityLevel());
        assertEquals("PENDING_CONFIRMATION", edited.identificationStatus());

        List<ProjectFeature> merged = projects.mergeFeatures(projectId, List.of(first.id(), before.get(1).id()),
                "账号统一维护", "合并重复的账号操作");
        assertEquals(5, merged.size());
        ProjectFeature target = merged.stream().filter(item -> item.id().equals(first.id())).findFirst().orElseThrow();
        assertEquals("账号统一维护", target.countingItemName());
        assertEquals("PENDING_CONFIRMATION", target.identificationStatus());

        var audit = projects.auditBundle(projectId, 100);
        @SuppressWarnings("unchecked")
        List<FeatureChange> changes = (List<FeatureChange>) audit.get("changes");
        assertTrue(changes.stream().anyMatch(change -> "EDIT".equals(change.action())
                && change.reason().contains("确认复杂度")));
        assertTrue(changes.stream().anyMatch(change -> "MERGED".equals(change.action())));
        assertTrue(changes.stream().anyMatch(change -> "MERGE_TARGET".equals(change.action())));
    }

    @Test
    void updatesAndDeletesProject() {
        String projectId = projects.createProject("项目编辑测试", "原始说明", "standard").project().id();

        var updated = projects.updateProject(projectId, "项目编辑测试（已修改）", "更新后的说明", "modification");

        assertEquals("项目编辑测试（已修改）", updated.project().name());
        assertEquals("更新后的说明", updated.project().description());
        assertEquals("modification", updated.project().templateId());
        assertThrows(IllegalArgumentException.class,
                () -> projects.updateProject(projectId, "超".repeat(121), null, null));

        projects.deleteProject(projectId);

        assertThrows(IllegalArgumentException.class, () -> projects.getProject(projectId));
        assertTrue(projects.listProjects().stream().noneMatch(project -> project.id().equals(projectId)));
    }

    private String subject(ProjectFeature feature) {
        return feature.countingItemName() == null ? "" : feature.countingItemName().replaceAll("(新增|查询|修改|删除)$", "");
    }

    private byte[] workbook() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("功能清单");
            String[] headers = {"系统", "子系统", "一级功能模块", "二级功能模块", "主要功能", "备注"};
            for (int index = 0; index < headers.length; index++) sheet.createRow(0).createCell(index).setCellValue(headers[index]);
            String[][] rows = {
                    {"房屋系统", "交易子系统", "账号管理", "账号管理", "支持新增、查询、修改和删除账号", ""},
                    {"房屋系统", "交易子系统", "合同管理", "合同管理", "支持查询合同列表", ""},
                    {"房屋系统", "交易子系统", "项目文档", "测试记录", "测试活动记录", "测试活动"},
            };
            for (int rowIndex = 0; rowIndex < rows.length; rowIndex++) {
                var row = sheet.createRow(rowIndex + 1);
                for (int column = 0; column < rows[rowIndex].length; column++) {
                    row.createCell(column).setCellValue(rows[rowIndex][column]);
                }
            }
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static Path createRoot() {
        try { return Files.createTempDirectory("estimator-workflow-test-"); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }
}
