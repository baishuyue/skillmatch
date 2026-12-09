package com.dgut.skillmatch.config;

/**
 * 大模型配置(P2,默认关闭):OpenAI 兼容接口。
 * enabled=false 或调用失败时,自动降级为本地建议(LLM-002),
 * 不影响主流程。API Key 只来自环境变量。
 */
public record LlmConfig(boolean enabled, String baseUrl, String apiKey, String model,
                        int timeoutSeconds, int dailyLimit) {
    public LlmConfig {
        if (baseUrl == null) baseUrl = "";
        if (apiKey == null) apiKey = "";
        if (model == null) model = "";
        if (timeoutSeconds <= 0) timeoutSeconds = 8;
        if (dailyLimit <= 0) dailyLimit = 20;
    }

    /** 大模型功能可用的前提:开关打开且关键参数齐全。 */
    public boolean ready() {
        return enabled && !baseUrl.isBlank() && !apiKey.isBlank() && !model.isBlank();
    }
}