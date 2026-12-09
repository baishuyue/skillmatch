package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/**
 * 大模型调用日志(只记元数据:谁、什么场景、成功与否、耗时;
 * 不记 prompt 原文与响应正文,更不含 API Key)。
 */
public record LlmLog(long id, Long userId, String scene, String model, LlmStatus status,
                     Integer promptTokens, Integer completionTokens, Integer durationMs,
                     String errorCode, LocalDateTime createdAt) {
}