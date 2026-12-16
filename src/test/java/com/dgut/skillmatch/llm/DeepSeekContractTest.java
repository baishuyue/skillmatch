package com.dgut.skillmatch.llm;

import com.dgut.skillmatch.config.LlmConfig;
import com.dgut.skillmatch.util.JsonUtils;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 仅本机回环端口、合成输入、非真实密钥。不能用这些结果代表正式账号已联通。 */
class DeepSeekContractTest {
    private static final String KEY = "synthetic-only-token";
    private static final String VALID = """
            {"summary":"先完成缓存失效验证","strengths":["Java"],"gaps":["Redis"],
             "learningPlan":["记录失效前后的查询次数"],"interviewQuestions":["为什么会读到旧值？"],
             "resumeTips":["说明你如何定位过期数据"],"disclaimer":"仅供参考"}
            """;
    private final AtomicInteger hits = new AtomicInteger();
    private HttpServer server;
    private volatile String method;
    private volatile String path;
    private volatile String auth;
    private volatile String sent;

    private LlmConfig serve(int status, String response, int waitMs) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                hits.incrementAndGet();
                method = exchange.getRequestMethod();
                path = exchange.getRequestURI().getPath();
                auth = exchange.getRequestHeaders().getFirst("Authorization");
                sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (status == 307 && hits.get() == 1) exchange.getResponseHeaders().add("Location", "/other");
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                if (waitMs > 0) {
                    try {
                        Thread.sleep(waitMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        return new LlmConfig(true, "http://127.0.0.1:" + server.getAddress().getPort() + "/",
                KEY, LlmConfig.DEEPSEEK_MODEL, waitMs > 0 ? 1 : 5, 20);
    }

    @AfterEach
    void close() {
        if (server != null) server.stop(0);
    }

    private static String response(String reason, String content) {
        return JsonUtils.toJson(Map.of("choices", List.of(Map.of("finish_reason", reason,
                        "message", Map.of("content", content, "reasoning_content", "内部信息"))),
                "usage", Map.of("prompt_tokens", 42, "completion_tokens", 21)));
    }

    @Test
    void sendsConfirmedContentAndDisplaysActualReply() throws Exception {
        var config = serve(200, response("stop", VALID), 0);
        var completion = new OpenAiCompatibleLlmClient(config).complete("输出 json", "如何检查缓存失效？");
        assertEquals(1, hits.get());
        assertEquals("POST", method);
        assertEquals("/chat/completions", path);
        assertEquals("Bearer " + KEY, auth);
        assertFalse(sent.contains(KEY));
        var json = JsonUtils.parseTree(sent);
        assertEquals("deepseek-flash", json.at("/model").asText());
        assertEquals("disabled", json.at("/thinking/type").asText());
        assertEquals("json_object", json.at("/response_format/type").asText());
        assertFalse(json.at("/stream").asBoolean(true));
        assertEquals("如何检查缓存失效？", json.at("/messages/1/content").asText());
        assertEquals("system", json.at("/messages/0/role").asText());
        assertEquals(42, completion.promptTokens());
        assertEquals(21, completion.completionTokens());
        LlmAdvice advice = AiAdviceValidator.validate(completion.content(), List.of());
        assertFalse(advice.fallback());
        assertEquals("先完成缓存失效验证", advice.summary());
        assertEquals(List.of("记录失效前后的查询次数"), advice.learningPlan());
    }

    @Test
    void untrustedUrlsRejectedAndDeepSeekRouteIsPinned() {
        LlmConfig manual = LlmConfig.deepSeek(KEY);
        assertTrue(manual.ready());
        assertEquals("https://api.deepseek.com/chat/completions", manual.endpoint().toString());
        assertEquals("DeepSeek", manual.provider());
        assertFalse(manual.toString().contains(KEY));
        assertFalse(LlmConfig.deepSeek("a\r\nb").ready());
        for (String bad : List.of("http://api.deepseek.com", "https://api.deepseek.com.evil.example",
                "http://127.0.0.1", "http://10.0.0.1:8888", "https://evil@api.deepseek.com",
                "https://api.deepseek.com?auth=x", "https://api.deepseek.com/#a",
                "https://api.deepseek.com/other", "https://api.deepseek.com:444", "not an url")) {
            var config = new LlmConfig(true, bad, KEY, "deepseek-flash", 8, 20);
            assertFalse(config.ready(), bad);
            assertEquals("LLM-001", assertThrows(LlmException.class, () ->
                    new OpenAiCompatibleLlmClient(config).complete("json", "问题")).getErrorCode());
        }
        for (String ending : List.of("", "/", "/v1", "/v1/", "/chat/completions", "/v1/chat/completions/")) {
            var config = new LlmConfig(true, LlmConfig.DEEPSEEK_BASE + ending, KEY, "deepseek-flash", 8, 20);
            assertTrue(config.ready());
            assertEquals(ending.startsWith("/v1") ? "/v1/chat/completions" : "/chat/completions",
                    config.endpoint().getPath());
        }
    }

    @Test
    void oneAttemptOnlyForErrorsAndRedirects() throws Exception {
        for (var entry : Map.of(401, "LLM-AUTH", 402, "LLM-BALANCE", 429, "LLM-RATE",
                403, "LLM-AUTH", 307, "LLM-002", 503, "LLM-002", 404, "LLM-CONFIG").entrySet()) {
            hits.set(0);
            var client = new OpenAiCompatibleLlmClient(serve(entry.getKey(), KEY, 0));
            LlmException ex = assertThrows(LlmException.class, () -> client.complete("json", "问题"));
            assertEquals(entry.getValue(), ex.getErrorCode());
            assertFalse(ex.getMessage().contains(KEY));
            assertEquals(1, hits.get());
            close();
        }
    }

    @Test
    void timeoutAlsoAppliesToDelayedBody() throws Exception {
        var client = new OpenAiCompatibleLlmClient(serve(200, response("stop", VALID), 1500));
        LlmException ex = assertThrows(LlmException.class, () -> client.complete("json", "问题"));
        assertEquals("LLM-TIMEOUT", ex.getErrorCode());
        assertEquals(1, hits.get());
    }

    @Test
    void rejectTruncatedEmptyOversizedMalformedAndEchoedSecret() throws Exception {
        for (String body : List.of(response("length", VALID), response("stop", "  "),
                response("stop", KEY), "null", "not-json", "x".repeat(270_000))) {
            var client = new OpenAiCompatibleLlmClient(serve(200, body, 0));
            assertThrows(LlmException.class, () -> client.complete("json", "问题"));
            close();
        }
        assertThrows(IllegalArgumentException.class, () -> AiAdviceValidator.validate("null", List.of()));
        assertThrows(IllegalArgumentException.class, () -> AiAdviceValidator.validate(
                VALID.replace("Java", "a@example.org"), List.of()));
        assertThrows(IllegalArgumentException.class, () -> AiAdviceValidator.validate(
                VALID.replace("Java", "\\u5f20\\u4e09"), List.of("张三")));
    }

    @Test
    void minimalPromptAcrossAllTasks() {
        var context = new AdviceContext("Java 岗位", "研发", "东莞", "薪酬", "", "",
                List.of("Java"), List.of("Redis"), List.of("MySQL"), List.of("我的项目"),
                List.of("某公司实习"), List.of("证书编号"), List.of("优势"), List.of("差距"),
                "算法版本", "79.0", "", "", "学校", "专业",
                "张三 2024999 test@example.org 13800138000 sk-syntheticKeyOnly 怎么准备？");
        for (AiTask task : AiTask.values()) {
            var prompt = AdvicePrompt.render(task, context, List.of("张三", "2024999"), true);
            for (var secret : List.of("我的项目", "某公司实习", "证书编号", "算法版本", "学校",
                    "张三", "2024999", "test@example.org", "13800138000", "syntheticKeyOnly")) {
                assertFalse(prompt.contains(secret), secret);
            }
            assertTrue(prompt.contains("怎么准备"));
            assertTrue(prompt.contains("MySQL"));
            assertFalse(AdvicePrompt.render(task, context, List.of(), false).contains("MySQL"));
        }
    }
}
