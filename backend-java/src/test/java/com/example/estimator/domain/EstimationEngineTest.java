package com.example.estimator.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EstimationEngineTest {
    private final EstimationEngine engine = new EstimationEngine();

    @Test
    void appliesProjectCharacteristicsToScfAndCost() {
        var d = EstimationEngine.Parameters.defaults();
        var p = new EstimationEngine.Parameters(d.stageFactor(), d.applicationFactor(), d.languageFactor(),
                d.productivityMedianHoursPerFp(), d.hoursPerPersonMonth(), d.costPerPersonMonthWan(),
                d.lowProductivityMultiplier(), d.highProductivityMultiplier(), 1, 0, -1, 1,
                new BigDecimal("1.1"), new BigDecimal("1.2"));
        assertEquals(0, new BigDecimal("1.353").compareTo(p.systemFactor()));
        var feature = new EstimationEngine.Feature("one", "EI", "LOW", "LOW", BigDecimal.ONE, null, null, true);
        var base = engine.calculate(List.of(feature), d);
        var changed = engine.calculate(List.of(feature), p);
        assertEquals(0, base.costWan().get("median").compareTo(changed.costWan().get("median")));
        var baseModification = engine.calculateModification(List.of(feature), d);
        var changedModification = engine.calculateModification(List.of(feature), p);
        assertTrue(baseModification.costWan().get("median")
                .multiply(p.systemFactor())
                .subtract(changedModification.costWan().get("median")).abs()
                .compareTo(new BigDecimal("0.000001")) < 0);
        assertThrows(IllegalArgumentException.class, () -> engine.calculate(List.of(feature),
                new EstimationEngine.Parameters(d.stageFactor(), d.applicationFactor(), d.languageFactor(),
                        d.productivityMedianHoursPerFp(), d.hoursPerPersonMonth(), d.costPerPersonMonthWan(),
                        d.lowProductivityMultiplier(), d.highProductivityMultiplier(), 2, 0, 0, 0,
                        BigDecimal.ONE, BigDecimal.ONE)));
    }

    @Test
    void calculatesUfpUsEffortAndCostFromTemplateRules() {
        var result = engine.calculate(List.of(new EstimationEngine.Feature(
                "one", "ILF", "低", "高", BigDecimal.ONE, null, null, true)),
                EstimationEngine.Parameters.defaults());

        assertEquals(new BigDecimal("7"), result.ufpTotal());
        assertEquals(new BigDecimal("2.33"), result.usTotal());
        assertEquals(new BigDecimal("2.8193"), result.adjustedSize());
        assertEquals(new BigDecimal("17.451467"), result.effortHours().get("median"));
        assertEquals(1, result.itemResults().size());
    }

    @Test
    void allFortyFiveMatrixRulesAreAvailable() {
        List<EstimationEngine.Feature> features = new ArrayList<>();
        String[] types = {"ILF", "EIF", "EI", "EO", "EQ"};
        String[] levels = {"LOW", "MEDIUM", "HIGH"};
        for (String type : types) {
            for (String complexity : levels) {
                for (String reuse : levels) {
                    features.add(new EstimationEngine.Feature(
                            type + complexity + reuse, type, complexity, reuse, BigDecimal.ONE, null, null, true));
                }
            }
        }
        assertEquals(45, engine.calculate(features, EstimationEngine.Parameters.defaults()).itemResults().size());
    }

    @Test
    void standardTemplateUsesCategoryFixedUfpAndComplexityUsWeights() {
        var result = engine.calculate(List.of(
                new EstimationEngine.Feature("ilf", "ILF", "HIGH", "LOW", BigDecimal.ONE, null, null, true),
                new EstimationEngine.Feature("eif", "EIF", "MEDIUM", "LOW", BigDecimal.ONE, null, null, true),
                new EstimationEngine.Feature("ei", "EI", "HIGH", "LOW", BigDecimal.ONE, null, null, true),
                new EstimationEngine.Feature("eo", "EO", "MEDIUM", "LOW", BigDecimal.ONE, null, null, true),
                new EstimationEngine.Feature("eq", "EQ", "HIGH", "LOW", BigDecimal.ONE, null, null, true)),
                EstimationEngine.Parameters.defaults());
        assertEquals(List.of("7", "5", "4", "5", "4"),
                result.itemResults().stream().map(item -> item.ufpEach().toPlainString()).toList());
        assertEquals(new BigDecimal("25"), result.ufpTotal());
        assertEquals(new BigDecimal("39"), result.usTotal());

        var eqHighReuse = engine.calculate(List.of(new EstimationEngine.Feature(
                "eq", "EQ", "HIGH", "HIGH", BigDecimal.ONE, null, null, true)),
                EstimationEngine.Parameters.defaults());
        assertEquals(new BigDecimal("2"), eqHighReuse.usTotal());
    }

    @Test
    void missingComplexityDoesNotGetGuessed() {
        assertThrows(IllegalArgumentException.class, () -> engine.calculate(
                List.of(new EstimationEngine.Feature("bad", "ILF", "", "LOW", BigDecimal.ONE, null, null, true)),
                EstimationEngine.Parameters.defaults()));
    }

    @Test
    void appliesTemplateModificationFactorsToUsAndCost() {
        EstimationEngine.Parameters parameters = EstimationEngine.Parameters.defaults();
        var added = engine.calculateModification(List.of(new EstimationEngine.Feature(
                "added", "EI", "LOW", "LOW", BigDecimal.ONE, null, null, true, "新增")), parameters);
        var modified = engine.calculateModification(List.of(new EstimationEngine.Feature(
                "modified", "EI", "LOW", "LOW", BigDecimal.ONE, null, null, true, "修改")), parameters);
        var deleted = engine.calculateModification(List.of(new EstimationEngine.Feature(
                "deleted", "EI", "LOW", "LOW", BigDecimal.ONE, null, null, true, "删除")), parameters);

        assertEquals(new BigDecimal("4"), added.usTotal());
        assertEquals(new BigDecimal("3.2"), modified.usTotal());
        assertEquals(0, new BigDecimal("0.8").compareTo(deleted.usTotal()));
        assertEquals(new BigDecimal("0.8"), modified.itemResults().get(0).modificationFactor());
        assertTrue(modified.costWan().get("median").compareTo(added.costWan().get("median")) < 0);
    }
}
