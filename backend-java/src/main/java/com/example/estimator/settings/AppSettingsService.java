package com.example.estimator.settings;

import com.example.estimator.domain.EstimationEngine;
import com.example.estimator.domain.StandardRules;
import com.example.estimator.reporting.TemplateExportService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Persistent editable pricing/general settings plus the locked GB/T 42449-2023 reference tables. */
@Service
public class AppSettingsService {
    private static final String PRICING_KEY = "pricing_config";
    private static final String GENERAL_KEY = "general_config";
    private static final String TEMPLATE_PREFIX = "template_parameters_";
    private static final Map<String, String> TEMPLATE_NAMES = Map.of(
            "standard", "GB/T 42449-2023 标准开发模板",
            "modification", "本地化增强/修改模板（-c）");
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TemplateExportService templateExport;

    public AppSettingsService(JdbcTemplate jdbc, ObjectMapper mapper, TemplateExportService templateExport) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.templateExport = templateExport;
    }

    public Map<String, Object> pricingResponse() {
        Map<String, Object> output = new LinkedHashMap<>(currentPricingConfig());
        output.putAll(effectiveGeneralConfig());
        return output;
    }

    public Map<String, Object> currentPricingConfig() {
        Map<String, Object> defaults = defaultPricingConfig();
        Map<String, Object> stored = readSetting(PRICING_KEY);
        if (stored != null) defaults.putAll(stored);
        return defaults;
    }

    public Map<String, Object> defaultPricingConfig() {
        Map<String, Object> options;
        try { options = new LinkedHashMap<>(templateExport.options()); }
        catch (Exception exception) {
            options = new LinkedHashMap<>();
            options.put("stageFactors", List.of(Map.of("label", "估算中期", "factor", 1.21)));
            options.put("applicationFactors", List.of(Map.of("label", "业务处理", "factor", 1.0)));
            options.put("languageFactors", List.of(Map.of("label", "JAVA、C++、C#、ASP.NET、PYTHON及其他同级别语言/平台", "factor", 1.0)));
            for (String key : List.of("distributedProcessingOptions", "performanceOptions", "reliabilityOptions", "multipleSitesOptions"))
                options.put(key, List.of(Map.of("label", "一般要求", "factor", 0)));
            options.put("integrityFactors", List.of(Map.of("label", "C/D级或未明确", "factor", 1)));
            options.put("teamFactors", List.of(Map.of("label", "相关项目经验", "factor", 1)));
            options.put("productivityMedianHoursPerFp", 6.19);
            options.put("hoursPerPersonMonth", 165.36);
            options.put("costPerPersonMonthWan", 1.2);
        }
        options.putIfAbsent("lowProductivityMultiplier", 0.8);
        options.putIfAbsent("highProductivityMultiplier", 1.2);
        return options;
    }

    public synchronized Map<String, Object> updatePricingConfig(Map<String, Object> input) {
        Map<String, Object> base = defaultPricingConfig();
        Map<String, Object> source = input == null ? Map.of() : input;
        base.put("stageFactors", factorList(source.get("stageFactors"), (List<?>) base.get("stageFactors"), "阶段因子"));
        base.put("applicationFactors", factorList(source.get("applicationFactors"), (List<?>) base.get("applicationFactors"), "应用类型因子"));
        base.put("languageFactors", factorList(source.get("languageFactors"), (List<?>) base.get("languageFactors"), "开发语言因子"));
        base.put("productivityMedianHoursPerFp", positive(source.get("productivityMedianHoursPerFp"), base.get("productivityMedianHoursPerFp"), "生产率中值"));
        base.put("hoursPerPersonMonth", positive(source.get("hoursPerPersonMonth"), base.get("hoursPerPersonMonth"), "每月工时"));
        base.put("costPerPersonMonthWan", positive(source.get("costPerPersonMonthWan"), base.get("costPerPersonMonthWan"), "人月费用"));
        double low = positive(source.get("lowProductivityMultiplier"), base.get("lowProductivityMultiplier"), "低生产率系数");
        double high = positive(source.get("highProductivityMultiplier"), base.get("highProductivityMultiplier"), "高生产率系数");
        if (low > 1) throw new IllegalArgumentException("低生产率系数不能大于 1");
        if (high < 1) throw new IllegalArgumentException("高生产率系数不能小于 1");
        base.put("lowProductivityMultiplier", low);
        base.put("highProductivityMultiplier", high);
        writeSetting(PRICING_KEY, base);
        return pricingResponse();
    }

    public synchronized Map<String, Object> resetPricingConfig() {
        jdbc.update("delete from app_settings where setting_key=?", PRICING_KEY);
        return pricingResponse();
    }

    public Map<String, Object> currentGeneralConfig() {
        return effectiveGeneralConfig();
    }

    public synchronized Map<String, Object> updateGeneralConfig(Map<String, Object> input) {
        Map<String, Object> source = input == null ? Map.of() : input;
        Map<String, Object> pricing = currentPricingConfig();
        String template = source.get("defaultTemplate") == null ? "standard"
                : String.valueOf(source.get("defaultTemplate")).trim();
        templateId(template);
        double stage = factorValue(source.get("defaultStageFactor"), pricing.get("stageFactors"), 1.21, "默认阶段因子");
        double app = factorValue(source.get("defaultApplicationFactor"), pricing.get("applicationFactors"), 1.0, "默认应用类型因子");
        double language = factorValue(source.get("defaultLanguageFactor"), pricing.get("languageFactors"), 1.0, "默认开发语言因子");
        Map<String, Object> general = new LinkedHashMap<>();
        general.put("defaultTemplate", template);
        general.put("defaultStageFactor", stage);
        general.put("defaultApplicationFactor", app);
        general.put("defaultLanguageFactor", language);
        writeSetting(GENERAL_KEY, general);
        return pricingResponse();
    }

    public synchronized Map<String, Object> resetGeneralConfig() {
        jdbc.update("delete from app_settings where setting_key=?", GENERAL_KEY);
        return pricingResponse();
    }

    public EstimationEngine.Parameters defaultParameters() {
        Map<String, Object> pricing = currentPricingConfig();
        Map<String, Object> general = effectiveGeneralConfig();
        return new EstimationEngine.Parameters(
                decimal(general.get("defaultStageFactor"), BigDecimal.ONE),
                decimal(general.get("defaultApplicationFactor"), BigDecimal.ONE),
                decimal(general.get("defaultLanguageFactor"), BigDecimal.ONE),
                decimal(pricing.get("productivityMedianHoursPerFp"), new BigDecimal("6.19")),
                decimal(pricing.get("hoursPerPersonMonth"), new BigDecimal("165.36")),
                decimal(pricing.get("costPerPersonMonthWan"), new BigDecimal("1.2")),
                decimal(pricing.get("lowProductivityMultiplier"), new BigDecimal("0.8")),
                decimal(pricing.get("highProductivityMultiplier"), new BigDecimal("1.2")));
    }

    public Map<String, Object> templateParameters(String templateId) {
        String id = templateId(templateId);
        Map<String, Object> result = new LinkedHashMap<>();
        EstimationEngine.Parameters defaults = defaultParameters();
        result.put("stageFactor", defaults.stageFactor());
        result.put("applicationFactor", defaults.applicationFactor());
        result.put("languageFactor", defaults.languageFactor());
        result.put("productivityMedianHoursPerFp", defaults.productivityMedianHoursPerFp());
        result.put("hoursPerPersonMonth", defaults.hoursPerPersonMonth());
        result.put("costPerPersonMonthWan", defaults.costPerPersonMonthWan());
        result.put("lowProductivityMultiplier", defaults.lowProductivityMultiplier());
        result.put("highProductivityMultiplier", defaults.highProductivityMultiplier());
        result.put("distributedProcessing", defaults.distributedProcessing());
        result.put("performance", defaults.performance());
        result.put("reliability", defaults.reliability());
        result.put("multipleSites", defaults.multipleSites());
        result.put("integrityFactor", defaults.integrityFactor());
        result.put("teamFactor", defaults.teamFactor());
        Map<String, Object> stored = readSetting(TEMPLATE_PREFIX + id);
        if (stored != null) for (String key : result.keySet()) {
            if (stored.containsKey(key)) result.put(key, stored.get(key));
        }
        Map<String, Object> pricing = currentPricingConfig();
        result.put("stageFactor", nearestFactor(result.get("stageFactor"), pricing.get("stageFactors"), 1.21));
        result.put("applicationFactor", nearestFactor(result.get("applicationFactor"), pricing.get("applicationFactors"), 1));
        result.put("languageFactor", nearestFactor(result.get("languageFactor"), pricing.get("languageFactors"), 1));
        for (String key : List.of("distributedProcessing", "performance", "reliability", "multipleSites")) {
            int score = (int) number(result.get(key), 0);
            result.put(key, score >= -1 && score <= 1 ? score : 0);
        }
        return result;
    }

    public String templateName(String templateId) {
        String id = templateId(templateId);
        Map<String, Object> stored = readSetting(TEMPLATE_PREFIX + id);
        Object name = stored == null ? null : stored.get("name");
        return name instanceof String text && !text.isBlank() ? text : TEMPLATE_NAMES.get(id);
    }

    public Map<String, Object> templatePreset(String templateId) {
        String id = templateId(templateId);
        Map<String, Object> preset = new LinkedHashMap<>(templateParameters(id));
        preset.put("id", id);
        preset.put("name", templateName(id));
        preset.put("baseTemplateId", baseTemplateId(id));
        preset.put("builtIn", TEMPLATE_NAMES.containsKey(id));
        return preset;
    }

    public Map<String, Object> templates() {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String id : customTemplateIds()) result.put(id, templatePreset(id));
        return result;
    }

    /** 内置 standard/modification 仅作为计算口径基准，不再作为可选模板暴露。 */
    private List<String> customTemplateIds() {
        return jdbc.query("select setting_key from app_settings "
                + "where setting_key like 'template_parameters_custom-%' order by updated_at, setting_key",
                (rs, row) -> rs.getString(1).substring(TEMPLATE_PREFIX.length()));
    }

    public String baseTemplateId(String templateId) {
        String id = templateId(templateId);
        if (TEMPLATE_NAMES.containsKey(id)) return id;
        Object base = readSetting(TEMPLATE_PREFIX + id).get("baseTemplateId");
        return "modification".equals(base) ? "modification" : "standard";
    }

    public synchronized Map<String, Object> createTemplate(Map<String, Object> input) {
        if (input == null) throw new IllegalArgumentException("评估模板参数不能为空");
        String base = String.valueOf(input.getOrDefault("baseTemplateId", "standard"));
        if (!TEMPLATE_NAMES.containsKey(base)) throw new IllegalArgumentException("请选择有效的模板口径");
        String id = "custom-" + UUID.randomUUID();
        return saveTemplate(id, input, base);
    }

    public synchronized Map<String, Object> updateTemplateParameters(String templateId, Map<String, Object> input) {
        String id = templateId(templateId);
        if (input == null) throw new IllegalArgumentException("评估模板参数不能为空");
        String base = baseTemplateId(id);
        if (input.containsKey("baseTemplateId") && !base.equals(input.get("baseTemplateId")))
            throw new IllegalArgumentException("已有模板不能切换计算口径，请复制创建新模板");
        return saveTemplate(id, input, base);
    }

    private Map<String, Object> saveTemplate(String id, Map<String, Object> input, String base) {
        String name = input.get("name") instanceof String text ? text.trim()
                : TEMPLATE_NAMES.containsKey(id) ? templateName(id) : "";
        if (name.isBlank() || name.length() > 100) throw new IllegalArgumentException("模板名称需为 1 至 100 个字符");
        for (String other : templates().keySet()) {
            if (!other.equals(id) && name.equalsIgnoreCase(templateName(other)))
                throw new IllegalArgumentException("模板名称不能重复");
        }
        Map<String, Object> pricing = currentPricingConfig();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stageFactor", factorValue(input.get("stageFactor"), pricing.get("stageFactors"), 1.21, "阶段因子"));
        result.put("applicationFactor", factorValue(input.get("applicationFactor"), pricing.get("applicationFactors"), 1, "应用类型因子"));
        result.put("languageFactor", factorValue(input.get("languageFactor"), pricing.get("languageFactors"), 1, "开发语言因子"));
        for (String key : List.of("productivityMedianHoursPerFp", "hoursPerPersonMonth", "costPerPersonMonthWan"))
            result.put(key, positive(input.get(key), null, key));
        double low = positive(input.get("lowProductivityMultiplier"), null, "低生产率系数");
        double high = positive(input.get("highProductivityMultiplier"), null, "高生产率系数");
        if (low > 1 || high < 1) throw new IllegalArgumentException("低/高生产率系数范围无效");
        result.put("lowProductivityMultiplier", low);
        result.put("highProductivityMultiplier", high);
        for (String key : List.of("distributedProcessing", "performance", "reliability", "multipleSites")) {
            double score = number(input.getOrDefault(key, 0), Double.NaN);
            if (!Double.isFinite(score) || score != Math.rint(score) || score < -1 || score > 1)
                throw new IllegalArgumentException(key + " 必须是 -1、0 或 1");
            result.put(key, (int) score);
        }
        result.put("integrityFactor", factorValue(input.get("integrityFactor"), pricing.get("integrityFactors"), 1, "完整性级别"));
        result.put("teamFactor", factorValue(input.get("teamFactor"), pricing.get("teamFactors"), 1, "开发团队背景"));
        result.put("name", name);
        if (!TEMPLATE_NAMES.containsKey(id)) result.put("baseTemplateId", base);
        writeSetting(TEMPLATE_PREFIX + id, result);
        return templatePreset(id);
    }

    public synchronized void deleteTemplate(String templateId) {
        String id = templateId(templateId);
        if (TEMPLATE_NAMES.containsKey(id)) throw new IllegalArgumentException("内置模板不能删除，可恢复默认");
        for (String table : List.of("projects", "project_versions", "report_records")) {
            Integer count = jdbc.queryForObject("select count(*) from " + table + " where template_id=?", Integer.class, id);
            if (count != null && count > 0) throw new IllegalArgumentException("模板已被项目或历史记录使用，不能删除");
        }
        jdbc.update("delete from app_settings where setting_key=?", TEMPLATE_PREFIX + id);
    }

    public synchronized Map<String, Object> resetTemplateParameters(String templateId) {
        String id = templateId(templateId);
        if (!TEMPLATE_NAMES.containsKey(id)) throw new IllegalArgumentException("自定义模板请编辑参数或删除");
        jdbc.update("delete from app_settings where setting_key=?", TEMPLATE_PREFIX + id);
        return templatePreset(id);
    }

    private String templateId(String id) {
        if (id == null || (!TEMPLATE_NAMES.containsKey(id)
                && (!id.startsWith("custom-") || readSetting(TEMPLATE_PREFIX + id) == null)))
            throw new IllegalArgumentException("评估模板无效");
        return id;
    }

    public boolean hasTemplate(String id) {
        try { templateId(id); return true; }
        catch (IllegalArgumentException exception) { return false; }
    }

    public String defaultTemplate() {
        return String.valueOf(effectiveGeneralConfig().getOrDefault("defaultTemplate", "standard"));
    }

    public Map<String, Object> standardInfo() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", StandardRules.CODE);
        result.put("title", StandardRules.TITLE);
        result.put("reportLabel", StandardRules.REPORT_LABEL);
        result.put("localAdaptationLabel", StandardRules.LOCAL_ADAPTATION_LABEL);
        result.put("locked", true);
        result.put("weights", StandardRules.weightTables());
        result.put("dataComplexity", StandardRules.dataComplexityTable());
        result.put("eiComplexity", StandardRules.eiComplexityTable());
        result.put("eoEqComplexity", StandardRules.eoEqComplexityTable());
        result.put("notes", List.of("EQ 至少引用一个数据功能（FTR≥1）",
                "数据功能复杂度由 RET 与 DET 确定，事务功能复杂度由 FTR 与 DET 确定"));
        return result;
    }

    private Map<String, Object> effectiveGeneralConfig() {
        Map<String, Object> pricing = currentPricingConfig();
        Map<String, Object> stored = readSetting(GENERAL_KEY);
        Map<String, Object> source = stored == null ? Map.of() : stored;
        Map<String, Object> general = new LinkedHashMap<>();
        String template = String.valueOf(source.getOrDefault("defaultTemplate", "standard"));
        List<String> listed = customTemplateIds();
        if (!listed.contains(template)) template = listed.isEmpty() ? "standard" : listed.get(0);
        general.put("defaultTemplate", template);
        general.put("defaultStageFactor", nearestFactor(source.get("defaultStageFactor"), pricing.get("stageFactors"), 1.21));
        general.put("defaultApplicationFactor", nearestFactor(source.get("defaultApplicationFactor"), pricing.get("applicationFactors"), 1.0));
        general.put("defaultLanguageFactor", nearestFactor(source.get("defaultLanguageFactor"), pricing.get("languageFactors"), 1.0));
        return general;
    }

    private double nearestFactor(Object desired, Object list, double fallback) {
        List<Map<String, Object>> factors = castFactors(list);
        double target = number(desired, fallback);
        for (Map<String, Object> item : factors) if (Math.abs(number(item.get("factor"), fallback) - target) < 1e-9) return target;
        for (Map<String, Object> item : factors) if (Math.abs(number(item.get("factor"), fallback) - fallback) < 1e-9) return fallback;
        return factors.isEmpty() ? fallback : number(factors.get(0).get("factor"), fallback);
    }

    private double factorValue(Object value, Object list, double fallback, String field) {
        double candidate = positive(value, fallback, field);
        List<Map<String, Object>> factors = castFactors(list);
        if (factors.stream().noneMatch(item -> Math.abs(number(item.get("factor"), -1) - candidate) < 1e-9)) {
            throw new IllegalArgumentException(field + " 必须来自当前可选因子列表");
        }
        return candidate;
    }

    private List<Map<String, Object>> factorList(Object input, Object fallback, String name) {
        Object source = input instanceof List<?> ? input : fallback;
        if (!(source instanceof List<?> items) || items.isEmpty()) throw new IllegalArgumentException(name + "至少需要保留一项");
        if (items.size() > 50) throw new IllegalArgumentException(name + "不能超过 50 项");
        List<Map<String, Object>> result = new ArrayList<>();
        java.util.Set<String> seenFactors = new java.util.HashSet<>();
        for (Object raw : items) {
            if (!(raw instanceof Map<?, ?> map)) throw new IllegalArgumentException(name + "格式无效");
            String label = map.get("label") == null ? "" : map.get("label").toString().trim();
            if (label.isBlank()) throw new IllegalArgumentException(name + "名称不能为空");
            double factor = positive(map.get("factor"), null, name + "系数");
            String factorKey = Double.toString(factor);
            if (!seenFactors.add(factorKey)) throw new IllegalArgumentException(name + "系数不能重复");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("label", label.length() > 100 ? label.substring(0, 100) : label);
            item.put("factor", factor);
            result.add(item);
        }
        return List.copyOf(result);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> castFactors(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) if (item instanceof Map<?, ?> map) result.add((Map<String, Object>) map);
        return result;
    }

    private double positive(Object value, Object fallback, String field) {
        Object source = value == null ? fallback : value;
        double number = number(source, Double.NaN);
        if (!Double.isFinite(number) || number <= 0) throw new IllegalArgumentException(field + "必须是大于 0 的数字");
        return number;
    }

    private double number(Object value, double fallback) {
        if (value == null) return fallback;
        try {
            double result = value instanceof Number number ? number.doubleValue() : Double.parseDouble(value.toString().trim());
            return Double.isFinite(result) ? result : fallback;
        } catch (RuntimeException exception) { return fallback; }
    }

    private BigDecimal decimal(Object value, BigDecimal fallback) {
        if (value == null) return fallback;
        try { return new BigDecimal(value.toString()); }
        catch (RuntimeException exception) { return fallback; }
    }

    private Map<String, Object> readSetting(String key) {
        List<String> rows = jdbc.query("select value_json from app_settings where setting_key=?",
                (rs, row) -> rs.getString(1), key);
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).isBlank()) return null;
        try { return mapper.readValue(rows.get(0), new TypeReference<LinkedHashMap<String, Object>>() {}); }
        catch (Exception exception) { return null; }
    }

    private void writeSetting(String key, Map<String, Object> value) {
        try {
            jdbc.update("insert into app_settings(setting_key,value_json,updated_at) values(?,?,?) "
                            + "on conflict(setting_key) do update set value_json=excluded.value_json, updated_at=excluded.updated_at",
                    key, mapper.writeValueAsString(value), Instant.now().toString());
        } catch (Exception exception) { throw new IllegalStateException("无法保存系统设置", exception); }
    }
}
