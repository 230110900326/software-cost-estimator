package com.example.estimator.analysis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CloudflareWorkersAiAdvisorTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String DESCRIPTION = "Users create accounts, then search the account list.";
    private HttpServer server;
    private volatile String responseBody;
    private volatile String requestBody;
    private volatile String receivedToken;
    private int responseStatus = 200;
    private final AtomicInteger calls = new AtomicInteger();

    @BeforeEach
    void startServer() throws Exception {
        responseBody = MAPPER.writeValueAsString(Map.of("suggestions", suggestions()));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/decompose", exchange -> {
            calls.incrementAndGet();
            receivedToken = exchange.getRequestHeaders().getFirst("X-AI-Service-Token");
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(responseStatus, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() { server.stop(0); }

    @Test
    void sendsAuthenticatedPayloadAndRetainsValidatedEvidence() throws Exception {
        var result = advisor("test-token").suggest(feature()).orElseThrow();

        assertEquals(2, result.size());
        assertEquals("create accounts", result.get(0).evidence());
        assertEquals("EQ", result.get(1).functionCategory());
        assertEquals("test-token", receivedToken);
        var payload = MAPPER.readTree(requestBody);
        assertEquals(DESCRIPTION, payload.path("description").asText());
        assertEquals("Accounts", payload.path("moduleName").asText());
        assertEquals("Accounts", payload.path("countingItemName").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"low-confidence", "string-confidence", "missing-evidence", "invented-evidence",
            "missing-basis", "invalid-category", "long-name", "duplicate", "too-many", "empty",
            "null", "malformed"})
    void rejectsTheEntireGroupWhenItCannotValidateEverySuggestion(String failure) throws Exception {
        ArrayNode items = MAPPER.valueToTree(suggestions());
        ObjectNode item = (ObjectNode) items.get(1);
        switch (failure) {
            case "low-confidence" -> item.put("confidence", 0.84);
            case "string-confidence" -> item.put("confidence", "0.99");
            case "missing-evidence" -> item.remove("evidence");
            case "invented-evidence" -> item.put("evidence", "delete accounts");
            case "missing-basis" -> item.put("basis", " ");
            case "invalid-category" -> item.put("category", "OTHER");
            case "long-name" -> item.put("name", "a".repeat(81));
            case "duplicate" -> items.add(items.get(0).deepCopy());
            case "too-many" -> {
                for (int index = 2; index < 5; index++) {
                    ObjectNode extra = ((ObjectNode) items.get(0)).deepCopy();
                    extra.put("name", "Item " + index);
                    items.add(extra);
                }
            }
            case "empty" -> items.removeAll();
        }
        responseBody = switch (failure) {
            case "null" -> "null";
            case "malformed" -> "not JSON";
            default -> MAPPER.writeValueAsString(Map.of("suggestions", items));
        };

        assertTrue(advisor("test-token").suggest(feature()).isEmpty());
    }

    @Test
    void retainsSingleSuggestionForNamingAndClassificationWithoutSplitting() throws Exception {
        ArrayNode items = MAPPER.valueToTree(suggestions());
        items.remove(1);
        responseBody = MAPPER.writeValueAsString(Map.of("suggestions", items));

        var result = advisor("test-token").suggest(feature()).orElseThrow();

        assertEquals(1, result.size());
        assertEquals("Create account", result.get(0).countingItemName());
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 429, 502})
    void fallsBackWhenTheWorkerRejectsTheRequest(int status) {
        responseStatus = status;
        assertTrue(advisor("test-token").suggest(feature()).isEmpty());
    }

    @Test
    void skipsMissingCredentialsLongDescriptionsAndCancelledRequests() {
        assertTrue(advisor("").suggest(feature()).isEmpty());
        assertTrue(advisor("test-token").suggest(Map.of("original_description", "a".repeat(1801))).isEmpty());
        try {
            Thread.currentThread().interrupt();
            assertTrue(advisor("test-token").suggest(feature()).isEmpty());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertEquals(0, calls.get());
    }

    @Test
    void fallsBackWhenTheWorkerCannotBeReached() {
        var advisor = advisor("test-token");
        server.stop(0);
        assertTrue(advisor.suggest(feature()).isEmpty());
    }

    private CloudflareWorkersAiAdvisor advisor(String token) {
        return new CloudflareWorkersAiAdvisor("http://127.0.0.1:" + server.getAddress().getPort()
                + "/decompose", token, 1000, 0.85);
    }

    private Map<String, Object> feature() {
        return Map.of("module_level_2", "Accounts", "counting_item_name", "Accounts",
                "original_description", DESCRIPTION);
    }

    private List<Map<String, Object>> suggestions() {
        return List.of(
                Map.of("name", "Create account", "category", "EI", "confidence", 0.94,
                        "basis", "Creates an account", "evidence", "create accounts"),
                Map.of("name", "Search accounts", "category", "EQ", "confidence", 0.92,
                        "basis", "Independent search", "evidence", "search the account list"));
    }
}
