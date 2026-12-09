package com.dgut.skillmatch.llm;

import java.util.List;

/**
 * AI 建议统一返回结构(附录 F.4 schema 的 Java 视图)。
 * fallback=true 表示内容来自本地模板(已切换为本地建议),fallbackCode 为降级原因。
 */
public record LlmAdvice(String summary, List<String> strengths, List<String> gaps,
                        List<String> learningPlan, List<String> interviewQuestions,
                        List<String> resumeTips, String disclaimer,
                        boolean fallback, String fallbackCode) {
}