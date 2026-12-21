package com.example.estimator.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StandardRulesTest {
    @Test
    void dataFunctionComplexityMatchesTableOneBoundaries() {
        assertEquals("LOW", StandardRules.dataComplexity(1, 19));
        assertEquals("LOW", StandardRules.dataComplexity(2, 19));
        assertEquals("MEDIUM", StandardRules.dataComplexity(2, 20));
        assertEquals("HIGH", StandardRules.dataComplexity(5, 51));
        assertEquals("MEDIUM", StandardRules.dataComplexity(1, 51));
        assertEquals("MEDIUM", StandardRules.dataComplexity(6, 19));
        assertEquals("HIGH", StandardRules.dataComplexity(6, 20));
    }

    @Test
    void eiComplexityMatchesTableSixBoundaries() {
        assertEquals("LOW", StandardRules.eiComplexity(1, 15));
        assertEquals("MEDIUM", StandardRules.eiComplexity(1, 16));
        assertEquals("MEDIUM", StandardRules.eiComplexity(2, 15));
        assertEquals("HIGH", StandardRules.eiComplexity(2, 16));
        assertEquals("MEDIUM", StandardRules.eiComplexity(3, 4));
        assertEquals("HIGH", StandardRules.eiComplexity(3, 5));
    }

    @Test
    void eoAndEqComplexityMatchTableSevenBoundaries() {
        assertEquals("LOW", StandardRules.eoEqComplexity(1, 19));
        assertEquals("MEDIUM", StandardRules.eoEqComplexity(1, 20));
        assertEquals("MEDIUM", StandardRules.eoEqComplexity(3, 19));
        assertEquals("HIGH", StandardRules.eoEqComplexity(2, 20));
        assertEquals("MEDIUM", StandardRules.eoEqComplexity(4, 5));
        assertEquals("HIGH", StandardRules.eoEqComplexity(4, 6));
    }

    @Test
    void standardWeightsMatchTablesTwoAndEight() {
        assertEquals(new BigDecimal("7"), StandardRules.weight("ILF", "LOW"));
        assertEquals(new BigDecimal("10"), StandardRules.weight("ILF", "MEDIUM"));
        assertEquals(new BigDecimal("15"), StandardRules.weight("ILF", "HIGH"));
        assertEquals(new BigDecimal("5"), StandardRules.weight("EIF", "低"));
        assertEquals(new BigDecimal("6"), StandardRules.weight("EI", "高"));
        assertEquals(new BigDecimal("7"), StandardRules.weight("EO", "HIGH"));
        assertEquals(new BigDecimal("4"), StandardRules.weight("EQ", "中"));
    }
}
