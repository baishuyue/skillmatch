package com.dgut.skillmatch.competition;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 竞争力六维公式(高级功能设计 §3.3),纯函数、无 I/O:
 *
 * <pre>competitiveness = 0.35×目标岗位覆盖 + 0.20×技能等级(平均等级/5)
 *   + 0.15×项目质量(完整项目数/3 封顶 1) + 0.15×实习(有 1 无 0)
 *   + 0.10×证书(min(数, 2)/2) + 0.05×偏好匹配(引擎 preferenceScore/20)</pre>
 *
 * <p>同一归一化路径适用于真实学生与合成同伴(CompetitivenessCalculator.normalize),
 * 六维均为 0-1 归一值;总分另 ×100 展示(0-100)。完整项目口径复用简历诊断
 * ResumeScorer.isCompleteEntry(动作 + 数字 + 结果)。
 */
public final class CompetitivenessCalculator {

    /** 六维权重(§3.3,和为 1.0)。 */
    public static final double W_COVERAGE = 0.35;
    public static final double W_SKILL = 0.20;
    public static final double W_PROJECT = 0.15;
    public static final double W_INTERNSHIP = 0.15;
    public static final double W_CERTIFICATE = 0.10;
    public static final double W_PREFERENCE = 0.05;

    private CompetitivenessCalculator() {
    }

    /** 六维归一值(0-1)。 */
    public record Dims(double targetJobCoverage, double skillLevel, double projectQuality,
                       double internship, double certificate, double preferenceMatch) {

        /** 维度值按固定顺序展开(页面雷达/优势差距共用顺序)。 */
        public List<Double> values() {
            return List.of(targetJobCoverage, skillLevel, projectQuality,
                    internship, certificate, preferenceMatch);
        }
    }

    /**
     * 原始量 → 归一六维:技能等级按平均等级/5,
     * 项目质量 = 完整项目数/3 封顶 1,实习有 1 无 0,证书 min(数, 2)/2。
     */
    public static Dims normalize(double targetJobCoverage, double skillLevel,
                                 int completeProjects, boolean internship,
                                 int certificates, double preferenceMatch) {
        return new Dims(clamp01(targetJobCoverage), clamp01(skillLevel),
                clamp01(completeProjects / 3.0), internship ? 1.0 : 0.0,
                clamp01(certificates / 2.0), clamp01(preferenceMatch));
    }

    /** 竞争力总分(六维加权和,0-1;0-100 由服务层 ×100)。 */
    public static double score(Dims dims) {
        return W_COVERAGE * dims.targetJobCoverage()
                + W_SKILL * dims.skillLevel()
                + W_PROJECT * dims.projectQuality()
                + W_INTERNSHIP * dims.internship()
                + W_CERTIFICATE * dims.certificate()
                + W_PREFERENCE * dims.preferenceMatch();
    }

    /** 同伴某维度的中位数(偶数取中间两数均值)。 */
    public static double median(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return 0.0;
        }
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.naturalOrder());
        int mid = sorted.size() / 2;
        return sorted.size() % 2 == 1
                ? sorted.get(mid)
                : (sorted.get(mid - 1) + sorted.get(mid)) / 2.0;
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}