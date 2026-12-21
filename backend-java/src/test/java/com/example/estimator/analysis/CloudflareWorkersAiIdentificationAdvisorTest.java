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

class CloudflareWorkersAiIdentificationAdvisorTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private SimpleServer server;

    @BeforeEach
    void startServer() { server = new SimpleServer(); }

    @AfterEach
    void stopServer() { server.stop(); }

    @Test
    void sendsBatchAndRetainsValidatedIdentificationEvidence() throws Exception {
        var result = advisor("test-token").identify(inputs()).orElseThrow();

        assertEquals(2, result.size());
        assertEquals("EQ", result.get("F-0001").category());
        assertEquals(0.94, result.get("F-0001").confidence());
        assertEquals("search existing accounts", result.get("F-0001").evidence());
        assertEquals("test-token", server.receivedToken);
        var payload = MAPPER.readTree(server.requestBody);
        assertEquals(2, payload.path("features").size());
        assertEquals("F-0002", payload.path("features").get(1).path("id").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "duplicate", "unknown-id", "invented-evidence", "invalid-category",
            "high-confidence", "missing-meaning", "missing-basis", "long-meaning", "malformed", "null"})
    void keepsValidSuggestionsWhenAnotherItemIsInvalid(String failure) throws Exception {
        ArrayNode items = MAPPER.valueToTree(identifications());
        ObjectNode second = (ObjectNode) items.get(1);
        switch (failure) {
            case "missing" -> items.remove(1);
            case "duplicate" -> second.put("id", "F-0001");
            case "unknown-id" -> second.put("id", "F-9999");
            case "invented-evidence" -> second.put("evidence", "invented evidence");
            case "invalid-category" -> second.put("category", "OTHER");
            case "high-confidence" -> second.put("confidence", 1.2);
            case "missing-meaning" -> second.put("businessMeaning", " ");
            case "missing-basis" -> second.put("basis", "");
            case "long-meaning" -> second.put("businessMeaning", "a".repeat(201));
        }
        server.responseBody = switch (failure) {
            case "malformed" -> "not JSON";
            case "null" -> "null";
            default -> MAPPER.writeValueAsString(Map.of("suggestions", items));
        };

        var result = advisor("test-token").identify(inputs());
        if ("malformed".equals(failure) || "null".equals(failure)) {
            assertTrue(result.isEmpty());
        } else {
            assertTrue(result.isPresent());
            assertEquals(1, result.get().size());
            assertTrue(result.get().containsKey("F-0001"));
            assertFalse(result.get().containsKey("F-0002"));
        }
    }

    @Test
    void acceptsNumericConfidenceStringsAndNormalizedEvidence() throws Exception {
        ArrayNode items = MAPPER.valueToTree(identifications());
        ((ObjectNode) items.get(0)).put("confidence", "0.94");
        ((ObjectNode) items.get(0)).put("evidence", "SEARCH  existing accounts");
        server.responseBody = MAPPER.writeValueAsString(Map.of("suggestions", items));

        var result = advisor("test-token").identify(inputs()).orElseThrow();

        assertEquals(2, result.size());
        assertEquals(0.94, result.get("F-0001").confidence());
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 429, 502})
    void fallsBackOnRejectedRequests(int status) {
        server.status = status;
        assertTrue(advisor("test-token").identify(inputs()).isEmpty());
    }

    @Test
    void skipsMissingCredentialsInvalidBatchesAndCancelledRequests() {
        assertTrue(advisor("").identify(inputs()).isEmpty());
        assertTrue(advisor("test-token").identify(List.of()).isEmpty());
        assertTrue(advisor("test-token").identify(List.of(
                Map.of("id", "F-0001", "original_description", "a".repeat(601)))).isEmpty());
        try {
            Thread.currentThread().interrupt();
            assertTrue(advisor("test-token").identify(inputs()).isEmpty());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
        assertEquals(0, server.calls.get());
    }

    @Test
    void fallsBackWhenTheWorkerCannotBeReached() {
        var advisor = advisor("test-token");
        server.stop();
        assertTrue(advisor.identify(inputs()).isEmpty());
    }

    private CloudflareWorkersAiIdentificationAdvisor advisor(String token) {
        return new CloudflareWorkersAiIdentificationAdvisor("http://127.0.0.1:" + server.port() + "/identify",
                token, 1000);
    }

    private List<Map<String, Object>> inputs() {
        return List.of(
                Map.of("id", "F-0001", "module_level_2", "Accounts", "counting_item_name", "Account query",
                        "original_description", "Users can search existing accounts by name."),
                Map.of("id", "F-0002", "module_level_2", "Accounts", "counting_item_name", "Account creation",
                        "original_description", "Users create a new account and save it."));
    }

    private static List<Map<String, Object>> identifications() {
        return List.of(
                Map.of("id", "F-0001", "category", "EQ", "businessMeaning", "Search accounts",
                        "basis", "No derived data", "evidence", "search existing accounts", "confidence", 0.94,
                        "uncertainty", ""),
                Map.of("id", "F-0002", "category", "EI", "businessMeaning", "Create account",
                        "basis", "Maintains account data", "evidence", "create a new account", "confidence", 0.91,
                        "uncertainty", "Confirm ILF separately"));
    }

    private static final class SimpleServer {
        private final HttpServer server;
        private volatile String responseBody;
        private volatile String requestBody;
        private volatile String receivedToken;
        private volatile int status = 200;
        private final AtomicInteger calls = new AtomicInteger();

        SimpleServer() {
            try {
                responseBody = MAPPER.writeValueAsString(Map.of("suggestions", identifications()));
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/identify", exchange -> {
                    calls.incrementAndGet();
                    receivedToken = exchange.getRequestHeaders().getFirst("X-AI-Service-Token");
                    requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(status, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                });
                server.start();
            } catch (Exception exception) { throw new IllegalStateException(exception); }
        }

        int port() { return server.getAddress().getPort(); }
        void stop() { if (server != null) server.stop(0); }
    }
}
