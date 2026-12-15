package com.example.estimator.analysis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Fills the estimation fields owned by the system. Imported workbook values are retained;
 * missing values are inferred from this workbook's labelled examples or conservative IFPUG rules.
 */
public class FeatureAnalyzer {
    private static final List<String> EXCLUSION_REASONS = List.of(
            "不计入功能点", "不纳入功能点", "非业务功能", "非功能性", "测试活动", "测试用例", "交付资料",
            "需求文档", "设计文档", "操作手册", "项目管理", "实施培训", "培训材料", "验收资料");

    public void analyze(List<Map<String, Object>> records) {
        List<Sample> categorySamples = new ArrayList<>();
        for (Map<String, Object> record : records) {
            normalizeImported(record, "function_category", "complexity_level", "reuse_level");
            normalizeModification(record);
            if (isExcluded(record)) continue;
            String text = text(record);
            addSample(categorySamples, text, string(record.get("function_category")));
        }

        for (Map<String, Object> record : records) {
            Map<String, Object> analysis = new LinkedHashMap<>();
            String exclusionReason = exclusionReason(record);
            if (exclusionReason != null) {
                analysis.put("excluded", true);
                analysis.put("exclusion_reason", exclusionReason);
                analysis.put("category_source", source(record, "function_category"));
                analysis.put("complexity_source", source(record, "complexity_level"));
                analysis.put("reuse_source", source(record, "reuse_level"));
                record.put("analysis", analysis);
                continue;
            }

            Decision category = decide(record, "function_category", categorySamples,
                    text -> inferCategory(text), "按功能项名称与描述中的 IFPUG 动作特征判定");
            String resolvedCategory = normalizeCategory(category.value());
            if (resolvedCategory.isEmpty()) resolvedCategory = inferCategory(text(record));
            String categoryForRules = resolvedCategory;
            Decision complexity = string(record.get("complexity_level")).isEmpty()
                    ? new Decision("LOW", "DEFAULTED", "缺失时按当前口径默认设置为低")
                    : new Decision(string(record.get("complexity_level")), "IMPORTED", "工作簿已提供该值");
            Decision reuse = string(record.get("reuse_level")).isEmpty()
                    ? new Decision("LOW", "DEFAULTED", "缺失时按当前口径默认设置为低")
                    : new Decision(string(record.get("reuse_level")), "IMPORTED", "工作簿已提供该值");

            ensureCategory(record, category, analysis);
            ensureLevel(record, "complexity_level", complexity, analysis, "complexity");
            ensureLevel(record, "reuse_level", reuse, analysis, "reuse");
            String importedModification = string(record.get("modification_type"));
            record.put("modification_type", importedModification.isEmpty() ? "NEW" : importedModification);
            analysis.put("modification_source", importedModification.isEmpty() ? "DEFAULTED" : "IMPORTED");
            analysis.put("modification_basis", importedModification.isEmpty() ? "缺失时默认按新增处理" : "工作簿已提供该值");
            analysis.put("excluded", false);
            record.put("analysis", analysis);
        }
    }

    private Decision decide(Map<String, Object> record, String field, List<Sample> samples,
                            java.util.function.Function<String, String> fallback,
                            String fallbackBasis) {
        String existing = string(record.get(field));
        if (!existing.isEmpty()) return new Decision(existing, "IMPORTED", "工作簿已提供该值");
        String text = text(record);
        String learned = nearestLabel(samples, text);
        if (learned != null) {
            return new Decision(learned, "INFERRED", "参考本工作簿中描述相近的已标注功能项判定");
        }
        return new Decision(fallback.apply(text), "INFERRED", fallbackBasis);
    }

    private void ensureCategory(Map<String, Object> record, Decision decision, Map<String, Object> analysis) {
        String value = normalizeCategory(decision.value());
        if (value.isEmpty()) value = inferCategory(text(record));
        record.put("function_category", value);
        analysis.put("category_source", decision.source());
        analysis.put("category_basis", decision.basis());
    }

    private void ensureLevel(Map<String, Object> record, String field, Decision decision,
                             Map<String, Object> analysis, String key) {
        String value = normalizeLevel(decision.value());
        if (value.isEmpty()) value = "MEDIUM";
        record.put(field, value);
        analysis.put(key + "_source", decision.source());
        analysis.put(key + "_basis", decision.basis());
    }

    private void normalizeImported(Map<String, Object> record, String... fields) {
        for (String field : fields) {
            String value = string(record.get(field));
            if (value.isEmpty()) continue;
            if (field.equals("function_category")) record.put(field, normalizeCategory(value));
            else record.put(field, normalizeLevel(value));
        }
    }

    private void normalizeModification(Map<String, Object> record) {
        String value = string(record.get("modification_type"));
        if (value.isEmpty()) return;
        record.put("modification_type", switch (value.toUpperCase(Locale.ROOT)) {
            case "NEW", "新增", "新建" -> "NEW";
            case "MODIFIED", "MODIFY", "修改", "改造" -> "MODIFIED";
            case "DELETED", "DELETE", "删除", "下线" -> "DELETED";
            default -> "NEW";
        });
    }

    private String source(Map<String, Object> record, String field) {
        return string(record.get(field)).isEmpty() ? "NOT_APPLICABLE" : "IMPORTED";
    }

    private boolean isExcluded(Map<String, Object> record) {
        return exclusionReason(record) != null;
    }

    private String exclusionReason(Map<String, Object> record) {
        String remark = string(record.get("remark"));
        String all = text(record) + " " + remark;
        for (String marker : EXCLUSION_REASONS) {
            if (all.contains(marker)) {
                return (remark.contains(marker) ? "备注标明“" : "描述包含“")
                        + marker + "”，系统自动排除，不纳入功能点估算";
            }
        }
        return null;
    }

    static String inferCategory(String text) {
        Map<String, Integer> scores = new LinkedHashMap<>();
        for (String category : List.of("ILF", "EIF", "EI", "EO", "EQ")) scores.put(category, 0);
        score(scores, "ILF", text, 2, "信息", "数据", "档案", "记录", "台账", "配置", "字典", "日志", "维护", "增删改查");
        score(scores, "EIF", text, 3, "外部接口", "外部系统", "第三方", "共享数据", "数据交换", "接口同步", "电子证照", "跨系统", "外部数据");
        score(scores, "EI", text, 3, "提交", "新增", "添加", "创建", "新建", "保存", "修改", "编辑", "更新", "删除", "移除", "导入", "上传", "录入", "登记", "审批", "审核", "签署", "签订", "绑定", "解绑", "启用", "停用", "发布", "下架", "取消", "撤销", "重置", "发送", "推送", "登录", "注销", "发起", "预约", "支付", "缴费");
        score(scores, "EO", text, 4, "导出", "下载", "打印", "报表", "统计", "汇总", "分析报告", "报告", "输出", "凭证", "图表", "趋势");
        score(scores, "EQ", text, 4, "查询", "查看", "检索", "搜索", "展示", "列表", "详情", "浏览", "预览", "获取", "读取", "显示", "筛选", "分页");
        return scores.entrySet().stream().max(Map.Entry.comparingByValue())
                .filter(entry -> entry.getValue() > 0).map(Map.Entry::getKey).orElse("EI");
    }

    private static void score(Map<String, Integer> scores, String category, String text, int weight, String... terms) {
        for (String term : terms) if (text.contains(term)) scores.compute(category, (key, value) -> value + weight);
    }

    static String inferComplexity(String text, String category) {
        if (containsAny(text, "批量", "多级", "跨系统", "多条件", "复杂", "联动", "同时处理", "自动比对", "规则组合") ) {
            return "HIGH";
        }
        boolean simpleType = category.equals("EQ") || category.equals("EI");
        if (simpleType && text.length() <= 28 && containsAny(text, "查询", "查看", "详情", "获取", "提交", "保存", "选择")) {
            return "LOW";
        }
        return "MEDIUM";
    }

    static String inferReuse(String text, String category) {
        if (category.equals("ILF") || category.equals("EIF")) return "LOW";
        if (containsAny(text, "通用", "公共", "基础", "统一", "标准", "共享", "字典", "模板", "日志", "消息", "通知", "权限", "认证", "身份", "组件", "基础服务")) {
            return "HIGH";
        }
        if (containsAny(text, "新房", "房屋", "购房", "楼盘", "登记", "申请", "审核", "审批", "办件", "事项", "专区", "专项", "交付", "档案", "合同", "缴费", "支付", "企业")) {
            return "LOW";
        }
        return "MEDIUM";
    }

    private static boolean containsAny(String text, String... values) {
        for (String value : values) if (text.contains(value)) return true;
        return false;
    }

    private String normalizeCategory(String value) {
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "内部逻辑文件" -> "ILF";
            case "外部接口文件" -> "EIF";
            case "外部输入" -> "EI";
            case "外部输出" -> "EO";
            case "外部查询" -> "EQ";
            default -> Set.of("ILF", "EIF", "EI", "EO", "EQ").contains(normalized) ? normalized : "";
        };
    }

    private String normalizeLevel(String value) {
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "LOW", "低" -> "LOW";
            case "MEDIUM", "中" -> "MEDIUM";
            case "HIGH", "高" -> "HIGH";
            default -> "";
        };
    }

    private void addSample(List<Sample> samples, String text, String label) {
        if (!label.isBlank()) samples.add(new Sample(label, tokens(text)));
    }

    private String nearestLabel(List<Sample> samples, String text) {
        if (samples.isEmpty()) return null;
        Set<String> target = tokens(text);
        Map<String, Double> scores = new HashMap<>();
        for (Sample sample : samples) {
            int shared = 0;
            for (String token : target) if (sample.tokens().contains(token)) shared++;
            if (shared == 0) continue;
            double similarity = shared / Math.sqrt((double) target.size() * sample.tokens().size());
            scores.merge(sample.label(), similarity, Double::sum);
        }
        return scores.entrySet().stream().max(Map.Entry.comparingByValue())
                .filter(entry -> entry.getValue() >= 0.55).map(Map.Entry::getKey).orElse(null);
    }

    private Set<String> tokens(String text) {
        String compact = text.toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{S}\\s]+", " ");
        Set<String> result = new LinkedHashSet<>();
        for (String part : compact.split("\\s+")) {
            for (int index = 0; index < part.length(); index++) {
                result.add(part.substring(index, index + 1));
                if (index + 1 < part.length()) result.add(part.substring(index, index + 2));
            }
        }
        return result;
    }

    private String text(Map<String, Object> record) {
        return string(record.get("counting_item_name")) + " " + string(record.get("original_description")) + " "
                + string(record.get("remark"));
    }

    private String string(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private record Sample(String label, Set<String> tokens) {}
    private record Decision(String value, String source, String basis) {}
}
