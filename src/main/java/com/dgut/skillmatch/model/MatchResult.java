package com.dgut.skillmatch.model;

import java.math.BigDecimal;

/**
 * 单岗位匹配结果(推荐引擎产出、库表存储、结果页展示共用)。
 * strengths/gaps/explanation 为 JSON 文本,结构见附录 A.6。
 */
public record MatchResult(long runId, long studentId, long jobId,
                           BigDecimal totalScore, BigDecimal skillScore,
                           BigDecimal preferenceScore, BigDecimal backgroundScore,
                           BigDecimal experienceScore, BigDecimal potentialScore,
                           BigDecimal confidence, MatchLevel matchLevel,
                           String strengthsJson, String gapsJson, String explanationJson) {
}