package com.dgut.skillmatch.model;

import java.math.BigDecimal;

/**
 * 匹配详情(推荐结果页:匹配结果 + 岗位概要,一次联查产出)。
 */
public record MatchDetail(long jobId, String jobTitle, String companyName, String city,
                          JobSummary job, BigDecimal totalScore, BigDecimal confidence,
                          MatchLevel matchLevel, String strengthsJson, String gapsJson,
                          String explanationJson) {
}