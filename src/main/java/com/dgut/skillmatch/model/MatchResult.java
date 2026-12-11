package com.dgut.skillmatch.model;

import java.math.BigDecimal;

/**
 * 单岗位匹配结果(推荐引擎产出、库表存储、结果页展示共用)。
 * strengths/gaps/explanation 为 JSON 文本,结构见附录 A.6;
 * explanation 在 v2.1/v3.0 下额外带 enhance 键(MMR/反事实/图谱/回退信息)。
 *
 * <p>rankNo(P9):1..N 的最终展示顺序(MMR 重排后);null 表示引擎未排序
 * (v2.0 历史行/老数据无该列取值,读取时退回分数排序)。
 * 兼容口径:旧 14 参签名保留为次构造器(等价于 rankNo = null),
 * 新代码用 {@link #withRank(long, int)} 生成带 runId 与展示序的副本。
 */
public record MatchResult(long runId, long studentId, long jobId,
                           BigDecimal totalScore, BigDecimal skillScore,
                           BigDecimal preferenceScore, BigDecimal backgroundScore,
                           BigDecimal experienceScore, BigDecimal potentialScore,
                           BigDecimal confidence, MatchLevel matchLevel,
                           String strengthsJson, String gapsJson, String explanationJson,
                           Integer rankNo) {

    /** 旧签名等价构造器(rankNo = null),既有调用方与测试不改一行仍可编译。 */
    public MatchResult(long runId, long studentId, long jobId,
                       BigDecimal totalScore, BigDecimal skillScore,
                       BigDecimal preferenceScore, BigDecimal backgroundScore,
                       BigDecimal experienceScore, BigDecimal potentialScore,
                       BigDecimal confidence, MatchLevel matchLevel,
                       String strengthsJson, String gapsJson, String explanationJson) {
        this(runId, studentId, jobId, totalScore, skillScore, preferenceScore,
                backgroundScore, experienceScore, potentialScore, confidence,
                matchLevel, strengthsJson, gapsJson, explanationJson, null);
    }

    /** 落库前副本:换 runId(新插入行)并写最终展示序 rankNo。 */
    public MatchResult withRunAndRank(long newRunId, int rankNo) {
        return new MatchResult(newRunId, studentId, jobId, totalScore, skillScore,
                preferenceScore, backgroundScore, experienceScore, potentialScore,
                confidence, matchLevel, strengthsJson, gapsJson, explanationJson, rankNo);
    }

    /** 换 explanation JSON(服务层 enhance 合并后)并保留其余字段(含 rankNo)。 */
    public MatchResult withExplanation(String newExplanationJson) {
        return new MatchResult(runId, studentId, jobId, totalScore, skillScore,
                preferenceScore, backgroundScore, experienceScore, potentialScore,
                confidence, matchLevel, strengthsJson, gapsJson, newExplanationJson, rankNo);
    }
}