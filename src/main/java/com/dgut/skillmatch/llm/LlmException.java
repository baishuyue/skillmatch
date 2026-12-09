package com.dgut.skillmatch.llm;

/** 远端大模型调用异常(errorCode 为 LLM-002/003 语义,由服务层决定是否降级)。 */
public class LlmException extends Exception {
    private final String errorCode;

    public LlmException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public LlmException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}