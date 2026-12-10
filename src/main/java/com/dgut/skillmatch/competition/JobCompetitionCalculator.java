package com.dgut.skillmatch.competition;

import java.util.List;

/**
 * 岗位竞争指数(P8-D 高级功能 §4.3):
 * competitionIndex = 100 ×(0.30×matchRate + 0.25×avgCoverage + 0.20×topCoverage
 *                     + 0.15×skillRarity + 0.10×salaryAttractiveness)。
 *
 * <p>口径:matchRate = 匹配候选人(必需技能加权覆盖 ≥ 0.6)/ 候选人总数;
 * avgCoverage = 候选人平均必需覆盖;topCoverage = 最高必需覆盖;
 * skillRarity = 1 - 平均(各必需技能被候选人掌握的比例);
 * salaryAttractiveness = 岗位薪资中位数 / 同类岗位薪资中位数,
 * 截断 [0,1.5] 后 ÷1.5 归一(同类样本缺失时取中性值 1/1.5)。
 * 等级:&lt;40 低 / 40-70 中(含边界)/ &gt;70 高。
 *
 * <p>纯函数:候选人池与逐技能掌握比例由服务层组装
 * (演示学生真实口径 + 合成同伴),本类只做聚合与加权,便于确定性测试。
 */
public final class JobCompetitionCalculator {

    public static final double W_MATCH_RATE = 0.30;
    public static final double W_AVG_COVERAGE = 0.25;
    public static final double W_TOP_COVERAGE = 0.20;
    public static final double W_SKILL_RARITY = 0.15;
    public static final double W_SALARY = 0.10;

    /** 匹配候选人阈值:必需技能加权覆盖率 ≥ 0.6 视为「匹配」。 */
    public static final double MATCH_COVERAGE_THRESHOLD = 0.6;

    /** 薪资吸引力归一上限:岗位中位数超出同类中位数 50% 记满 1.0。 */
    public static final double SALARY_CAP = 1.5;

    /** 等级分界:指数 &lt; 40 为低竞争,&gt; 70 为高竞争,边界(40、70)归「中」。 */
    public static final double LOW_UPPER_BOUND = 40.0;
    public static final double HIGH_LOWER_BOUND = 70.0;

    /** 候选人样本不足阈值:少于 10 名候选人时指数仅供参考。 */
    public static final int MIN_CANDIDATES = 10;

    private JobCompetitionCalculator() {
    }

    /** 指数五元组(各分量均已归一到 [0,1])。 */
    public record IndexParts(double matchRate, double avgCoverage,
                             double topCoverage, double skillRarity,
                             double salaryAttractiveness) {
    }

    /** 竞争指数(0-100,保留一位小数)。 */
    public static double index(IndexParts parts) {
        return round1(100.0 * (W_MATCH_RATE * parts.matchRate()
                + W_AVG_COVERAGE * parts.avgCoverage()
                + W_TOP_COVERAGE * parts.topCoverage()
                + W_SKILL_RARITY * parts.skillRarity()
                + W_SALARY * parts.salaryAttractiveness()));
    }

    /** 竞争等级标签:低 / 中 / 高(40、70 归「中」)。 */
    public static String levelOf(double index) {
        if (index < LOW_UPPER_BOUND) {
            return "低";
        }
        if (index > HIGH_LOWER_BOUND) {
            return "高";
        }
        return "中";
    }

    /** 候选人覆盖率聚合:匹配数(≥ 0.6)/匹配率/平均/最高;空池全为 0。 */
    public record CoverageAggregates(int matchedCount, double matchRate,
                                      double avgCoverage, double topCoverage) {
    }

    public static CoverageAggregates aggregates(List<Double> coverages) {
        if (coverages == null || coverages.isEmpty()) {
            return new CoverageAggregates(0, 0.0, 0.0, 0.0);
        }
        int matched = 0;
        double sum = 0.0;
        double top = 0.0;
        for (double coverage : coverages) {
            if (coverage >= MATCH_COVERAGE_THRESHOLD) {
                matched++;
            }
            sum += coverage;
            top = Math.max(top, coverage);
        }
        int size = coverages.size();
        return new CoverageAggregates(matched, (double) matched / size,
                sum / size, top);
    }

    /** 技能稀缺度:1 - 平均掌握比例,截断 [0,1];无必需技能记 0(无稀缺可言)。 */
    public static double skillRarity(List<Double> masteryFractions) {
        if (masteryFractions == null || masteryFractions.isEmpty()) {
            return 0.0;
        }
        double avg = masteryFractions.stream().mapToDouble(d -> d)
                .average().orElse(0.0);
        return Math.max(0.0, Math.min(1.0, 1.0 - avg));
    }

    /**
     * 薪资吸引力:岗位薪资中位数 / 同类岗位薪资中位数,截断 [0,1.5] 后 ÷1.5;
     * 任一为 0(面议或同类样本缺失)取中性值 1/1.5(不做极端拉扯)。
     */
    public static double salaryAttractiveness(long jobMidpoint, long categoryMedian) {
        if (jobMidpoint <= 0 || categoryMedian <= 0) {
            return 1.0 / SALARY_CAP;
        }
        double ratio = (double) jobMidpoint / categoryMedian;
        double capped = Math.max(0.0, Math.min(SALARY_CAP, ratio));
        return capped / SALARY_CAP;
    }

    /** 你的排名:1 + 覆盖率严格高于你的候选人数(同分不晋级)。 */
    public static int rankOf(double myCoverage, List<Double> peerCoverages) {
        int rank = 1;
        for (double coverage : peerCoverages) {
            if (coverage > myCoverage) {
                rank++;
            }
        }
        return rank;
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}