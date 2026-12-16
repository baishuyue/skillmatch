package com.dgut.skillmatch.service;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchInsights;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.IntentShortlist;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.LinkedHashMap;
import java.util.List;

/** 进入此处前已重查账号、角色和学生授权。普通视图不透传原始解释或引擎元数据。 */
final class RecommendationView {
    private RecommendationView() {}

    static String version(Session user, String effective) {
        return user.role() == Role.ADMIN ? effective : null;
    }

    static RecommendationRun run(Session user, RecommendationRun run) {
        if (user.role() == Role.ADMIN) return run;
        return new RecommendationRun(run.id(), run.studentId(), null, run.profileHash(),
                run.candidateCount(), run.topN(), run.createdAt());
    }

    static List<MatchDetail> results(Session user, List<MatchDetail> raw) {
        return user.role() == Role.ADMIN ? raw : raw.stream().map(d -> detail(user, d)).toList();
    }

    static MatchDetail detail(Session user, MatchDetail raw) {
        if (raw == null || user.role() == Role.ADMIN) return raw;
        // 必须先在原始入榜快照上执行严格的版本、结构、岗位归属检查，再丢弃内部版本字段。
        var audit = RequirementAudit.read(raw).orElse(null);
        var intent = audit == null ? null : IntentShortlist.read(raw).orElse(null);
        var original = JsonUtils.readMap(raw.explanationJson());
        var explanation = new LinkedHashMap<String, Object>();
        for (String key : List.of("summary", "skill", "preference", "background", "experience",
                "potential", "confidence", "relatedExperience", "skillEvidence")) {
            if (original.containsKey(key)) explanation.put(key, original.get(key));
        }
        if (original.containsKey("ltrSummary")) {
            explanation.put("ltrSummary", "总分为模型综合估计，五项分解仅供参考，不是录用概率。");
        }
        var in = raw.insights();
        var publicInsights = new MatchInsights(null, null, null, in.mmrApplied(), in.rankBeforeMmr(),
                in.counterfactuals(), in.graphCoverage(), in.graphConfidence(), in.graphPaths(), in.learningPath());
        return new MatchDetail(raw.jobId(), raw.jobTitle(), raw.companyName(), raw.city(), raw.job(),
                raw.totalScore(), raw.confidence(), raw.matchLevel(), raw.strengthsJson(), raw.gapsJson(),
                JsonUtils.toJson(explanation), publicInsights, audit, intent);
    }
}
