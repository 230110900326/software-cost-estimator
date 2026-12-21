package com.example.estimator.analysis;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Optional semantic advisor that recommends IFPUG type and explanation without writing final results. */
public interface FunctionIdentificationAdvisor {
    Optional<Map<String, Identification>> identify(List<Map<String, Object>> features);

    record Identification(String featureId, String countingItemName, String category, double confidence, String businessMeaning,
                          String basis, String evidence, String uncertainty) {}
}
