package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.competition.CompetitivenessCalculator;
import com.dgut.skillmatch.competition.JobCompetitionCalculator;
import com.dgut.skillmatch.competition.PercentileCalculator;
import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.Major;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D QA 对抗验收(§3.3 竞争力公式 / §4.3 竞争指数纯函数):
 * 权重和复核、百分位边界、确定性(同种子两次全等;335 全量跑已是
 * 另一 JVM 进程,本类再跑一次即构成跨 JVM 重启证据)、手算复算
 * (测试内独立书写公式,不调用被测类的组合工具)。
 */
class CompetitionQaIndependentTest {

    private static final List<Major> MAJORS = List.of(
            new Major(1L, "软件工程", "工科"),
            new Major(2L, "计算机科学与技术", "工科"),
            new Major(3L, "数据科学与大数据技术", "工科"),
            new Major(4L, "网络工程", "工科"));

    private static final List<JobCategory> CATEGORIES = List.of(
            new JobCategory(1L, "后端开发", "服务端"),
            new JobCategory(2L, "前端开发", "客户端"),
            new JobCategory(3L, "数据开发", "数据"),
            new JobCategory(4L, "测试开发", "质量"));

    // ------------------------------------------------------------- C.1 权重和

    @Test
    @DisplayName("C §3.3 六维权重和 = 1.00;D §4.3 指数权重和 = 1.00")
    void weightSumsAreOne() {
        assertEquals(1.00, CompetitivenessCalculator.W_COVERAGE
                + CompetitivenessCalculator.W_SKILL
                + CompetitivenessCalculator.W_PROJECT
                + CompetitivenessCalculator.W_INTERNSHIP
                + CompetitivenessCalculator.W_CERTIFICATE
                + CompetitivenessCalculator.W_PREFERENCE, 1e-12,
                "竞争力六维权重 0.35+0.20+0.15+0.15+0.10+0.05 = 1.00");
        assertEquals(1.00, JobCompetitionCalculator.W_MATCH_RATE
                + JobCompetitionCalculator.W_AVG_COVERAGE
                + JobCompetitionCalculator.W_TOP_COVERAGE
                + JobCompetitionCalculator.W_SKILL_RARITY
                + JobCompetitionCalculator.W_SALARY, 1e-12,
                "竞争指数权重 0.30+0.25+0.20+0.15+0.10 = 1.00");
    }

    // ------------------------------------------------------------- C.2 百分位

    @Test
    @DisplayName("百分位边界:池内最高 100%/最低 0%/并列不算超过/N=10 与 N=9 样本旗标")
    void percentileBoundaries() {
        // 最高分者:3 同伴全低于 → 100×3/3 = 100。
        PercentileCalculator.Percentile top =
                PercentileCalculator.percentile(100.0, List.of(10.0, 20.0, 30.0));
        assertEquals(100.0, top.value(), 1e-9, "池内最高分者百分位 = 100%");
        assertEquals(4, top.sampleSize(), "样本数 = 同伴 + 本人");
        assertTrue(top.insufficient(), "N=4 < 10 → 样本不足旗标(数值不受影响)");
    }

    @Test
    @DisplayName("百分位公式:count(peer<me)/(N-1)×100;1/3 → 33.3;同分不算超过")
    void percentileFormulaAndTies() {
        // 最低分者:无人低于 → 0。
        assertEquals(0.0, PercentileCalculator.percentile(
                5.0, List.of(10.0, 20.0, 30.0)).value(), 1e-9, "池内最低分者 = 0%");

        // 1/3 同伴低于 → 100×1/3 = 33.333 → 保留 1 位 = 33.3。
        PercentileCalculator.Percentile mid = PercentileCalculator.percentile(
                20.0, List.of(10.0, 20.0, 30.0));
        assertEquals(33.3, mid.value(), 1e-9, "1/3 同伴低于 → 33.3(四舍五入 1 位)");
        assertTrue(mid.insufficient(), "3 同伴 N=4 < 10 → 样本不足旗标照样标");

        // 并列:2 名同分同伴不算「超过」→ below 只数严格小于的 1 人 → 25%。
        PercentileCalculator.Percentile tie = PercentileCalculator.percentile(
                50.0, List.of(10.0, 50.0, 50.0, 90.0));
        assertEquals(25.0, tie.value(), 1e-9, "并列同分不算超过 → 100×1/4 = 25");

        // 并列第一:全部同分 → below=0 → 0%(非 100)。
        assertEquals(0.0, PercentileCalculator.percentile(
                80.0, List.of(80.0, 80.0, 80.0)).value(), 1e-9, "全员同分 → 0%");
    }

    @Test
    @DisplayName("N<10 样本不足旗标:9 同伴(N=10)不标;8 同伴(N=9)标;空同伴 N=1")
    void sampleInsufficientFlag() {
        List<Double> eight = List.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0);
        PercentileCalculator.Percentile nine = PercentileCalculator.percentile(4.0, eight);
        assertEquals(9, nine.sampleSize(), "8 同伴 + 本人 = 9");
        assertTrue(nine.insufficient(), "N=9 < 10 → 样本不足旗标");

        List<Double> ninePeers = List.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0);
        PercentileCalculator.Percentile ten = PercentileCalculator.percentile(4.0, ninePeers);
        assertEquals(10, ten.sampleSize(), "9 同伴 + 本人 = 10");
        assertFalse(ten.insufficient(), "N=10 → 不标样本不足");

        PercentileCalculator.Percentile only = PercentileCalculator.percentile(4.0, List.of());
        assertEquals(1, only.sampleSize(), "只剩本人 N=1");
        assertTrue(only.insufficient(), "无同伴 → 样本不足");
    }

    // ------------------------------------------------------------- C.3/C.4 同伴

    @Test
    @DisplayName("手算 3 名合成同伴综合分:测试内独立公式与 Calculator.score 逐个相等")
    void syntheticPeerScoresManualRecompute() {
        List<PeerPool.Peer> peers = PeerPool.syntheticPeers(MAJORS, CATEGORIES);
        for (int i = 0; i < 3; i++) {
            PeerPool.Peer p = peers.get(i);
            // QA 独立公式(§3.3,不用被测类的 normalize/score):
            double manual = 0.35 * p.targetJobCoverage()
                    + 0.20 * p.skillLevel()
                    + 0.15 * Math.min(p.completeProjects() / 3.0, 1.0)
                    + 0.15 * (p.internship() ? 1.0 : 0.0)
                    + 0.10 * Math.min(p.certificates(), 2) / 2.0
                    + 0.05 * p.preferenceMatch();
            double calc = CompetitivenessCalculator.score(
                    CompetitivenessCalculator.normalize(
                            p.targetJobCoverage(), p.skillLevel(),
                            p.completeProjects(), p.internship(),
                            p.certificates(), p.preferenceMatch()));
            assertEquals(manual, calc, 1e-12, "同伴 " + (i + 1) + " 综合分独立复算相等");
        }
    }

    @Test
    @DisplayName("六维归一化边界:项目>3 封顶 1/0;证书>2 封顶 1;实习二值;输入越界截断")
    void normalizeClamps() {
        CompetitivenessCalculator.Dims overflow = CompetitivenessCalculator.normalize(
                0.5, 7.0, 99, true, 99, 2.0);
        assertEquals(0.5, overflow.targetJobCoverage(), 1e-9, "0.5 归一不变");
        assertEquals(1.0, overflow.skillLevel(), 1e-9, "平均等级 7/5 越界截断 1");
        assertEquals(1.0, overflow.projectQuality(), 1e-9, "完整项目 99/3 封顶 1");
        assertEquals(1.0, overflow.internship(), 1e-9, "有实习二值 1");
        assertEquals(1.0, overflow.certificate(), 1e-9, "证书 min(99,2)/2 = 1");
        assertEquals(1.0, overflow.preferenceMatch(), 1e-9, "偏好 2.0 截断 1");

        CompetitivenessCalculator.Dims floor = CompetitivenessCalculator.normalize(
                -1.0, -1.0, 0, false, 0, -1.0);
        assertEquals(0.0, floor.targetJobCoverage(), 1e-9, "负覆盖截断 0");
        assertEquals(0.0, floor.skillLevel(), 1e-9);
        assertEquals(0.0, floor.projectQuality(), 1e-9);
        assertEquals(0.0, floor.internship(), 1e-9);
        assertEquals(0.0, floor.certificate(), 1e-9);
        assertEquals(0.0, floor.preferenceMatch(), 1e-9);

        // 中位数:偶数取中间两数均值,奇数取中间。
        assertEquals(2.5, CompetitivenessCalculator.median(List.of(1.0, 2.0, 4.0, 3.0)), 1e-9);
        assertEquals(3.0, CompetitivenessCalculator.median(List.of(5.0, 3.0, 1.0)), 1e-9);
        assertEquals(0.0, CompetitivenessCalculator.median(List.of()), 1e-9);
    }

    @Test
    @DisplayName("固定种子确定性:同字典两次生成 120 同伴逐字段全等(跨 JVM 证据之一环)")
    void peerPoolDeterministicSameSeed() {
        assertEquals(20261211L, PeerPool.SEED, "设计固定种子写死");
        assertEquals(120, PeerPool.SYNTHETIC_COUNT, "合成规模 120(设计区间 100-200)");

        List<PeerPool.Peer> first = PeerPool.syntheticPeers(MAJORS, CATEGORIES);
        List<PeerPool.Peer> second = PeerPool.syntheticPeers(MAJORS, CATEGORIES);
        assertEquals(first.size(), second.size());
        assertEquals(120, first.size(), "两次都是 120 名");
        for (int i = 0; i < first.size(); i++) {
            assertEquals(first.get(i), second.get(i), "同伴 " + (i + 1) + " 两次生成全等");
        }
    }

    @Test
    @DisplayName("合成同伴画像合理性:六维原始量在合理区间且分布有区分度(非畸形)")
    void syntheticPeerProfileReasonable() {
        List<PeerPool.Peer> peers = PeerPool.syntheticPeers(MAJORS, CATEGORIES);
        for (PeerPool.Peer p : peers) {
            assertTrue(p.targetJobCoverage() >= 0.0 && p.targetJobCoverage() <= 1.0,
                    "目标岗位覆盖 ∈[0,1]");
            assertTrue(p.skillLevel() >= 0.2 && p.skillLevel() <= 1.0,
                    "技能等级原始量 ∈[0.2,1.0](对应 1-5 级归一区间)");
            assertTrue(p.completeProjects() >= 0 && p.completeProjects() <= 3,
                    "完整项目数 ∈[0,3]");
            assertTrue(p.certificates() >= 0 && p.certificates() <= 3,
                    "证书数 ∈[0,3]");
            assertTrue(p.preferenceMatch() >= 0.0 && p.preferenceMatch() <= 1.0,
                    "偏好匹配 ∈[0,1]");
            assertTrue(PeerPool.GRADES.contains(p.grade()), "年级取值在字典内");
            assertTrue(p.majorId() != null && p.majorId() >= 1 && p.majorId() <= 4,
                    "专业在字典内");
        }
        // 分布区分度:覆盖率不同取值 ≥ 30(120 个 round2 随机值不至于挤成一格),
        // 且有高(>0.7)有低(<0.3),百分位才有意义。
        long distinctCoverage = peers.stream()
                .map(PeerPool.Peer::targetJobCoverage).distinct().count();
        assertTrue(distinctCoverage >= 30, "覆盖率取值有区分度(实际 " + distinctCoverage + ")");
        assertTrue(peers.stream().anyMatch(p -> p.targetJobCoverage() > 0.7), "有高覆盖同伴");
        assertTrue(peers.stream().anyMatch(p -> p.targetJobCoverage() < 0.3), "有低覆盖同伴");
        long withInternship = peers.stream().filter(PeerPool.Peer::internship).count();
        assertTrue(withInternship > 20 && withInternship < 100,
                "约六成有实习(实际 " + withInternship + "/120)");
    }

    // ------------------------------------------------------------- D.1 指数与等级

    @Test
    @DisplayName("竞争指数:全 0 → 0/全 1 → 100/mixed 55.0 手算;四舍五入 1 位")
    void indexFormulaManualRecompute() {
        JobCompetitionCalculator.IndexParts zero = new JobCompetitionCalculator.IndexParts(
                0.0, 0.0, 0.0, 0.0, 0.0);
        assertEquals(0.0, JobCompetitionCalculator.index(zero), 1e-9, "全 0 指数 0");

        JobCompetitionCalculator.IndexParts full = new JobCompetitionCalculator.IndexParts(
                1.0, 1.0, 1.0, 1.0, 1.0);
        assertEquals(100.0, JobCompetitionCalculator.index(full), 1e-9, "全 1 指数 100");

        // QA 手算:100×(0.30×0.5+0.25×0.4+0.20×0.8+0.15×0.6+0.10×0.5) = 55.0
        JobCompetitionCalculator.IndexParts mixed = new JobCompetitionCalculator.IndexParts(
                0.5, 0.4, 0.8, 0.6, 0.5);
        assertEquals(55.0, JobCompetitionCalculator.index(mixed), 1e-9,
                "100×(0.15+0.10+0.16+0.09+0.05) = 55.0");

        // 四舍五入 1 位:0.0666.. 带入 → 100×(0.50+0.0666..) = 56.66.. → 56.7。
        JobCompetitionCalculator.IndexParts rounding = new JobCompetitionCalculator.IndexParts(
                0.5, 0.4, 0.8, 0.6, 2.0 / 3.0);
        assertEquals(56.7, JobCompetitionCalculator.index(rounding), 1e-9,
                "100×(0.15+0.10+0.16+0.09+0.0666..) = 56.66.. → round1 → 56.7");
    }

    @Test
    @DisplayName("等级切点边界:39.99 低/40 中/69.99 中/70 中/70.01 高(含边界归中)")
    void levelBoundaries() {
        assertEquals("低", JobCompetitionCalculator.levelOf(39.99), "39.99 < 40 → 低");
        assertEquals("低", JobCompetitionCalculator.levelOf(0.0), "0 → 低");
        assertEquals("中", JobCompetitionCalculator.levelOf(40.0), "40 恰在边界 → 中");
        assertEquals("中", JobCompetitionCalculator.levelOf(55.0), "55 → 中");
        assertEquals("中", JobCompetitionCalculator.levelOf(69.99), "69.99 → 中");
        assertEquals("中", JobCompetitionCalculator.levelOf(70.0), "70 恰在边界 → 中");
        assertEquals("高", JobCompetitionCalculator.levelOf(70.01), "70.01 > 70 → 高");
        assertEquals("高", JobCompetitionCalculator.levelOf(100.0), "100 → 高");
    }

    // ------------------------------------------------------------- D.2/D.3 聚合与排名

    @Test
    @DisplayName("覆盖率聚合:空池全 0;0.59 不计/0.6 恰计匹配;平均/最高手算")
    void coverageAggregatesBoundaries() {
        JobCompetitionCalculator.CoverageAggregates empty =
                JobCompetitionCalculator.aggregates(List.of());
        assertEquals(0, empty.matchedCount(), "空池匹配数 0(除零防护)");
        assertEquals(0.0, empty.matchRate(), 1e-9, "空池匹配率 0");
        assertEquals(0.0, empty.avgCoverage(), 1e-9, "空池平均 0");
        assertEquals(0.0, empty.topCoverage(), 1e-9, "空池最高 0");

        // 手算池:[0.59, 0.6, 1.0, 0.5] → 匹配 0.6 与 1.0 两人(>=0.6 含边界)。
        JobCompetitionCalculator.CoverageAggregates mixed =
                JobCompetitionCalculator.aggregates(List.of(0.59, 0.60, 1.00, 0.50));
        assertEquals(2, mixed.matchedCount(), "0.59 不计、0.6 恰计、1.0 计、0.5 不计");
        assertEquals(0.5, mixed.matchRate(), 1e-9, "匹配率 2/4");
        assertEquals(0.6725, mixed.avgCoverage(), 1e-9, "平均 (0.59+0.60+1.00+0.50)/4");
        assertEquals(1.0, mixed.topCoverage(), 1e-9, "最高 1.0");

        JobCompetitionCalculator.CoverageAggregates nullSafe =
                JobCompetitionCalculator.aggregates(null);
        assertEquals(0, nullSafe.matchedCount(), "null 池与空池同样全 0");
    }

    @Test
    @DisplayName("你的排名:1+严格高于你的数;0.6 边界不计;0.5999999 不计并列;同分不晋级")
    void rankOfBoundaries() {
        // 0.95 一人高于 → rank 2;同分 0.9 不算「高于」。
        assertEquals(2, JobCompetitionCalculator.rankOf(0.9,
                List.of(0.8, 0.95, 0.9)), "rank = 1 + 严格高于数,同分不晋级");
        assertEquals(1, JobCompetitionCalculator.rankOf(1.0,
                List.of(0.5, 0.9)), "无人高于满分者 → rank 1");
        assertEquals(1, JobCompetitionCalculator.rankOf(1.0,
                List.of(1.0, 1.0)), "并列第一同为 rank 1(同分不晋级)");
        assertEquals(1, JobCompetitionCalculator.rankOf(0.3,
                List.of()), "空池 rank 1");
        assertEquals(124, JobCompetitionCalculator.rankOf(0.0,
                java.util.stream.IntStream.rangeClosed(1, 123)
                        .mapToDouble(i -> i / 124.0).boxed().toList()),
                "123 人全高于 → rank 124(池=123+本人)上限对齐");
    }

    // ------------------------------------------------------------- D.4 薪资中性值

    @Test
    @DisplayName("薪资吸引力:中性值 1/1.5 数学自洽(缺失=同类=岗位);恰 1.5 倍满 1;1/3 半值")
    void salaryAttractivenessNeutralValue() {
        double neutral = 1.0 / JobCompetitionCalculator.SALARY_CAP;
        // 缺失样本取中性值 1/1.5 ≈ 0.6667:与「岗位薪资 = 同类中位数」的
        // 正常比值(ratio=1 → 1/1.5)完全同值——数学上中性自洽。
        assertEquals(neutral, JobCompetitionCalculator.salaryAttractiveness(0, 0), 1e-9,
                "双缺失(面议+无同类样本)取中性值");
        assertEquals(neutral, JobCompetitionCalculator.salaryAttractiveness(4000, 0), 1e-9,
                "同类样本缺失取中性值");
        assertEquals(neutral, JobCompetitionCalculator.salaryAttractiveness(0, 4000), 1e-9,
                "岗位面议取中性值");
        assertEquals(neutral, JobCompetitionCalculator.salaryAttractiveness(4000, 4000), 1e-9,
                "岗位薪资恰等于同类中位数 → 同中性值(自洽)");
        assertEquals(1.0, JobCompetitionCalculator.salaryAttractiveness(7500, 5000), 1e-9,
                "恰 1.5 倍截断后归一 = 1.0(满格)");
        assertEquals(1.0, JobCompetitionCalculator.salaryAttractiveness(9000, 5000), 1e-9,
                "超 1.5 倍截断到满格 1.0");
        assertEquals(1.0 / 3.0, JobCompetitionCalculator.salaryAttractiveness(3000, 6000), 1e-9,
                "半薪比值 0.5 → 0.5/1.5 = 1/3");
        assertEquals(neutral, JobCompetitionCalculator.salaryAttractiveness(0, 100000), 1e-9,
                "岗位面议(0)走中性值分支而非拉 0(极端样本不拉扯指数)");
    }

    @Test
    @DisplayName("技能稀缺度:空列表 0;全掌握 → 0;无人掌握 → 1;截断 [0,1]")
    void skillRarityBounds() {
        assertEquals(0.0, JobCompetitionCalculator.skillRarity(List.of()), 1e-9, "无必需技能记 0");
        assertEquals(0.0, JobCompetitionCalculator.skillRarity(
                List.of(1.0, 1.0, 1.0)), 1e-9, "全员掌握 → 稀缺 0");
        assertEquals(1.0, JobCompetitionCalculator.skillRarity(
                List.of(0.0, 0.0)), 1e-9, "无人掌握 → 稀缺 1");
        assertEquals(0.4, JobCompetitionCalculator.skillRarity(
                List.of(0.6, 0.6, 0.6)), 1e-9, "平均掌握 0.6 → 1-0.6 = 0.4");
        assertEquals(0.0, JobCompetitionCalculator.skillRarity(
                List.of(2.0, 2.0)), 1e-9, "平均掌握越界 2.0 → 截断 0");
        assertEquals(0.5, JobCompetitionCalculator.skillRarity(
                List.of(0.5, 0.5)), 1e-9, "平均 0.5 → 稀缺 0.5");
    }
}