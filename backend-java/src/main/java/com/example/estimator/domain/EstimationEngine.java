package com.example.estimator.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class EstimationEngine {
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal TEN_THOUSAND = new BigDecimal("10000");
    private static final BigDecimal UFP_EACH = new BigDecimal("165.36");
    private static final Map<String, BigDecimal> UFP = Map.of(
            "ILF", new BigDecimal("7"), "EIF", new BigDecimal("5"),
            "EI", new BigDecimal("4"), "EO", new BigDecimal("5"), "EQ", new BigDecimal("4"));
    private static final Map<String, BigDecimal> MATRIX = matrix();

    public record Feature(
            String id,
            String functionType,
            String complexity,
            String reuse,
            BigDecimal quantity,
            BigDecimal ufpOverride,
            BigDecimal usOverride,
            boolean included,
            String modificationType) {
        public Feature(String id, String functionType, String complexity, String reuse, BigDecimal quantity,
                       BigDecimal ufpOverride, BigDecimal usOverride, boolean included) {
            this(id, functionType, complexity, reuse, quantity, ufpOverride, usOverride, included, "NEW");
        }
    }

    public record Parameters(
            BigDecimal stageFactor,
            BigDecimal applicationFactor,
            BigDecimal languageFactor,
            BigDecimal productivityMedianHoursPerFp,
            BigDecimal hoursPerPersonMonth,
            BigDecimal costPerPersonMonthWan,
            BigDecimal lowProductivityMultiplier,
            BigDecimal highProductivityMultiplier,
            int distributedProcessing,
            int performance,
            int reliability,
            int multipleSites,
            BigDecimal integrityFactor,
            BigDecimal teamFactor) {
        public Parameters(BigDecimal stageFactor, BigDecimal applicationFactor, BigDecimal languageFactor,
                          BigDecimal productivityMedianHoursPerFp, BigDecimal hoursPerPersonMonth,
                          BigDecimal costPerPersonMonthWan, BigDecimal lowProductivityMultiplier,
                          BigDecimal highProductivityMultiplier) {
            this(stageFactor, applicationFactor, languageFactor, productivityMedianHoursPerFp,
                    hoursPerPersonMonth, costPerPersonMonthWan, lowProductivityMultiplier,
                    highProductivityMultiplier, 0, 0, 0, 0, BigDecimal.ONE, BigDecimal.ONE);
        }
        public BigDecimal nonFunctionalFactor() {
            return BigDecimal.ONE.add(new BigDecimal("0.025").multiply(BigDecimal.valueOf(
                    distributedProcessing + performance + reliability + multipleSites))).stripTrailingZeros();
        }
        public BigDecimal systemFactor() {
            return applicationFactor.multiply(nonFunctionalFactor()).multiply(integrityFactor)
                    .multiply(teamFactor).stripTrailingZeros();
        }
        public static Parameters defaults() {
            return new Parameters(
                    new BigDecimal("1.21"), BigDecimal.ONE, BigDecimal.ONE,
                    new BigDecimal("6.19"), UFP_EACH, new BigDecimal("1.2"),
                    new BigDecimal("0.8"), new BigDecimal("1.2"));
        }
    }

    public record ItemResult(
            String id,
            String functionType,
            String complexity,
            String reuse,
            BigDecimal quantity,
            BigDecimal ufpEach,
            BigDecimal usEach,
            BigDecimal ufpTotal,
            BigDecimal usTotal,
            BigDecimal amountYuanMedian,
            String modificationType,
            BigDecimal modificationFactor) {}

    public record Result(
            BigDecimal ufpTotal,
            BigDecimal usTotal,
            BigDecimal adjustedSize,
            Map<String, BigDecimal> effortHours,
            Map<String, BigDecimal> personMonths,
            Map<String, BigDecimal> costWan,
            List<ItemResult> itemResults) {}

    public Result calculate(List<Feature> features, Parameters params) {
        return calculate(features, params, false);
    }

    public Result calculateModification(List<Feature> features, Parameters params) {
        return calculate(features, params, true);
    }

    private Result calculate(List<Feature> features, Parameters params, boolean modificationTemplate) {
        validateParameters(params);
        List<ItemResult> items = new ArrayList<>();
        List<String> issues = new ArrayList<>();
        for (Feature feature : features) {
            if (!feature.included()) continue;
            String type = normalize(feature.functionType(), "function type", Map.of(
                    "内部逻辑文件", "ILF", "外部接口文件", "EIF", "外部输入", "EI",
                    "外部输出", "EO", "外部查询", "EQ"));
            String complexity = normalizeLevel(feature.complexity(), "complexity");
            String reuse = normalizeLevel(feature.reuse(), "reuse");
            String modificationType = normalizeModificationType(feature.modificationType());
            BigDecimal modificationFactor = modificationTemplate ? modificationFactor(modificationType) : BigDecimal.ONE;
            if (feature.id() == null || feature.id().isBlank()) issues.add("feature id is required");
            BigDecimal quantity = feature.quantity() == null ? BigDecimal.ONE : feature.quantity();
            if (quantity.signum() <= 0) issues.add("feature " + feature.id() + " quantity must be > 0");
            BigDecimal standardWeight = modificationTemplate
                    ? StandardRules.weight(type, "MEDIUM")
                    : UFP.get(type);
            BigDecimal ufp = feature.ufpOverride() == null ? standardWeight : feature.ufpOverride();
            BigDecimal baseUs = modificationTemplate
                    ? ufp.multiply(reuseFactor(reuse)).multiply(modificationFactor)
                    : MATRIX.get(type + "|" + complexity + "|" + reuse);
            if (feature.usOverride() != null) baseUs = feature.usOverride();
            if (baseUs == null) {
                issues.add("feature " + feature.id() + " has no US rule");
                continue;
            }
            if (ufp.signum() < 0 || baseUs.signum() < 0) {
                issues.add("feature " + feature.id() + " UFP/US cannot be negative");
                continue;
            }
            BigDecimal us = baseUs;
            BigDecimal amountYuan = us.multiply(quantity)
                    .multiply(params.stageFactor())
                    .multiply(modificationTemplate ? params.systemFactor() : params.applicationFactor())
                    .multiply(params.productivityMedianHoursPerFp())
                    .multiply(params.languageFactor())
                    .divide(params.hoursPerPersonMonth(), 12, java.math.RoundingMode.HALF_UP)
                    .multiply(params.costPerPersonMonthWan())
                    .multiply(TEN_THOUSAND);
            items.add(new ItemResult(feature.id(), type, complexity, reuse, quantity, ufp, us,
                    ufp.multiply(quantity), us.multiply(quantity), amountYuan, modificationType, modificationFactor));
        }
        if (!issues.isEmpty()) throw new IllegalArgumentException(String.join("; ", issues));

        BigDecimal ufpTotal = items.stream().map(ItemResult::ufpTotal).reduce(ZERO, BigDecimal::add);
        BigDecimal usTotal = items.stream().map(ItemResult::usTotal).reduce(ZERO, BigDecimal::add);
        BigDecimal adjustment = modificationTemplate ? params.systemFactor() : params.applicationFactor();
        BigDecimal adjustedSize = usTotal.multiply(params.stageFactor()).multiply(adjustment)
                .multiply(params.languageFactor());
        Map<String, BigDecimal> effort = new LinkedHashMap<>();
        Map<String, BigDecimal> months = new LinkedHashMap<>();
        Map<String, BigDecimal> costs = new LinkedHashMap<>();
        Map.of("low", params.lowProductivityMultiplier(), "median", BigDecimal.ONE,
                "high", params.highProductivityMultiplier()).forEach((range, multiplier) -> {
            BigDecimal hours = adjustedSize.multiply(params.productivityMedianHoursPerFp()).multiply(multiplier);
            effort.put(range, hours);
            BigDecimal personMonths = hours.divide(params.hoursPerPersonMonth(), 12, java.math.RoundingMode.HALF_UP);
            months.put(range, personMonths);
            costs.put(range, personMonths.multiply(params.costPerPersonMonthWan()));
        });
        return new Result(ufpTotal, usTotal, adjustedSize, effort, months, costs, items);
    }

    private void validateParameters(Parameters p) {
        if (p == null) throw new IllegalArgumentException("parameters are required");
        for (BigDecimal value : List.of(p.stageFactor(), p.applicationFactor(), p.languageFactor(),
                p.productivityMedianHoursPerFp(), p.costPerPersonMonthWan(),
                p.lowProductivityMultiplier(), p.highProductivityMultiplier())) {
            if (value == null || value.signum() <= 0) throw new IllegalArgumentException("parameters must be > 0");
        }
        if (p.hoursPerPersonMonth() == null || p.hoursPerPersonMonth().signum() <= 0) {
            throw new IllegalArgumentException("hoursPerPersonMonth must be > 0");
        }
        if (p.lowProductivityMultiplier().compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("lowProductivityMultiplier must be <= 1");
        }
        if (p.highProductivityMultiplier().compareTo(BigDecimal.ONE) < 0) {
            throw new IllegalArgumentException("highProductivityMultiplier must be >= 1");
        }
        for (int score : new int[]{p.distributedProcessing(), p.performance(), p.reliability(), p.multipleSites()}) {
            if (score < -1 || score > 1) throw new IllegalArgumentException("non-functional scores must be -1, 0 or 1");
        }
        if (p.integrityFactor() == null || p.integrityFactor().signum() <= 0
                || p.teamFactor() == null || p.teamFactor().signum() <= 0)
            throw new IllegalArgumentException("integrity and team factors must be > 0");
    }

    private String normalize(String value, String field, Map<String, String> aliases) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        String candidate = aliases.getOrDefault(value.trim(), value.trim().toUpperCase());
        if (!UFP.containsKey(candidate)) throw new IllegalArgumentException("unsupported " + field + ": " + value);
        return candidate;
    }

    private String normalizeLevel(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        try { return StandardRules.normalizeLevel(value); }
        catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("unsupported " + field + ": " + value);
        }
    }

    private String normalizeModificationType(String value) {
        if (value == null || value.isBlank()) return "NEW";
        return switch (value.trim().toUpperCase()) {
            case "NEW", "新增", "新建" -> "NEW";
            case "MODIFIED", "MODIFY", "修改", "改造" -> "MODIFIED";
            case "DELETED", "DELETE", "删除", "下线" -> "DELETED";
            default -> throw new IllegalArgumentException("unsupported modification type: " + value);
        };
    }

    private BigDecimal modificationFactor(String value) {
        return switch (value) {
            case "NEW" -> BigDecimal.ONE;
            case "MODIFIED" -> new BigDecimal("0.8");
            case "DELETED" -> new BigDecimal("0.2");
            default -> throw new IllegalArgumentException("unsupported modification type: " + value);
        };
    }

    private BigDecimal reuseFactor(String value) {
        return switch (value) {
            case "HIGH" -> new BigDecimal("0.333333333333333");
            case "MEDIUM" -> new BigDecimal("0.666666666666667");
            default -> BigDecimal.ONE;
        };
    }

    private static Map<String, BigDecimal> matrix() {
        Map<String, BigDecimal> values = new LinkedHashMap<>();
        add(values, "ILF", "2.33,3.33,5", "4.67,6.67,10", "7,10,15");
        add(values, "EIF", "1.67,2.33,3.33", "3.33,4.67,6.67", "5,7,10");
        add(values, "EI", "1,1.33,2", "2,2.67,4", "3,4,6");
        add(values, "EO", "1.33,1.67,2.33", "2.67,3.33,4.67", "4,5,7");
        add(values, "EQ", "1,1.33,2", "2,2.67,4", "3,4,6");
        return Map.copyOf(values);
    }

    private static void add(Map<String, BigDecimal> target, String type,
                            String highReuse, String mediumReuse, String lowReuse) {
        String[] complexities = {"LOW", "MEDIUM", "HIGH"};
        String[][] values = {highReuse.split(","), mediumReuse.split(","), lowReuse.split(",")};
        String[] reuses = {"HIGH", "MEDIUM", "LOW"};
        for (int r = 0; r < reuses.length; r++) {
            for (int c = 0; c < complexities.length; c++) {
                target.put(type + "|" + complexities[c] + "|" + reuses[r], new BigDecimal(values[r][c]));
            }
        }
    }
}
