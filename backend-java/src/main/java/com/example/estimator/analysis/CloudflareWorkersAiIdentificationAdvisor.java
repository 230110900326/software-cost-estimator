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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Calls the Workers AI identification endpoint in small batches and keeps validated suggestions. */
@Component
@ConditionalOnProperty(prefix = "app.ai", name = "provider", havingValue = "workers-ai")
public class CloudflareWorkersAiIdentificationAdvisor implements FunctionIdentificationAdvisor {
    private static final Logger LOGGER = LoggerFactory.getLogger(CloudflareWorkersAiIdentificationAdvisor.class);
    private static final Set<String> CATEGORIES = Set.of("ILF", "EIF", "EI", "EO", "EQ");

    private final ObjectMapper mapper = new ObjectMapper();
    private final OkHttpClient client;
    private final String endpoint;
    private final String serviceToken;

    public CloudflareWorkersAiIdentificationAdvisor(
            @Value("${app.ai.identify-endpoint:https://wangdada.site/_ai/identify}") String endpoint,
            @Value("${app.ai.service-token:}") String serviceToken,
            @Value("${app.ai.timeout-ms:45000}") long timeoutMs) {
        this.client = CloudflareHttpClient.build(timeoutMs);
        this.endpoint = endpoint;
        this.serviceToken = serviceToken;
    }

    @Override
    public Optional<Map<String, Identification>> identify(List<Map<String, Object>> features) {
        if (serviceToken == null || serviceToken.isBlank() || Thread.currentThread().isInterrupted()
                || features == null || features.isEmpty() || features.size() > 8) return Optional.empty();
        List<Map<String, String>> payloadFeatures = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (Map<String, Object> feature : features) {
            String id = text(feature.get("id"));
            String name = text(feature.get("counting_item_name"));
            String description = text(feature.get("original_description"));
            if (id.isBlank() || id.length() > 100 || !ids.add(id) || name.length() > 120
                    || description.isBlank() || description.length() > 600) return Optional.empty();
            Map<String, String> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("moduleName", text(feature.get("module_level_2")));
            item.put("name", name);
            item.put("description", description);
            payloadFeatures.add(item);
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("features", payloadFeatures);
            var response = CloudflareHttpClient.postJson(client, endpoint, serviceToken, mapper.writeValueAsString(payload));
            if (response.status() != 200) {
                LOGGER.warn("Workers AI identification returned HTTP {}", response.status());
                return Optional.empty();
            }
            return parse(response.body(), payloadFeatures);
        } catch (Exception exception) {
            LOGGER.warn("Workers AI identification unavailable: {}", exception.getMessage());
            return Optional.empty();
        }
    }

    private Optional<Map<String, Identification>> parse(String body, List<Map<String, String>> inputs) throws Exception {
        JsonNode root = mapper.readTree(body);
        if (root == null || !root.isObject()) return Optional.empty();
        JsonNode items = root.path("suggestions");
        if (!items.isArray()) return Optional.empty();
        Map<String, Map<String, String>> byId = new LinkedHashMap<>();
        for (Map<String, String> input : inputs) byId.put(input.get("id"), input);
        Map<String, Identification> result = new LinkedHashMap<>();
        for (JsonNode item : items) {
            String id = item.path("id").asText("").trim();
            Map<String, String> input = byId.get(id);
            if (input == null) continue;
            String category = item.path("category").asText("").trim().toUpperCase(Locale.ROOT);
            double confidence = confidence(item.path("confidence"));
            String businessMeaning = item.path("businessMeaning").asText("").trim();
            String basis = item.path("basis").asText("").trim();
            String evidence = item.path("evidence").asText("").trim();
            String uncertainty = item.path("uncertainty").asText("").trim();
            String countingItemName = item.path("name").asText("").trim();
            if (countingItemName.isBlank()) {
                countingItemName = input.get("name").isBlank() ? businessMeaning : input.get("name");
            }
            if (countingItemName.length() > 80) countingItemName = countingItemName.substring(0, 80).trim();
            if (result.containsKey(id) || !CATEGORIES.contains(category)
                    || !Double.isFinite(confidence) || confidence < 0 || confidence > 1
                    || countingItemName.isBlank()
                    || businessMeaning.isBlank() || businessMeaning.length() > 200
                    || basis.isBlank() || basis.length() > 260
                    || evidence.length() < 2 || evidence.length() > 200
                    || uncertainty.length() > 260
                    || !evidenceMatches(input, evidence)) {
                continue;
            }
            result.put(id, new Identification(id, countingItemName, category, confidence, businessMeaning, basis, evidence, uncertainty));
        }
        return result.isEmpty() ? Optional.empty() : Optional.of(result);
    }

    private double confidence(JsonNode node) {
        if (node.isNumber()) return node.asDouble();
        if (node.isTextual()) {
            try { return Double.parseDouble(node.asText().trim()); }
            catch (NumberFormatException exception) { return Double.NaN; }
        }
        return Double.NaN;
    }

    private boolean evidenceMatches(Map<String, String> input, String evidence) {
        String source = normalizeEvidence(input.get("description") + " " + input.get("name"));
        return source.contains(normalizeEvidence(evidence));
    }

    private String normalizeEvidence(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\u00a0\"'“”‘’]+", "");
    }

    private String text(Object value) { return value == null ? "" : value.toString().trim(); }
}
