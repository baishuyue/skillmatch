package com.dgut.skillmatch.resume;

import com.dgut.skillmatch.model.JobSkill;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Set;

/**
 * 简历六维打分(高级功能设计 §2.4-§2.8),纯函数、无 I/O:
 * 总分 = 20×结构完整 + 25×关键词覆盖 + 20×证据质量 + 15×表达质量
 * + 10×格式分 + 10×岗位契合(满分 100)。
 *
 * <p>各维均为 0-1 归一值;总分四舍五入到 0.1 后截断到 [0,100]。
 * 边界口径:空简历(无段落/无句子)各维为 0,总分 0;
 * 全命中(六段全有、关键词全覆盖、证据/表达/格式全满、匹配总分 100)为 100。
 *
 * <h3>公式细节</h3>
 * <ul>
 * <li>结构完整 §2.4 = 命中段落数/6;</li>
 * <li>关键词覆盖 §2.5 = 0.7×必需命中 + 0.3×优先命中,
 *     命中 = |岗位技能 ∩ 简历技能| / |岗位技能|(按技能 id、不加权);
 *     优先技能为空时优先命中取必需值(口径对齐 MatchEngine.skillScore),
 *     必需为空而优先非空时对称处理;两侧皆空为 0;</li>
 * <li>证据质量 §2.6 = 0.6×(完整项目/max(项目数,1))
 *     + 0.4×(有结果的实习/max(实习数,1));完整项目 = 有动作 + 有数字
 *     + 有结果,有结果的实习 = 含结果词(如「提升」「降低」);</li>
 * <li>表达质量 §2.7 = 0.5×动作句占比 + 0.5×句长得分,
 *     句长得分 = 1 - |平均句长 - 25|/25 截断到 [0,1];</li>
 * <li>格式分 §2.8 = 长度基准分(300-1500 字为 1.0、1500-2500 为 0.7、
 *     其余 0.4)+ 分点或分段加 0.2,上限 1.0;</li>
 * <li>岗位契合 = 匹配引擎总分/100(外部传入,本类不直接依赖引擎)。</li>
 * </ul>
 */
public final class ResumeScorer {

    /** 动作动词(§2.6 列表 + 常见扩展:开发/编写/重构/部署/落地/修复/上线)。 */
    public static final List<String> ACTION_VERBS = List.of(
            "实现", "设计", "优化", "搭建", "推动", "降低", "提升", "完成",
            "开发", "编写", "重构", "部署", "落地", "修复", "上线");

    /** 结果词(§2.6):含量化结果的句子/段落才算「有结果」。 */
    public static final List<String> RESULT_WORDS = List.of(
            "提升", "降低", "减少", "提高", "达到", "缩短");

    /** 目标平均句长(§2.7 表达质量基准)。 */
    private static final double TARGET_SENTENCE_LENGTH = 25.0;

    private ResumeScorer() {
    }

    /**
     * 六维打分结果:六维归一值 + 必需/优先命中率 + 总分(四舍五入 0.1,截断 [0,100])。
     */
    public record Score(double sectionCompleteness, double keywordCoverage,
                        double evidenceQuality, double expressionQuality,
                        double formatScore, double jobFit,
                        double requiredHit, double preferredHit, double total) {
    }

    /**
     * 打分入口:required/preferred 为目标岗位的必需/优先技能要求
     * (可为空列表);matchTotalScore 为匹配引擎对该生该岗的总分(0-100)。
     */
    public static Score score(ResumeDocument doc, List<JobSkill> required,
                               List<JobSkill> preferred, double matchTotalScore) {
        double sc = sectionCompleteness(doc);
        double[] hits = keywordHits(doc, required, preferred);
        double kc = clamp01(0.7 * hits[0] + 0.3 * hits[1]);
        double ev = clamp01(evidenceQuality(doc));
        double ex = clamp01(expressionQuality(doc));
        double fmt = clamp01(formatScore(doc));
        double fit = clamp01(matchTotalScore / 100.0);
        double total = clamp(round1(20 * sc + 25 * kc + 20 * ev + 15 * ex + 10 * fmt + 10 * fit),
                0.0, 100.0);
        return new Score(round2(sc), round2(kc), round2(ev), round2(ex), round2(fmt),
                round2(fit), round2(hits[0]), round2(hits[1]), total);
    }

    // ------------------------------------------------------------- 六维公式

    /** 结构完整 §2.4:命中段落数/6。 */
    static double sectionCompleteness(ResumeDocument doc) {
        return clamp01(doc.sections().size() / 6.0);
    }

    /** 必需/优先命中率(§2.5,口径对齐 MatchEngine:优先空取必需值,对称处理必需空)。 */
    static double[] keywordHits(ResumeDocument doc, List<JobSkill> required,
                                 List<JobSkill> preferred) {
        Set<Long> resumeSkills = doc.extractedSkillIds();
        if (required.isEmpty() && preferred.isEmpty()) {
            return new double[]{0.0, 0.0};
        }
        double requiredHit = hitRatio(required, resumeSkills);
        double preferredHit = preferred.isEmpty() ? requiredHit : hitRatio(preferred, resumeSkills);
        if (required.isEmpty()) {
            requiredHit = preferredHit;
        }
        return new double[]{clamp01(requiredHit), clamp01(preferredHit)};
    }

    private static double hitRatio(List<JobSkill> jobSkills, Set<Long> resumeSkills) {
        if (jobSkills.isEmpty()) {
            return 0.0;
        }
        long hit = jobSkills.stream().filter(js -> resumeSkills.contains(js.skillId())).count();
        return hit / (double) jobSkills.size();
    }

    /** 证据质量 §2.6:完整项目比 + 有结果的实习比(分母至少 1)。 */
    static double evidenceQuality(ResumeDocument doc) {
        List<String> projects = doc.projectParagraphs();
        List<String> internships = doc.internshipParagraphs();
        long complete = projects.stream().filter(ResumeScorer::isCompleteEntry).count();
        long withResult = internships.stream().filter(ResumeScorer::hasResult).count();
        return 0.6 * (complete / (double) Math.max(projects.size(), 1))
                + 0.4 * (withResult / (double) Math.max(internships.size(), 1));
    }

    /** 完整项目/条目:有动作 + 有数字 + 有结果(§2.6)。 */
    public static boolean isCompleteEntry(String paragraph) {
        String s = safe(paragraph);
        return !s.isEmpty() && hasAction(s) && hasNumber(s) && hasResult(s);
    }

    /** 表达质量 §2.7:动作句占比 + 句长得分。 */
    static double expressionQuality(ResumeDocument doc) {
        List<String> sentences = doc.sentences();
        if (sentences.isEmpty()) {
            return 0.0;
        }
        long actionSentences = sentences.stream().filter(ResumeScorer::hasAction).count();
        double actionRatio = actionSentences / (double) sentences.size();
        double avg = sentences.stream().mapToInt(String::length).average().orElse(0.0);
        double lengthScore = clamp01(1.0 - Math.abs(avg - TARGET_SENTENCE_LENGTH)
                / TARGET_SENTENCE_LENGTH);
        return 0.5 * actionRatio + 0.5 * lengthScore;
    }

    /** 格式分 §2.8:长度基准 + 分点/分段加分,上限 1.0。 */
    static double formatScore(ResumeDocument doc) {
        int len = doc.textLength();
        double base;
        if (len >= 300 && len <= 1500) {
            base = 1.0;
        } else if (len > 1500 && len <= 2500) {
            base = 0.7;
        } else {
            base = 0.4;
        }
        boolean bonus = doc.hasBullets() || doc.sections().size() >= 2;
        return clamp01(base + (bonus ? 0.2 : 0.0));
    }

    // ------------------------------------------------------------ 词典命中

    /** 有动作:含任一动作动词。 */
    public static boolean hasAction(String text) {
        return ACTION_VERBS.stream().anyMatch(safe(text)::contains);
    }

    /** 有数字:含数字字符(个数/百分比/时长等量化表达)。 */
    public static boolean hasNumber(String text) {
        return safe(text).matches(".*\\d.*");
    }

    /** 有结果:含任一结果词。 */
    public static boolean hasResult(String text) {
        return RESULT_WORDS.stream().anyMatch(safe(text)::contains);
    }

    // ------------------------------------------------------------ 数值工具

    private static double clamp01(double v) {
        return clamp(v, 0.0, 1.0);
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double round1(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}