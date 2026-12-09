package com.dgut.skillmatch.llm;

import com.dgut.skillmatch.config.LlmConfig;
import com.dgut.skillmatch.util.JsonUtils;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容 chat/completions 客户端(第 6 章实现说明)。
 * 固定 temperature 0.3 / max_tokens 800(F.7);每请求独立超时;
 * 仅网络超时允许重试一次,其余错误立即失败。
 */
public class OpenAiCompatibleLlmClient implements LlmClient {
    private static final double TEMPERATURE = 0.3;
    private static final int MAX_TOKENS = 800;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    private final LlmConfig config;
    private final HttpClient httpClient;

    public OpenAiCompatibleLlmClient(LlmConfig config) {
        this.config = config;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Override
    public String name() {
        return config.model();
    }

    @Override
    public Completion complete(String systemPrompt, String userPrompt) throws LlmException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(chatCompletionsUrl()))
                .timeout(Duration.ofSeconds(config.timeoutSeconds()))
                .header("Authorization", "Bearer " + config.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        buildRequestBody(systemPrompt, userPrompt), StandardCharsets.UTF_8))
                .build();
        String body = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                HttpResponse<String> response =
                        httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() / 100 != 2) {
                    throw new LlmException("LLM-002",
                            "AI 服务返回状态码 " + response.statusCode());
                }
                body = response.body();
                break;
            } catch (HttpTimeoutException e) {
                if (attempt == 2) {
                    throw new LlmException("LLM-002", "AI 服务响应超时", e);
                }
            } catch (IOException e) {
                throw new LlmException("LLM-002", "AI 网络异常: " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LlmException("LLM-002", "AI 请求被中断", e);
            }
        }
        return parseCompletion(body);
    }

    /** 响应解析:choices[0].message.content + usage 用量。 */
    private Completion parseCompletion(String body) throws LlmException {
        if (body == null || body.isBlank()) {
            throw new LlmException("LLM-003", "AI 返回内容为空");
        }
        Map<String, Object> root;
        try {
            root = JsonUtils.readMap(body);
        } catch (RuntimeException e) {
            throw new LlmException("LLM-003", "AI 返回不是合法 JSON", e);
        }
        Object choicesObj = root.get("choices");
        if (!(choicesObj instanceof List<?> choices) || choices.isEmpty()) {
            throw new LlmException("LLM-003", "AI 返回缺少 choices");
        }
        if (!(choices.get(0) instanceof Map<?, ?> choice)) {
            throw new LlmException("LLM-003", "AI 返回 choices 结构不合法");
        }
        if (!(choice.get("message") instanceof Map<?, ?> message)) {
            throw new LlmException("LLM-003", "AI 返回缺少 message");
        }
        if (!(message.get("content") instanceof String content) || content.isBlank()) {
            throw new LlmException("LLM-003", "AI 返回内容为空");
        }
        Integer promptTokens = integerOf(root.get("usage"), "prompt_tokens");
        Integer completionTokens = integerOf(root.get("usage"), "completion_tokens");
        return new Completion(content, promptTokens, completionTokens);
    }

    private static Integer integerOf(Object usage, String key) {
        if (!(usage instanceof Map<?, ?> usageMap)) {
            return null;
        }
        Object value = usageMap.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        return null;
    }

    private String buildRequestBody(String systemPrompt, String userPrompt) {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(message("system", systemPrompt));
        messages.add(message("user", userPrompt));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("messages", messages);
        body.put("temperature", TEMPERATURE);
        body.put("max_tokens", MAX_TOKENS);
        return JsonUtils.toJson(body);
    }

    private static Map<String, String> message(String role, String content) {
        Map<String, String> message = new LinkedHashMap<>();
        message.put("role", role);
        message.put("content", content);
        return message;
    }

    /** baseUrl 一般以 /v1 结尾,统一补全到 /chat/completions;已带后缀则原样使用。 */
    private String chatCompletionsUrl() {
        String base = config.baseUrl().trim();
        String trimmed = base.endsWith("/")
                ? base.substring(0, base.length() - 1) : base;
        if (trimmed.endsWith("/chat/completions")) {
            return trimmed;
        }
        return trimmed + "/chat/completions";
    }
}