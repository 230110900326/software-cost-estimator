package com.example.estimator.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Minimal OpenAI-compatible chat client for domestic endpoints (阿里云百炼 compatible-mode).
 *
 * Deliberately NOT reusing {@link CloudflareHttpClient}: that helper forces Proxy.NO_PROXY and sorts
 * DNS results IPv6-first, which was tuned for reaching Cloudflare from a Windows host. Aliyun endpoints
 * resolve to domestic IPv4 and the custom resolver only adds risk there.
 */
final class OpenAiCompatibleChatClient {
    private static final Logger LOGGER = LoggerFactory.getLogger(OpenAiCompatibleChatClient.class);
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final ObjectMapper mapper = new ObjectMapper();
    private final OkHttpClient client;
    private final String chatUrl;
    private final String apiKey;

    OpenAiCompatibleChatClient(String baseUrl, String apiKey, long timeoutMs) {
        if (timeoutMs <= 0) throw new IllegalArgumentException("Invalid AI timeout");
        if (baseUrl == null || !baseUrl.startsWith("https://")) throw new IllegalArgumentException("Invalid AI base url");
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.chatUrl = baseUrl.replaceAll("/+$", "") + "/chat/completions";
        this.client = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(timeoutMs + 10_000, TimeUnit.MILLISECONDS)
                .build();
    }

    boolean ready() { return !apiKey.isEmpty(); }

    /**
     * @param enableThinking qwen3 thinking mode rejects non-streaming calls on 百炼, so callers pass
     *                       false explicitly; leaving it unset makes the whole request fail.
     * @return the assistant message content, or empty when the call or the envelope is unusable.
     */
    Optional<String> complete(List<Map<String, String>> messages, String model, double temperature,
                              int maxTokens, boolean jsonMode, boolean enableThinking) {
        if (!ready()) return Optional.empty();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        body.put("enable_thinking", enableThinking);
        if (jsonMode) body.put("response_format", Map.of("type", "json_object"));
        try {
            Request request = new Request.Builder()
                    .url(chatUrl)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(mapper.writeValueAsString(body), JSON))
                    .build();
            try (Response response = client.newCall(request).execute()) {
                ResponseBody payload = response.body();
                String text = payload == null ? "" : payload.string();
                if (response.code() == 429) {
                    LOGGER.warn("百炼 限流 (HTTP 429)，本批回退确定性规则。model={}", model);
                    return Optional.empty();
                }
                if (!response.isSuccessful()) {
                    LOGGER.warn("百炼 返回 HTTP {}：{}", response.code(), text.length() > 300 ? text.substring(0, 300) : text);
                    return Optional.empty();
                }
                JsonNode root = mapper.readTree(text);
                JsonNode message = root.path("choices").path(0).path("message");
                String content = message.path("content").asText("");
                if (content.isBlank()) {
                    // 思考模型会把正文放进 reasoning_content，content 为空 —— 生产上表现为"整批丢失"
                    LOGGER.warn("百炼 返回正文为空（reasoning_len={} finish={}）",
                            message.path("reasoning_content").asText("").length(),
                            root.path("choices").path(0).path("finish_reason").asText(""));
                    return Optional.empty();
                }
                return Optional.of(content);
            }
        } catch (Exception exception) {
            // OkHttp 不声明 InterruptedException；超时取消以 InterruptedIOException 形式抛出，
            // 这里沿用 CloudflareWorkersAiAdvisor 的写法保留中断标记
            if (exception instanceof InterruptedException
                    || exception instanceof java.io.InterruptedIOException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.warn("百炼 调用不可用，回退确定性规则：{}", exception.getMessage());
            return Optional.empty();
        }
    }

    /** Same tolerance as worker.js parseModelJson: strip code fences, then salvage the outermost object. */
    Optional<JsonNode> parseJson(String text) {
        if (text == null) return Optional.empty();
        String raw = text.trim().replaceAll("^```(?:json)?", "").replaceAll("```$", "").trim();
        try { return Optional.of(mapper.readTree(raw)); } catch (Exception ignored) { /* salvage below */ }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) return Optional.empty();
        try { return Optional.of(mapper.readTree(raw.substring(start, end + 1))); }
        catch (Exception exception) { return Optional.empty(); }
    }
}
