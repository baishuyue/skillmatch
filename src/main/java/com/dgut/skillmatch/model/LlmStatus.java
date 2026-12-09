package com.dgut.skillmatch.model;

/** 大模型调用结果:成功 / 降级为本地建议 / 失败。 */
public enum LlmStatus {
    SUCCESS, FALLBACK, FAILED
}