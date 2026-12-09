package com.dgut.skillmatch.llm;

/**
 * 远端大模型客户端抽象(OpenAI 兼容 chat/completions 协议)。
 * UI 与服务层只依赖本接口,测试可注入固定实现。
 */
public interface LlmClient {

    /** 模型名(llm_logs.model 记录远端配置的模型)。 */
    String name();

    /**
     * 单轮补全。systemPrompt 为系统提示词(F.2),userPrompt 为用户提示词(F.3)。
     *
     * @throws LlmException 网络/HTTP/响应结构异常(LLM-002/LLM-003 语义)
     */
    Completion complete(String systemPrompt, String userPrompt) throws LlmException;

    /** 一次补全的内容与用量(用量可空)。 */
    record Completion(String content, Integer promptTokens, Integer completionTokens) {
    }
}