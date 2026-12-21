package com.example.estimator.analysis;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Optional semantic-analysis extension point for an LLM or other classifier. */
public interface FunctionDecompositionAdvisor {
    Optional<List<Suggestion>> suggest(Map<String, Object> feature);

    record Suggestion(String countingItemName, String functionCategory, double confidence, String basis,
                      String evidence) {
        public Suggestion(String countingItemName, String functionCategory, double confidence, String basis) {
            this(countingItemName, functionCategory, confidence, basis, "");
        }
    }
}
