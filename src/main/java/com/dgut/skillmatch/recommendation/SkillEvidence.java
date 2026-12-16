package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** 与正式推荐同一时点的技能证据；仅持久化汇总，不复制自评文本或临时答案。 */
public record SkillEvidence(long jobId, int required, int met, int unknown, Double lower, Double upper) {
    public SkillEvidence {
        boolean scorable = required > 0 && 2L * unknown <= required;
        if (required < 0 || met < 0 || unknown < 0 || (long) met + unknown > required
                || (lower == null) != (upper == null) || scorable != (lower != null)
                || (scorable && !(0 <= lower && lower <= upper && upper <= 100))) {
            throw new IllegalArgumentException("技能核对数据无效");
        }
    }

    private static SkillEvidence summarize(EvidenceRanker.Assessment assessment) {
        return new SkillEvidence(assessment.opening().jobId(), assessment.required(), assessment.met(),
                assessment.unknown(), assessment.range().map(EvidenceRanker.Range::lower).orElse(null),
                assessment.range().map(EvidenceRanker.Range::upper).orElse(null));
    }

    /** IDF 必须使用完整候选集，而非仅入榜的岗位。证据下限不是综合分，不参与总分排序。 */
    public static List<MatchResult> attach(StudentProfile profile, Map<Long, JobRequirement> requirements,
                                            List<MatchResult> ranked) {
        var levels = profile.skills().stream().collect(Collectors.toMap(StudentSkill::skillId, StudentSkill::level));
        var jobs = requirements.values().stream().map(r -> new EvidenceRanker.Opening(
                r.job().id(), r.job().title(), r.job().companyName(), r.skills())).toList();
        var evidence = EvidenceRanker.rank(levels, jobs).stream().map(SkillEvidence::summarize)
                .collect(Collectors.toMap(SkillEvidence::jobId, e -> e));
        return ranked.stream().map(row -> {
            var explanation = JsonUtils.readMap(row.explanationJson());
            explanation.put("recommendationPolicy", RecommendationPolicy.E1.code());
            explanation.put("skillEvidence", evidence.get(row.jobId()));
            return row.withExplanation(JsonUtils.toJson(explanation));
        }).toList();
    }

    public static Optional<SkillEvidence> read(MatchDetail row) {
        try {
            var node = JsonUtils.parseTree(row.explanationJson()).path("skillEvidence");
            if (!node.isObject() || !node.has("lower") || !node.has("upper")) return Optional.empty();
            var value = JsonUtils.mapper().treeToValue(node, SkillEvidence.class);
            return row.jobId() == value.jobId() ? Optional.of(value) : Optional.empty();
        } catch (java.io.IOException | IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
