package com.example.estimator.reporting;

import com.example.estimator.api.ApiDtos.FeatureInput;
import com.example.estimator.domain.EstimationEngine;
import com.example.estimator.domain.StandardRules;
import com.example.estimator.project.ProjectModels.ProjectDetail;
import com.example.estimator.project.ProjectModels.ProjectFeature;
import com.example.estimator.project.ProjectModels.ReportRecord;
import com.example.estimator.project.ProjectModels.VersionRecord;
import com.example.estimator.project.ProjectService;
import com.example.estimator.settings.AppSettingsService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class ReportService {
    private static final String ACTOR = "local-user";
    private final ProjectService projects;
    private final TemplateExportService excelExport;
    private final AppSettingsService settings;
    private final EstimationEngine engine = new EstimationEngine();
    private final Path reportDir;

    public ReportService(ProjectService projects, TemplateExportService excelExport, AppSettingsService settings,
                         @Value("${app.report-dir:../data/reports}") String reportDir) {
        this.projects = projects;
        this.excelExport = excelExport;
        this.settings = settings;
        this.reportDir = Path.of(reportDir).toAbsolutePath().normalize();
    }

    public ReportRecord generate(String projectId, String versionId, String format, boolean draft, String customName)
            throws Exception {
        ProjectDetail detail = projects.getProject(projectId);
        List<ProjectFeature> features;
        EstimationEngine.Parameters parameters;
        EstimationEngine.Result result;
        String template;
        if (versionId != null && !versionId.isBlank()) {
            VersionRecord version = projects.version(projectId, versionId);
            features = version.features();
            parameters = projects.toParameters(version.snapshot() == null ? version.parameters() : version.snapshot().parameters());
            result = version.snapshot() != null && version.snapshot().result() != null ? version.snapshot().result() : version.result();
            template = version.snapshot() == null ? version.templateId() : version.snapshot().templateId();
        } else {
            if (!draft) throw new IllegalArgumentException("生成正式报告前请先保存一个方案版本，确保报告与最终确认数据一致");
            features = detail.features();
            parameters = projects.toParameters(detail.parameters());
            template = detail.project().templateId();
            result = "modification".equals(settings.baseTemplateId(template))
                    ? engine.calculateModification(domainFeatures(features), parameters)
                    : engine.calculate(domainFeatures(features), parameters);
        }
        String normalizedFormat = format == null ? "xlsx" : format.trim().toLowerCase(Locale.ROOT);
        if (!List.of("xlsx", "docx", "pdf").contains(normalizedFormat)) {
            throw new IllegalArgumentException("仅支持导出 xlsx、docx 或 pdf 报告");
        }
        String displayProject = detail.project().name() + (draft ? "（内部草稿）" : "");
        byte[] bytes = switch (normalizedFormat) {
            case "xlsx" -> excelExport.writeAssessmentReport(displayProject, featureInputs(features), parameters,
                    settings.pricingResponse(), settings.baseTemplateId(template));
            case "docx" -> writeDocx(displayProject, detail.project().description(), features, parameters, result, template, draft);
            default -> writePdf(displayProject, detail.project().description(), features, parameters, result, template, draft);
        };
        Files.createDirectories(reportDir);
        String storageName = UUID.randomUUID() + "." + normalizedFormat;
        Path target = reportDir.resolve(storageName).normalize();
        Files.write(target, bytes);
        String fileName = outputFileName(customName, detail.project().name(), normalizedFormat, draft);
        return projects.saveReportRecord(projectId, versionId == null || versionId.isBlank() ? null : versionId,
                fileName, normalizedFormat, template, draft, storageName, bytes.length);
    }

    public Path reportPath(String reportId) {
        String storageName = projects.reportStorageName(reportId);
        Path path = reportDir.resolve(storageName).normalize();
        if (!path.startsWith(reportDir.normalize()) || !Files.isRegularFile(path)) {
            throw new IllegalArgumentException("报告文件不存在");
        }
        return path;
    }

    private List<FeatureInput> featureInputs(List<ProjectFeature> features) {
        return features.stream().map(feature -> new FeatureInput(feature.id(), feature.systemName(),
                feature.subsystemName(), feature.moduleLevel1(), feature.moduleLevel2(), feature.originalDescription(),
                feature.countingItemName(), feature.functionCategory(), feature.complexityLevel(), feature.reuseLevel(),
                feature.remark(), feature.quantity(), feature.ufpOverride(), feature.usOverride(), feature.included(),
                feature.modificationType(), feature.moduleLevel3(), feature.moduleLevel4())).toList();
    }

    private List<EstimationEngine.Feature> domainFeatures(List<ProjectFeature> features) {
        return features.stream().filter(ProjectFeature::included).map(feature -> new EstimationEngine.Feature(
                feature.id(), feature.functionCategory(), feature.complexityLevel(), feature.reuseLevel(),
                feature.quantity() == null ? BigDecimal.ONE : feature.quantity(), feature.ufpOverride(),
                feature.usOverride(), true, feature.modificationType())).toList();
    }

    private byte[] writeDocx(String projectName, String description, List<ProjectFeature> features,
                             EstimationEngine.Parameters parameters, EstimationEngine.Result result,
                             String template, boolean draft) throws Exception {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            XWPFParagraph title = document.createParagraph();
            title.setAlignment(ParagraphAlignment.CENTER);
            addRun(title, draft ? "软件造价评估报告（内部草稿）" : "软件造价评估报告", 20, true, "1F3A5F");
            XWPFParagraph subtitle = document.createParagraph();
            subtitle.setAlignment(ParagraphAlignment.CENTER);
            addRun(subtitle, projectName, 12, false, "475467");
            addDocxHeading(document, "一、项目概况");
            addDocxText(document, "项目名称：" + projectName);
            addDocxText(document, "项目说明：" + (description == null || description.isBlank() ? "—" : description));
            addDocxText(document, "评估模板：" + templateDescription(template));
            addDocxText(document, "报告性质：" + (draft ? "内部草稿，不可作为正式交付件" : "正式确认版"));

            addDocxHeading(document, "二、评估依据与方法");
            addDocxText(document, standardBasis(template));
            addDocxText(document, "AI 仅用于候选识别、拆分与分类建议，不直接确定功能点或金额；所有正式功能项均经人工确认后，由系统规则引擎依据最终确认的功能清单、复杂度、复用程度、修改类型及基础参数确定性计算。原始资料、人工确认和调整记录保存在项目追溯日志中。");
            addDocxHeading(document, "三、功能分析");
            List<ProjectFeature> included = features.stream().filter(ProjectFeature::included).toList();
            Map<String, Long> typeCounts = new LinkedHashMap<>();
            for (String type : List.of("ILF", "EIF", "EI", "EO", "EQ")) {
                typeCounts.put(type, included.stream().filter(f -> type.equalsIgnoreCase(f.functionCategory())).count());
            }
            addDocxText(document, "纳入评估功能项 " + included.size() + " 项；排除 " + (features.size() - included.size())
                    + " 项。类型分布：" + typeCounts.entrySet().stream().map(e -> e.getKey() + " " + e.getValue() + " 项")
                    .reduce((a, b) -> a + "，" + b).orElse("—") + "。");
            XWPFTable table = document.createTable(included.size() + 1, 7);
            String[] headers = {"编号", "所属系统", "子系统", "功能模块", "计数项名称", "类别", "UFP/复杂度/复用"};
            for (int column = 0; column < headers.length; column++) setCell(table.getRow(0).getCell(column), headers[column], true);
            int rowIndex = 1;
            Map<String, EstimationEngine.ItemResult> items = new LinkedHashMap<>();
            for (EstimationEngine.ItemResult item : result.itemResults()) items.put(item.id(), item);
            for (ProjectFeature feature : included) {
                EstimationEngine.ItemResult item = items.get(feature.id());
                String[] values = {feature.code(), safe(feature.systemName()), safe(feature.subsystemName()),
                        safe(feature.moduleLevel2()), safe(feature.countingItemName()), safe(feature.functionCategory()),
                        item == null ? "—" : trim(item.ufpEach()) + " / " + item.complexity() + " / " + item.reuse()};
                for (int column = 0; column < values.length; column++) setCell(table.getRow(rowIndex).getCell(column), values[column], false);
                rowIndex++;
            }

            addDocxHeading(document, "四、规模估算");
            addDocxText(document, "未调整功能点 UFP：" + trim(result.ufpTotal()) + " 功能点（结果标识：" + resultLabel(template) + "）");
            addDocxText(document, "规模 US：" + trim(result.usTotal()));
            addDocxText(document, "调整后规模：" + trim(result.adjustedSize()));
            addDocxHeading(document, "五、费用测算");
            addDocxText(document, "基础方案（低值）：" + trim(result.effortHours().get("low")) + " 工时，"
                    + trim(result.personMonths().get("low")) + " 人月，" + trim(result.costWan().get("low")) + " 万元");
            addDocxText(document, "标准方案（中值）：" + trim(result.effortHours().get("median")) + " 工时，"
                    + trim(result.personMonths().get("median")) + " 人月，" + trim(result.costWan().get("median")) + " 万元");
            addDocxText(document, "完整方案（高值）：" + trim(result.effortHours().get("high")) + " 工时，"
                    + trim(result.personMonths().get("high")) + " 人月，" + trim(result.costWan().get("high")) + " 万元");

            addDocxHeading(document, "六、参数与调整说明");
            addDocxText(document, "生产率中值：" + trim(parameters.productivityMedianHoursPerFp())
                    + " 工时/功能点；阶段因子：" + trim(parameters.stageFactor())
                    + "；应用因子：" + trim(parameters.applicationFactor())
                    + "；语言因子：" + trim(parameters.languageFactor())
                    + "；人月费用：" + trim(parameters.costPerPersonMonthWan()) + " 万元。");
            if (draft) addDocxText(document, "本文件为系统生成的内部草稿，包含未完成审核或未确认内容，不得替代正式评估报告。");

            addDocxHeading(document, "七、评估结论");
            addDocxText(document, "在最终确认范围内，标准方案评估费用为 " + trim(result.costWan().get("median"))
                    + " 万元（基础方案 " + trim(result.costWan().get("low")) + " 万元，完整方案 "
                    + trim(result.costWan().get("high")) + " 万元）。正式交付前仍需按组织评审流程完成审核确认。");
            addDocxHeading(document, "附件：功能项描述");
            for (ProjectFeature feature : features) {
                addDocxText(document, feature.code() + " " + safe(feature.countingItemName()) + "："
                        + safe(feature.originalDescription()) + (feature.included() ? "" : "（不计入功能点）"));
            }
            document.write(output);
            return output.toByteArray();
        }
    }

    private byte[] writePdf(String projectName, String description, List<ProjectFeature> features,
                            EstimationEngine.Parameters parameters, EstimationEngine.Result result,
                            String template, boolean draft) throws IOException {
        Path fontPath = findChineseFont();
        if (fontPath == null) throw new IllegalStateException("服务器未找到可用的中文字体，无法生成 PDF 报告");
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDType0Font font = PDType0Font.load(document, new File(fontPath.toString()));
            PdfCanvas pdf = new PdfCanvas(document, font);
            pdf.title(draft ? "软件造价评估报告（内部草稿）" : "软件造价评估报告");
            pdf.center(projectName, 12);
            pdf.paragraph("报告性质：" + (draft ? "内部草稿，不可作为正式交付件" : "正式确认版"));
            pdf.heading("一、项目概况");
            pdf.paragraph("项目名称：" + projectName);
            pdf.paragraph("项目说明：" + (description == null || description.isBlank() ? "—" : description));
            pdf.paragraph("评估模板：" + templateDescription(template));
            pdf.heading("二、评估依据与方法");
            pdf.paragraph(standardBasis(template));
            pdf.paragraph("AI 仅用于候选识别、拆分与分类建议，不直接确定功能点或金额；所有正式功能项均经人工确认后，由系统规则引擎依据最终确认的功能清单、复杂度、复用程度、修改类型及基础参数确定性计算。原始资料、人工确认和调整记录保存在项目追溯日志中。");
            pdf.heading("三、功能分析");
            List<ProjectFeature> included = features.stream().filter(ProjectFeature::included).toList();
            Map<String, Long> typeCounts = new LinkedHashMap<>();
            for (String type : List.of("ILF", "EIF", "EI", "EO", "EQ")) {
                typeCounts.put(type, included.stream().filter(f -> type.equalsIgnoreCase(f.functionCategory())).count());
            }
            pdf.paragraph("纳入评估功能项 " + included.size() + " 项；排除 " + (features.size() - included.size())
                    + " 项。" + typeCounts.entrySet().stream().map(e -> e.getKey() + " " + e.getValue() + " 项")
                    .reduce((a, b) -> a + "，" + b).orElse("—") + "。");
            Map<String, EstimationEngine.ItemResult> items = new LinkedHashMap<>();
            for (EstimationEngine.ItemResult item : result.itemResults()) items.put(item.id(), item);
            pdf.table(new String[]{"编号", "系统/子系统", "功能模块", "计数项名称", "类别", "UFP"},
                    new float[]{42, 108, 100, 142, 40, 40}, included.stream().map(feature -> {
                        EstimationEngine.ItemResult item = items.get(feature.id());
                        return new String[]{feature.code(), safe(feature.systemName()) + " / " + safe(feature.subsystemName()),
                                safe(feature.moduleLevel2()), safe(feature.countingItemName()), safe(feature.functionCategory()),
                                item == null ? "—" : trim(item.ufpEach())};
                    }).toList());
            pdf.heading("四、规模与费用测算");
            pdf.paragraph("未调整功能点 UFP：" + trim(result.ufpTotal()) + " 功能点（结果标识：" + resultLabel(template) + "）；规模 US：" + trim(result.usTotal())
                    + "；调整后规模：" + trim(result.adjustedSize()) + "。");
            pdf.paragraph("基础方案：" + trim(result.effortHours().get("low")) + " 工时 / " + trim(result.personMonths().get("low"))
                    + " 人月 / " + trim(result.costWan().get("low")) + " 万元");
            pdf.paragraph("标准方案：" + trim(result.effortHours().get("median")) + " 工时 / " + trim(result.personMonths().get("median"))
                    + " 人月 / " + trim(result.costWan().get("median")) + " 万元");
            pdf.paragraph("完整方案：" + trim(result.effortHours().get("high")) + " 工时 / " + trim(result.personMonths().get("high"))
                    + " 人月 / " + trim(result.costWan().get("high")) + " 万元");
            pdf.heading("五、评估结论");
            pdf.paragraph("标准方案评估费用为 " + trim(result.costWan().get("median")) + " 万元。正式交付前仍需按组织评审流程完成审核确认。");
            if (draft) pdf.paragraph("本文件为系统生成的内部草稿，包含未完成审核或未确认内容，不得替代正式评估报告。");
            pdf.heading("附件：功能项描述");
            int number = 1;
            for (ProjectFeature feature : features) {
                pdf.paragraph(number++ + ". " + feature.code() + " " + safe(feature.countingItemName()) + "："
                        + safe(feature.originalDescription()) + (feature.included() ? "" : "（不计入功能点）"), 8);
            }
            pdf.close();
            document.save(output);
            return output.toByteArray();
        }
    }

    private Path findChineseFont() {
        for (String candidate : List.of("C:/Windows/Fonts/simhei.ttf", "C:/Windows/Fonts/Deng.ttf",
                "C:/Windows/Fonts/simfang.ttf", "/usr/share/fonts/truetype/arphic/uming.ttc",
                "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc", "/System/Library/Fonts/PingFang.ttc")) {
            Path path = Path.of(candidate);
            if (Files.isRegularFile(path) && candidate.toLowerCase(Locale.ROOT).endsWith(".ttf")) return path;
        }
        return null;
    }

    private String outputFileName(String customName, String projectName, String format, boolean draft) {
        String raw = customName == null || customName.isBlank() ? projectName + "-造价评估" : customName.trim();
        String extension = "." + format;
        if (raw.toLowerCase(Locale.ROOT).endsWith(extension)) raw = raw.substring(0, raw.length() - extension.length());
        raw = raw.replaceAll("[\\\\/:*?\"<>|]", "").trim();
        if (raw.isBlank()) raw = "软件造价评估";
        if (draft && !raw.contains("草稿")) raw += "-内部草稿";
        return raw + extension;
    }

    private String templateDescription(String template) {
        if (!"standard".equals(template) && !"modification".equals(template)) return settings.templateName(template);
        return "modification".equals(template)
                ? "GB/T 42449-2023 本地化增强/修改模板（复用程度 + 修改类型，-c）"
                : "GB/T 42449-2023 标准开发模板（复杂度 + 复用调整）";
    }

    private String resultLabel(String template) {
        return "modification".equals(settings.baseTemplateId(template)) ? StandardRules.LOCAL_ADAPTATION_LABEL : StandardRules.REPORT_LABEL;
    }

    private String standardBasis(String template) {
        String basis = "本报告功能规模测量遵循 " + StandardRules.CODE + "《" + StandardRules.TITLE
                + "》，按 ILF、EIF、EI、EO、EQ 功能类型、复杂度表与功能点权重确定性计算。";
        if ("modification".equals(settings.baseTemplateId(template))) {
            return basis + "本报告采用本地化增强/修改计价系数，结果按标准 5.10.2 标识为 "
                    + StandardRules.LOCAL_ADAPTATION_LABEL + "；功能规模标准口径以 UFP 为准，复用与修改系数仅用于组织计价调整。";
        }
        return basis + "标准功能规模结果标识为 " + StandardRules.REPORT_LABEL + "；复用程度用于后续 US 调整，不改变 UFP 的标准功能点计数。";
    }

    private void addDocxHeading(XWPFDocument document, String text) {
        XWPFParagraph paragraph = document.createParagraph();
        paragraph.setSpacingBefore(220);
        paragraph.setSpacingAfter(100);
        addRun(paragraph, text, 14, true, "1F4E8C");
    }

    private void addDocxText(XWPFDocument document, String text) {
        XWPFParagraph paragraph = document.createParagraph();
        paragraph.setSpacingAfter(80);
        addRun(paragraph, text, 10, false, "1F2937");
    }

    private void addRun(XWPFParagraph paragraph, String text, int size, boolean bold, String color) {
        XWPFRun run = paragraph.createRun();
        run.setText(text);
        run.setFontFamily("微软雅黑");
        run.setFontSize(size);
        run.setBold(bold);
        run.setColor(color);
    }

    private void setCell(XWPFTableCell cell, String text, boolean header) {
        cell.setText(text == null ? "" : text);
        for (XWPFParagraph paragraph : cell.getParagraphs()) {
            for (XWPFRun run : paragraph.getRuns()) {
                run.setFontFamily("微软雅黑");
                run.setFontSize(header ? 8 : 7);
                run.setBold(header);
            }
        }
    }

    private String safe(String value) { return value == null ? "" : value.trim(); }
    private String trim(BigDecimal value) { return value == null ? "—" : value.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }

    private static final class PdfCanvas {
        private static final float PAGE_WIDTH = PDRectangle.A4.getWidth();
        private static final float PAGE_HEIGHT = PDRectangle.A4.getHeight();
        private static final float MARGIN = 42;
        private final PDDocument document;
        private final PDType0Font font;
        private PDPageContentStream content;
        private float y;
        private int pageNumber;

        PdfCanvas(PDDocument document, PDType0Font font) throws IOException {
            this.document = document;
            this.font = font;
            newPage();
        }

        private void newPage() throws IOException {
            if (content != null) content.close();
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            content = new PDPageContentStream(document, page);
            pageNumber++;
            y = PAGE_HEIGHT - MARGIN;
            drawText("软件造价评估平台 · 第 " + pageNumber + " 页", MARGIN, 24, 7, 0.48f, 0.52f, 0.58f);
        }

        void ensure(float height) throws IOException {
            if (y - height < MARGIN + 15) newPage();
        }

        void title(String text) throws IOException {
            ensure(34);
            y -= 16;
            float width = textWidth(text, 19);
            drawText(text, (PAGE_WIDTH - width) / 2, y, 19, 0.12f, 0.22f, 0.37f);
            y -= 24;
        }

        void center(String text, float size) throws IOException {
            ensure(size + 12);
            float width = textWidth(text, size);
            drawText(text, (PAGE_WIDTH - width) / 2, y, size, 0.23f, 0.29f, 0.38f);
            y -= size + 12;
        }

        void heading(String text) throws IOException {
            ensure(29);
            y -= 15;
            drawText(text, MARGIN, y, 13, 0.12f, 0.31f, 0.55f);
            y -= 18;
        }

        void paragraph(String text, float... customSize) throws IOException {
            float size = customSize.length == 0 ? 9.5f : customSize[0];
            float lineHeight = size + 6;
            for (String line : wrap(text == null ? "" : text, size, PAGE_WIDTH - MARGIN * 2)) {
                ensure(lineHeight);
                drawText(line, MARGIN, y, size, 0.15f, 0.18f, 0.23f);
                y -= lineHeight;
            }
            y -= 2;
        }

        void table(String[] headers, float[] widths, List<String[]> rows) throws IOException {
            drawRow(headers, widths, 7.5f, true);
            for (String[] row : rows) drawRow(row, widths, 7f, false);
            y -= 4;
        }

        private void drawRow(String[] cells, float[] widths, float size, boolean header) throws IOException {
            List<List<String>> wrapped = new ArrayList<>();
            int maxLines = 1;
            for (int index = 0; index < widths.length; index++) {
                String cell = index < cells.length && cells[index] != null ? cells[index] : "";
                List<String> lines = wrap(cell, size, widths[index] - 5);
                wrapped.add(lines.isEmpty() ? List.of("") : lines);
                maxLines = Math.max(maxLines, lines.size());
            }
            float rowHeight = maxLines * (size + 3.2f) + 5;
            ensure(rowHeight + 4);
            float top = y;
            float x = MARGIN;
            for (int index = 0; index < widths.length; index++) {
                content.setNonStrokingColor(0.86f, 0.89f, 0.93f);
                content.addRect(x, y - rowHeight, widths[index], rowHeight);
                content.fill();
                if (header) {
                    content.setNonStrokingColor(0.89f, 0.92f, 0.97f);
                    content.addRect(x, y - rowHeight, widths[index], rowHeight);
                    content.fill();
                }
                float textY = y - size - 3;
                for (String line : wrapped.get(index)) {
                    drawText(line, x + 2.5f, textY, size, 0.14f, 0.18f, 0.23f);
                    textY -= size + 3.2f;
                }
                content.setStrokingColor(0.78f, 0.82f, 0.87f);
                content.addRect(x, y - rowHeight, widths[index], rowHeight);
                content.stroke();
                x += widths[index];
            }
            y -= rowHeight;
        }

        private List<String> wrap(String text, float size, float maxWidth) throws IOException {
            List<String> result = new ArrayList<>();
            for (String paragraph : text.replace("\r", "").split("\n", -1)) {
                StringBuilder line = new StringBuilder();
                for (int offset = 0; offset < paragraph.length();) {
                    int codePoint = paragraph.codePointAt(offset);
                    String ch = new String(Character.toChars(codePoint));
                    if (line.length() > 0 && textWidth(line + ch, size) > maxWidth) {
                        result.add(line.toString());
                        line.setLength(0);
                    }
                    line.append(ch);
                    offset += Character.charCount(codePoint);
                }
                result.add(line.toString());
            }
            return result;
        }

        private float textWidth(String text, float size) throws IOException {
            return font.getStringWidth(text == null ? "" : text) / 1000f * size;
        }

        private void drawText(String text, float x, float y, float size, float r, float g, float b) throws IOException {
            if (text == null || text.isEmpty()) return;
            content.beginText();
            content.setNonStrokingColor(r, g, b);
            content.setFont(font, size);
            content.newLineAtOffset(x, y);
            content.showText(text);
            content.endText();
        }

        void close() throws IOException {
            if (content != null) content.close();
        }
    }
}
