package com.dgut.skillmatch.ltr;

import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.StudentProfile;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 多路召回(设计 §5):技能 30 / 类别 20 / 图谱 20 / 内容 20 / 热门 10 / 新鲜 10,
 * union → dedupe → cap 100;不足 10 个时补全部已发布岗位。
 *
 * <p>各通道只用画像与岗位快照,不依赖标签;召回结果与通道贡献写入 enhance.recall,
 * 便于答辩时说明「候选是怎么来的」。
 */
public final class CandidateGenerator {

    static final int SKILL_LIMIT = 30;
    static final int CATEGORY_LIMIT = 20;
    static final int GRAPH_LIMIT = 20;
    static final int CONTENT_LIMIT = 20;
    static final int POPULARITY_LIMIT = 10;
    static final int FRESH_LIMIT = 10;
    static final int MAX_CANDIDATES = 100;
    static final int MIN_CANDIDATES = 10;
    static final int FRESH_DAYS = 30;

    /** 召回结果:候选岗位 id(保持通道合并顺序)+ 各通道实际贡献数。 */
    public record Result(List<Long> jobIds, Map<String, Integer> channels) {
        public Result {
            jobIds = List.copyOf(jobIds);
            channels = Map.copyOf(channels);
        }
    }

    private CandidateGenerator() {
    }

    public static Result recall(StudentProfile profile,
                                Map<Long, JobRequirement> requirements,
                                FeatureExtractor extractor,
                                Map<Long, Double> popularity,
                                LocalDateTime now) {
        LocalDateTime anchor = now == null ? LocalDateTime.now() : now;
        List<JobRequirement> all = new ArrayList<>(requirements.values());
        Map<Long, Double> skillScore = new LinkedHashMap<>();
        Map<Long, Double> graphScore = new LinkedHashMap<>();
        Map<Long, Double> contentScore = new LinkedHashMap<>();
        for (JobRequirement requirement : all) {
            MatchEngine.Components components = MatchEngine.components(profile, requirement);
            skillScore.put(requirement.job().id(),
                    components.requiredCoverage() * 0.75 + components.preferredCoverage() * 0.25);
            FeatureVector x = extractor.extract(profile, requirement);
            graphScore.put(requirement.job().id(), x.get("graph_affinity"));
            contentScore.put(requirement.job().id(), x.get("text_similarity"));
        }

        Set<Long> merged = new LinkedHashSet<>();
        Map<String, Integer> channels = new LinkedHashMap<>();

        channels.put("skill", add(merged, top(all, skillScore, SKILL_LIMIT,
                r -> skillScore.getOrDefault(r.job().id(), 0.0) > 0)));
        CareerPreference pref = profile.preference();
        Long preferredCategory = pref == null ? null : pref.preferredCategoryId();
        List<JobRequirement> categoryCandidates = preferredCategory == null ? List.of()
                : all.stream().filter(r -> r.job().categoryId() == preferredCategory).toList();
        channels.put("category", add(merged, categoryCandidates.stream().limit(CATEGORY_LIMIT).toList()));

        channels.put("graph", add(merged, top(all, graphScore, GRAPH_LIMIT,
                r -> graphScore.getOrDefault(r.job().id(), 0.0) > 0)));
        channels.put("content", add(merged, top(all, contentScore, CONTENT_LIMIT,
                r -> contentScore.getOrDefault(r.job().id(), 0.0) > 0)));

        Map<Long, Double> pop = popularity == null ? Map.of() : popularity;
        channels.put("popularity", add(merged, top(all, pop, POPULARITY_LIMIT,
                r -> pop.getOrDefault(r.job().id(), 0.0) > 0)));

        List<JobRequirement> fresh = all.stream()
                .filter(r -> fresh(r.job(), anchor))
                .sorted(Comparator.comparing((JobRequirement r) -> r.job().publishedAt(),
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(FRESH_LIMIT)
                .toList();
        channels.put("fresh", add(merged, fresh));

        List<Long> candidates = new ArrayList<>(merged);
        if (candidates.size() > MAX_CANDIDATES) {
            candidates = new ArrayList<>(candidates.subList(0, MAX_CANDIDATES));
        }
        if (candidates.size() < MIN_CANDIDATES) {
            for (JobRequirement requirement : all) {
                if (candidates.size() >= MIN_CANDIDATES) {
                    break;
                }
                if (!candidates.contains(requirement.job().id())) {
                    candidates.add(requirement.job().id());
                }
            }
            channels.put("backfillPublished", candidates.size());
        }
        return new Result(candidates, channels);
    }

    /** 排序取前 limit(仅保留 score &gt; 0 的候选);返回新增进 merged 的个数。 */
    private static int add(Set<Long> merged, List<JobRequirement> selected) {
        int added = 0;
        for (JobRequirement requirement : selected) {
            if (merged.add(requirement.job().id())) {
                added++;
            }
        }
        return added;
    }

    private static List<JobRequirement> top(List<JobRequirement> all, Map<Long, Double> scores,
                                            int limit,
                                            java.util.function.Predicate<JobRequirement> keep) {
        return all.stream()
                .filter(keep)
                .sorted(Comparator.comparingDouble(
                        (JobRequirement r) -> -scores.getOrDefault(r.job().id(), 0.0)))
                .limit(limit)
                .toList();
    }

    private static boolean fresh(Job job, LocalDateTime now) {
        if (job.publishedAt() == null) {
            return false;
        }
        return Duration.between(job.publishedAt(), now).toDays() <= FRESH_DAYS
                && !job.publishedAt().isAfter(now);
    }
}
