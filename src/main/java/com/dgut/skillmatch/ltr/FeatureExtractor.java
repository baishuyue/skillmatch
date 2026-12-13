package com.dgut.skillmatch.ltr;

import com.dgut.skillmatch.graph.LearningPathFinder;
import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.SkillNormalizer;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.util.ValidationUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * v4.0 特征提取器(设计 §4.2):把画像×岗位快照映射为 35 维特征。
 *
 * <p>来源分三块:技能覆盖/图谱亲和度(PPR)/覆盖率、求职意向与背景(复用 v2.0 分项口径,
 * 经 {@link MatchEngine#components} 桥接)、经历/潜力/文本/岗位规模。
 * 全部特征归一化到 [0,1];缺失值按 0(图谱不可用时图谱类特征为 0)。
 *
 * <p>纯函数、无 I/O:亲和度、热门度由调用方注入的快照决定,同一输入同输出。
 */
public final class FeatureExtractor {

    /** 图谱最短路径的归一化上限(跳数/5,封顶 1)。 */
    static final double MAX_PATH_HOPS = 5.0;

    /** 岗位新鲜度窗口(天):30 天内线性衰减到 0。 */
    static final double FRESHNESS_DAYS = 30.0;

    private final Map<Long, Double> affinity;
    private final SkillGraph graph;
    private final Map<Long, Double> popularity;
    private final LocalDateTime now;

    /**
     * @param affinity   技能 → PPR 亲和度(0-1;空 Map = 图谱特征全 0)
     * @param graph      技能图谱(可 null;null 时 graph_distance 记 1.0 = 未知最远)
     * @param popularity 岗位 → 热门度(0-1,调用方归一;缺省 0)
     * @param now        新鲜度基准时间(null → LocalDateTime.now())
     */
    public FeatureExtractor(Map<Long, Double> affinity, SkillGraph graph,
                            Map<Long, Double> popularity, LocalDateTime now) {
        this.affinity = affinity == null ? Map.of() : Map.copyOf(affinity);
        this.graph = graph;
        this.popularity = popularity == null ? Map.of() : Map.copyOf(popularity);
        this.now = now == null ? LocalDateTime.now() : now;
    }

    /** 反事实仅替换重算后的图谱亲和度，冻结时间、热度和图谱快照。 */
    public FeatureExtractor withAffinity(Map<Long, Double> updated) {
        return new FeatureExtractor(updated, graph, popularity, now);
    }

    /** 提取单岗位特征向量(顺序与 {@link FeatureSchema#NAMES} 一致)。 */
    public FeatureVector extract(StudentProfile profile, JobRequirement requirement) {
        MatchEngine.Components c = MatchEngine.components(profile, requirement);
        Job job = requirement.job();

        double weighted = 0.75 * c.requiredCoverage() + 0.25 * c.preferredCoverage();
        double graphAffinity = affinityCoverage(requirement.skills());
        double graphCoverage = graphCoverage(requirement);

        int jobSkills = requirement.skills().size();
        int requiredCount = requirement.requiredSkills().size();
        long coreGaps = requirement.requiredSkills().stream()
                .filter(js -> js.weight().doubleValue() >= 2.5 && profile.levelOf(js.skillId()) <= 0)
                .count();
        long gaps = requirement.skills().stream().filter(js -> coverage(profile, js) < 0.8).count();
        long requiredGaps = requirement.requiredSkills().stream()
                .filter(js -> coverage(profile, js) < 0.8).count();
        long matched = requirement.skills().stream()
                .filter(js -> profile.levelOf(js.skillId()) > 0).count();

        double[] v = new double[FeatureSchema.SIZE];
        int i = 0;
        v[i++] = clamp(c.requiredCoverage());
        v[i++] = clamp(c.preferredCoverage());
        v[i++] = clamp(weighted);
        v[i++] = clamp(graphAffinity);
        v[i++] = clamp(graphCoverage);
        v[i++] = ratio(coreGaps, requiredCount);
        v[i++] = ratio(gaps, jobSkills);
        v[i++] = ratio(requiredGaps, requiredCount);
        v[i++] = clamp(graphDistance(profile, requirement));
        v[i++] = ratio(matched, jobSkills);
        v[i++] = c.category() > 0 ? 1.0 : 0.0;
        v[i++] = c.city() > 0 ? 1.0 : 0.0;
        v[i++] = clamp(c.salary() / 4.0);
        v[i++] = clamp(c.employment() / 2.0);
        v[i++] = clamp(c.remote() / 2.0);
        v[i++] = clamp(c.major() / 7.0);
        v[i++] = clamp(c.education() / 5.0);
        v[i++] = clamp(c.graduation() / 3.0);
        v[i++] = c.major() == 4.0 ? 1.0 : 0.0;
        v[i++] = Math.min(c.relatedProjects(), 3) / 3.0;
        v[i++] = Math.min(c.relatedExperiences(), 2) / 2.0;
        v[i++] = clamp(c.projectQuality() / 2.0);
        v[i++] = clamp(c.diversity() / 2.0);
        v[i++] = Math.min(c.certificates(), 2) / 2.0;
        v[i++] = clamp(c.breadth());
        v[i++] = clamp(c.avgLevel());
        v[i++] = clamp(c.confidence());
        v[i++] = clamp(c.preferenceCompleteness());
        v[i++] = clamp(textSimilarity(profile, requirement));
        v[i++] = clamp(popularity.getOrDefault(job.id(), 0.0));
        v[i++] = freshness(job.publishedAt());
        v[i++] = Math.min(requiredCount, 8) / 8.0;
        v[i++] = Math.min(requirement.preferredSkills().size(), 8) / 8.0;
        v[i++] = Math.min(profile.skills().size(), 20) / 20.0;
        v[i] = Math.min(profile.projects().size() + profile.experiences().size(), 5) / 5.0;
        return new FeatureVector(v);
    }

    // ------------------------------------------------------------ 技能/图谱

    /** 覆盖率 = 学生等级/要求等级,封顶 1(与 v2.0 同式)。 */
    static double coverage(StudentProfile profile, JobSkill js) {
        int level = profile.levelOf(js.skillId());
        return level <= 0 ? 0.0 : Math.min((double) level / js.minLevel(), 1.0);
    }

    /** 加权亲和度覆盖率:Σ w×aff / Σ w(无技能 → 0)。 */
    private double affinityCoverage(Iterable<JobSkill> skills) {
        double weighted = 0.0;
        double total = 0.0;
        for (JobSkill js : skills) {
            double w = js.weight().doubleValue();
            weighted += w * affinity.getOrDefault(js.skillId(), 0.0);
            total += w;
        }
        return total == 0.0 ? 0.0 : weighted / total;
    }

    private double graphCoverage(JobRequirement requirement) {
        double req = affinityCoverage(requirement.requiredSkills());
        double pref = requirement.preferredSkills().isEmpty()
                ? req : affinityCoverage(requirement.preferredSkills());
        return 0.75 * req + 0.25 * pref;
    }

    /** 差距技能的平均归一化最短距离(已掌握记 0;无路径记 1;无差距记 0)。 */
    private double graphDistance(StudentProfile profile, JobRequirement requirement) {
        Set<Long> unmet = new LinkedHashSet<>();
        for (JobSkill js : requirement.skills()) {
            if (coverage(profile, js) < 0.8) {
                unmet.add(js.skillId());
            }
        }
        if (unmet.isEmpty()) {
            return 0.0;
        }
        if (graph == null) {
            return 1.0;
        }
        Set<Long> sources = new HashSet<>();
        for (StudentSkill skill : profile.skills()) {
            if (skill.level() >= 2) {
                sources.add(skill.skillId());
            }
        }
        double sum = 0.0;
        for (long target : unmet) {
            LearningPathFinder.Path path = LearningPathFinder.shortestPath(
                    graph, sources, target, Map.of());
            int hops = path.skillIds().isEmpty() ? -1 : path.skillIds().size() - 1;
            sum += hops < 0 ? 1.0 : Math.min(1.0, hops / MAX_PATH_HOPS);
        }
        return sum / unmet.size();
    }

    // ------------------------------------------------------------ 文本 / 新鲜度

    /**
     * 文本相似度:学生侧(技能名 + 项目技术栈 + 实习岗位/描述)与
     * 岗位侧(标题 + 描述 + 技能名)的词袋余弦相似度(空格/标点切分,英文小写归一)。
     */
    static double textSimilarity(StudentProfile profile, JobRequirement requirement) {
        Set<String> a = studentTokens(profile);
        Set<String> b = jobTokens(requirement);
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        int inter = 0;
        for (String token : a) {
            if (b.contains(token)) {
                inter++;
            }
        }
        return inter / Math.sqrt((double) a.size() * b.size());
    }

    private static Set<String> studentTokens(StudentProfile profile) {
        Set<String> tokens = new LinkedHashSet<>();
        for (StudentSkill skill : profile.skills()) {
            // 只有 id 时无法还原技能名,项目/实习/岗位技能侧已覆盖文本信号
            tokens.add("id:" + skill.skillId());
        }
        for (Project project : profile.projects()) {
            addTokens(tokens, project.techStack());
            addTokens(tokens, project.description());
        }
        for (Experience experience : profile.experiences()) {
            addTokens(tokens, experience.position());
            addTokens(tokens, experience.description());
        }
        return tokens;
    }

    private static Set<String> jobTokens(JobRequirement requirement) {
        Set<String> tokens = new LinkedHashSet<>();
        Job job = requirement.job();
        addTokens(tokens, job.title());
        addTokens(tokens, job.description());
        for (JobSkill js : requirement.skills()) {
            addTokens(tokens, SkillNormalizer.normalizeSkill(js.skillName()));
        }
        return tokens;
    }

    private static void addTokens(Set<String> tokens, String text) {
        if (text == null) {
            return;
        }
        for (String raw : ValidationUtils.splitTechStack(text)) {
            String token = raw.trim().toLowerCase(Locale.ROOT);
            if (!token.isEmpty() && token.length() >= 2) {
                tokens.add(token);
            }
        }
    }

    /** 新鲜度 = max(0, 1 − 天数/30);发布时间缺失记 0。 */
    private double freshness(LocalDateTime publishedAt) {
        if (publishedAt == null) {
            return 0.0;
        }
        long days = Duration.between(publishedAt, now).toDays();
        return clamp(1.0 - days / FRESHNESS_DAYS);
    }

    // ------------------------------------------------------------ 数值工具

    private static double clamp(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double ratio(long numerator, long denominator) {
        return denominator <= 0 ? 0.0 : clamp((double) numerator / denominator);
    }

    /** 技能 → 亲和度快照(测试/评估直接构造时用)。 */
    public static Map<Long, Double> affinityMap(Map<Long, Double> affinity) {
        return affinity == null ? new HashMap<>() : new HashMap<>(affinity);
    }
}
