package com.dgut.skillmatch.llm;

import com.dgut.skillmatch.config.LlmConfig;
import com.dgut.skillmatch.util.JsonUtils;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** OpenAI 兼容接口。每次确认只发一次 POST；不跟随跳转，不因超时重复计费。 */
public class OpenAiCompatibleLlmClient implements LlmClient {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final LlmConfig config;

    public OpenAiCompatibleLlmClient(LlmConfig config) {
        this.config = config;
    }

    @Override
    public String name() {
        return config.model();
    }

    @Override
    public Completion complete(String systemPrompt, String userPrompt) throws LlmException {
        if (!config.ready()) throw new LlmException("LLM-001", "AI 配置无效");
        if (userPrompt.contains(config.apiKey())) {
            throw new LlmException("LLM-003", "发送内容含密钥，不允许联网");
        }
        HttpRequest request = HttpRequest.newBuilder(config.endpoint())
                .timeout(Duration.ofSeconds(config.timeoutSeconds()))
                .header("Authorization", "Bearer " + config.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        buildRequestBody(systemPrompt, userPrompt), StandardCharsets.UTF_8))
                .build();
        var pending = HTTP.sendAsync(request, meta -> meta.statusCode() == 200
                ? new LimitedBody() : HttpResponse.BodySubscribers.replacing(""));
        try {
            // 包含接收响应正文的总时限，防止只收到响应头后一直挂起。
            HttpResponse<String> response = pending.get(config.timeoutSeconds(), TimeUnit.SECONDS);
            if (response.statusCode() != 200) {
                String code = switch (response.statusCode()) {
                    case 401, 403 -> "LLM-AUTH";
                    case 402 -> "LLM-BALANCE";
                    case 429 -> "LLM-RATE";
                    case 400, 404, 422 -> "LLM-CONFIG";
                    default -> "LLM-002";
                };
                throw new LlmException(code, "AI 服务状态 " + response.statusCode());
            }
            return parseCompletion(response.body());
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new LlmException("LLM-002", "AI 请求已中断");
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new LlmException("LLM-TIMEOUT", "AI 请求超时");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof java.net.http.HttpTimeoutException) {
                throw new LlmException("LLM-TIMEOUT", "AI 请求超时");
            }
            throw new LlmException("LLM-002", "AI 网络或响应异常");
        }
    }

    private Completion parseCompletion(String body) throws LlmException {
        try {
            Map<String, Object> root = JsonUtils.readMap(body);
            if (root != null && root.get("choices") instanceof List<?> choices && !choices.isEmpty()
                    && choices.get(0) instanceof Map<?, ?> choice
                    && "stop".equals(choice.get("finish_reason"))
                    && choice.get("message") instanceof Map<?, ?> message
                    && message.get("content") instanceof String content && !content.isBlank()
                    && !content.contains(config.apiKey())) {
                return new Completion(content, count(root.get("usage"), "prompt_tokens"),
                        count(root.get("usage"), "completion_tokens"));
            }
        } catch (RuntimeException ignored) {
            // 不把模型返回、异常正文或原始请求头透传给界面或日志。
        }
        throw new LlmException("LLM-003", "AI 返回为空、截断或格式不完整");
    }

    private static Integer count(Object usage, String key) {
        if (usage instanceof Map<?, ?> map && map.get(key) instanceof Integer value && value >= 0) {
            return value;
        }
        return null;
    }

    private String buildRequestBody(String system, String user) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("messages", List.of(Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)));
        body.put("stream", false);
        body.put("response_format", Map.of("type", "json_object"));
        body.put("max_tokens", 1400);
        if ("DeepSeek".equals(config.provider()) || config.model().startsWith("deepseek-")) {
            body.put("thinking", Map.of("type", "disabled"));
        }
        return JsonUtils.toJson(body);
    }

    /** 即使远端未提供 Content-Length，仍限制单次响应的内存占用。 */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<String> {
        private final HttpResponse.BodySubscriber<String> target =
                HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        private Flow.Subscription subscription;
        private int remaining = 256 * 1024;

        public CompletionStage<String> getBody() { return target.getBody(); }
        public void onSubscribe(Flow.Subscription s) { subscription = s; target.onSubscribe(s); }
        public void onComplete() { target.onComplete(); }
        public void onError(Throwable t) { target.onError(t); }
        public void onNext(List<ByteBuffer> bytes) {
            for (ByteBuffer part : bytes) {
                if (part.remaining() > remaining) {
                    subscription.cancel();
                    target.onError(new IOException("AI 响应超过限制"));
                    return;
                }
                remaining -= part.remaining();
            }
            target.onNext(bytes);
        }
    }
}
