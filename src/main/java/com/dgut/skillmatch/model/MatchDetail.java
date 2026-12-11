package com.dgut.skillmatch.model;

import java.math.BigDecimal;

/**
 * 匹配详情(推荐结果页:匹配结果 + 岗位概要,一次联查产出)。
 * insights(P9):服务层用 Jackson 从 explanation 的 enhance 键解析出的
 * 类型化洞察(实际生效版本 / 回退原因 / MMR / 反事实 / 图谱信息),
 * 永不为 null(2.0 历史行与异常行为空洞察);UI 不再自行解析 JSON。
 */
public record MatchDetail(long jobId, String jobTitle, String companyName, String city,
                          JobSummary job, BigDecimal totalScore, BigDecimal confidence,
                          MatchLevel matchLevel, String strengthsJson, String gapsJson,
                          String explanationJson, MatchInsights insights) {

    /** 旧 11 参签名(P8 及之前):既有调用点不改一行仍可编译,洞察为空对象。 */
    public MatchDetail(long jobId, String jobTitle, String companyName, String city,
                       JobSummary job, BigDecimal totalScore, BigDecimal confidence,
                       MatchLevel matchLevel, String strengthsJson, String gapsJson,
                       String explanationJson) {
        this(jobId, jobTitle, companyName, city, job, totalScore, confidence, matchLevel,
                strengthsJson, gapsJson, explanationJson, MatchInsights.empty());
    }
}