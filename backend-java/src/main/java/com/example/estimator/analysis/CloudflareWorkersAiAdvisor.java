package com.example.estimator.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Calls Workers AI through the project Worker; every failure falls back to deterministic rules. */
@Component
@ConditionalOnProperty(prefix = "app.ai", name = "provider", havingValue = "workers-ai")
public class CloudflareWorkersAiAdvisor implements FunctionDecompositionAdvisor {
    private static final Logger LOGGER = LoggerFactory.getLogger(CloudflareWorkersAiAdvisor.class);
    private static final Set<String> CATEGORIES = Set.of("ILF", "EIF", "EI", "EO", "EQ");

    private final ObjectMapper mapper = new ObjectMapper();
    private final OkHttpClient client;
    private final String endpoint;
    private final String serviceToken;
    private final double minimumConfidence;

    public CloudflareWorkersAiAdvisor(
            @Value("${app.ai.endpoint:https://wangdada.site/_ai/decompose}") String endpoint,
            @Value("${app.ai.service-token:}") String serviceToken,
            @Value("${app.ai.timeout-ms:15000}") long timeoutMs,
            @Value("${app.ai.minimum-confidence:0.75}") double minimumConfidence) {
        if (timeoutMs <= 0 || !Double.isFinite(minimumConfidence)
                || minimumConfidence < 0 || minimumConfidence > 1) {
            throw new IllegalArgumentException("Invalid Workers AI timeout or confidence threshold");
        }
        this.endpoint = endpoint;
        this.serviceToken = serviceToken;
        this.client = CloudflareHttpClient.build(timeoutMs);
        this.minimumConfidence = minimumConfidence;
    }

    @Override
    public Optional<List<Suggestion>> suggest(Map<String, Object> feature) {
        if (serviceToken == null || serviceToken.isBlank() || Thread.currentThread().isInterrupted()) {
            return Optional.empty();
        }
        String description = text(feature.get("original_description"));
        if (description.isBlank() || description.length() > 1800) return Optional.empty();
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("moduleName", text(feature.get("module_level_2")));
            payload.put("countingItemName", text(feature.get("counting_item_name")));
            payload.put("description", description);
            if (feature.get("examples") instanceof java.util.Collection<?> examples && !examples.isEmpty()) {
                payload.put("examples", examples);
            }
            var response = CloudflareHttpClient.postJson(client, endpoint, serviceToken, mapper.writeValueAsString(payload));
            if (response.status() != 200) {
                LOGGER.warn("Workers AI returned HTTP {}", response.status());
                return Optional.empty();
            }
            return parse(response.body(), description);
        } catch (Exception exception) {
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            LOGGER.debug("Workers AI unavailable; falling back to rules", exception);
            return Optional.empty();
        }
    }

    private Optional<List<Suggestion>> parse(String body, String description) throws Exception {
        JsonNode root = mapper.readTree(body);
        if (root == null || !root.isObject()) return Optional.empty();
        JsonNode items = root.path("suggestions");
        if (!items.isArray() || items.size() < 1 || items.size() > 4) return Optional.empty();
        List<Suggestion> suggestions = new ArrayList<>();
        Set<String> names = new java.util.HashSet<>();
        for (JsonNode item : items) {
            String name = item.path("name").asText("").trim();
            String category = item.path("category").asText("").trim().toUpperCase(Locale.ROOT);
            double confidence = item.path("confidence").asDouble(-1);
            String basis = item.path("basis").asText("").trim();
            String evidence = item.path("evidence").asText("").trim();
            if (name.isBlank() || name.length() > 80 || !CATEGORIES.contains(category)
                    || !item.path("confidence").isNumber() || !Double.isFinite(confidence)
                    || confidence < minimumConfidence || confidence > 1 || !names.add(name)
                    || basis.isBlank() || basis.length() > 200 || evidence.length() < 2
                    || evidence.length() > 200 || !description.contains(evidence)) return Optional.empty();
            suggestions.add(new Suggestion(name, category, confidence, basis, evidence));
        }
        return suggestions.isEmpty() ? Optional.empty() : Optional.of(List.copyOf(suggestions));
    }

    private String text(Object value) { return value == null ? "" : value.toString().trim(); }
}
