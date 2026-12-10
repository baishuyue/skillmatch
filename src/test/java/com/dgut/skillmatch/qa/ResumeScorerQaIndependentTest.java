package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.SkillStatus;
import com.dgut.skillmatch.resume.ResumeDocument;
import com.dgut.skillmatch.resume.ResumeParser;
import com.dgut.skillmatch.resume.ResumeScorer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D QA 对抗验收(§2.4-§2.8 六维评分):独立复算。
 *
 * <p>开发测试断言过精确值,但其简历样本与本类不同。本类自造一份结构完全可控
 * 的简历(段落齐/关键词命中数/动作动词句数/长度均可控),按设计文档公式
 * 独立手算六维,断言 ResumeScorer 输出逐维相等。公式全部在测试内
 * 独立书写(不调用被测类的任何计算工具)。
 */
class ResumeScorerQaIndependentTest {

    // QA 自造技能字典:Spring Boot=101 / MySQL=102 / RabbitMQ=103 / Redis=104。
    private static final List<Skill> DICT = List.of(
            new Skill(101L, "Spring Boot", null, null, SkillStatus.ACTIVE),
            new Skill(102L, "MySQL", null, null, SkillStatus.ACTIVE),
            new Skill(103L, "RabbitMQ", null, null, SkillStatus.ACTIVE),
            new Skill(104L, "Redis", null, null, SkillStatus.ACTIVE));

    private static List<JobSkill> required() {
        return List.of(
                js(101L, "Spring Boot", 2.0),
                js(102L, "MySQL", 3.0),
                js(103L, "RabbitMQ", 1.0));
    }

    private static List<JobSkill> preferred() {
        return List.of(js(104L, "Redis", 1.5));
    }

    private static JobSkill js(long skillId, String name, double weight) {
        return new JobSkill(1L, skillId, name, RequirementType.REQUIRED, 3,
                BigDecimal.valueOf(weight));
    }

    // QA 独立简历样本(与开发样本不同):六段齐、项目 2 条(1 条完整)、
    // 实习段 1 条(「无」)、技能段命中最少 Redis、单行教育、长填充可裁剪。
    private static final String QA_RESUME = String.join("\n",
            "教育经历",
            "2022.09-2026.06 东莞理工学院 软件工程 本科",
            "项目经历",
            "智能问答系统:搭建检索服务,使用 Spring Boot 与 MySQL,命中率提升到 78%",
            "图书借阅小程序:参与前端页面编写",
            "实习经历",
            "无",
            "专业技能",
            "Python、MySQL、消息中间件",
            "证书荣誉",
            "软考中级",
            "自我评价",
            "踏实肯干,负责细心");

    @Test
    @DisplayName("六维独立复算:QA 样本手算逐维相等(sc/kc/ev/ex/fmt/fit 与总分)")
    void sixDimensionIndependentRecompute() {
        ResumeDocument doc = ResumeParser.parse(QA_RESUME, DICT);
        double matchTotal = 83.2;
        ResumeScorer.Score score = ResumeScorer.score(doc, required(), preferred(), matchTotal);

        // ---- 中间事实断言(结构可控的输入基础) ----
        assertEquals(6, doc.sections().size(), "六段标题全部识别");
        assertEquals(2, doc.projectParagraphs().size(), "项目条目按行计 2 条");
        assertEquals(1, doc.internshipParagraphs().size(), "实习条目 1 条(「无」行)");
        assertEquals(7, doc.sentences().size(), "句子数:标题行不计,正文 7 行各 1 句");
        long actionSentences = doc.sentences().stream()
                .filter(s -> ResumeScorer.hasAction(s)).count();
        assertEquals(2, actionSentences, "动作动词句:「搭建」「编写」两句");
        long completeProjects = doc.projectParagraphs().stream()
                .filter(ResumeScorer::isCompleteEntry).count();
        assertEquals(1, completeProjects, "完整项目 = 动作+数字+结果的第一条");
        long withResultInternships = doc.internshipParagraphs().stream()
                .filter(ResumeScorer::hasResult).count();
        assertEquals(0, withResultInternships, "「无」行无结果词");
        long rawLen = QA_RESUME.chars().filter(c -> !Character.isWhitespace(c)).count();
        assertTrue(rawLen < 300, "QA 样本长度 <300(格式走 0.4 档)");

        // ---- QA 手算(公式按设计文档,独立书写) ----
        // 结构:6/6 = 1.0
        double expectSc = 6.0 / 6.0;
        // 关键词:必需 3/3 命中、优先 0/1 → 0.7×1 + 0.3×0 = 0.7
        double expectKc = 0.7 * (3.0 / 3.0) + 0.3 * (0.0 / 1.0);
        // 证据:0.6×(完整 1/项目 2) + 0.4×(0/实习 1) = 0.3
        double expectEv = 0.6 * (1.0 / 2.0) + 0.4 * (0.0 / 1.0);
        // 表达:动作句 2/7;句长按句子实际字符数独立均值
        double avgLen = doc.sentences().stream().mapToInt(String::length).average().orElse(0);
        double expectEx = 0.5 * (2.0 / 7.0)
                + 0.5 * clamp01(1.0 - Math.abs(avgLen - 25.0) / 25.0);
        // 格式:长度 <300 → 0.4 + 分段加分 0.2(六段 ≥2)= 0.6
        double expectFmt = clamp01(0.4 + 0.2);
        // 契合:83.2/100 = 0.832
        double expectFit = 83.2 / 100.0;
        double expectTotal = round1(20 * expectSc + 25 * expectKc + 20 * expectEv
                + 15 * expectEx + 10 * expectFmt + 10 * expectFit);

        // 实现 Score 输出六维均保留 2 位小数(round2),独立期望同规格比较。
        assertEquals(round2(expectSc), score.sectionCompleteness(), 1e-9, "结构完整 = 6/6");
        assertEquals(round2(expectKc), score.keywordCoverage(), 1e-9,
                "关键词 = 0.7×3/3 + 0.3×0/1 = 0.70");
        assertEquals(1.0, score.requiredHit(), 1e-9, "必需命中率 3/3");
        assertEquals(0.0, score.preferredHit(), 1e-9, "优先命中率 0/1(Redis 未出现)");
        assertEquals(round2(expectEv), score.evidenceQuality(), 1e-9,
                "证据 = 0.6×1/2 + 0.4×0/1 = 0.30");
        assertEquals(round2(expectEx), score.expressionQuality(), 1e-9,
                "表达 = 0.5×动作比 + 0.5×句长分(round2)");
        assertEquals(round2(expectFmt), score.formatScore(), 1e-9,
                "格式 = 0.4 + 0.2(分段加分)= 0.60");
        assertEquals(round2(expectFit), score.jobFit(), 1e-9, "契合 = 83.2/100 = 0.83");
        assertEquals(expectTotal, score.total(), 0.06, "总分 = 六维加权和(round1 容差)");
        assertTrue(score.total() >= 0 && score.total() <= 100, "总分 ∈[0,100]");
    }

    @Test
    @DisplayName("关键词覆盖边界:双空→0;必需空对称取优先;优先空取必需;全命中→25 分口径")
    void keywordCoverageEmptySidesAndFullHit() {
        ResumeDocument doc = ResumeParser.parse(QA_RESUME, DICT);

        // 必需与优先皆空:0(除零防护)。
        ResumeScorer.Score both = ResumeScorer.score(doc, List.of(), List.of(), 0);
        assertEquals(0.0, both.keywordCoverage(), 1e-9, "双空关键词覆盖为 0");

        // 优先空:优先命中取必需值(对齐 MatchEngine 口径)→ kc = 3/3 = 1.0。
        ResumeScorer.Score noPreferred = ResumeScorer.score(doc, required(), List.of(), 0);
        assertEquals(1.0, noPreferred.requiredHit(), 1e-9, "必需命中 3/3");
        assertEquals(1.0, noPreferred.preferredHit(), 1e-9, "优先空取必需值");
        assertEquals(1.0, noPreferred.keywordCoverage(), 1e-9, "0.7×1 + 0.3×1 全命中口径");

        // 必需空而优先非空:对称处理,必需命中取优先值(Redis 未命中 → 0)。
        ResumeDocument noRedis = ResumeParser.parse(
                "专业技能\nJava、Docker、Postman", DICT);
        ResumeScorer.Score noRequired = ResumeScorer.score(
                noRedis, List.of(), preferred(), 0);
        assertEquals(0.0, noRequired.requiredHit(), 1e-9, "必需空对称取优先(未命中→0)");
        assertEquals(0.0, noRequired.preferredHit(), 1e-9, "优先 0/1");
        assertEquals(0.0, noRequired.keywordCoverage(), 1e-9, "0.7×0 + 0.3×0");

        // 必需空而优先命中(Redis 在文本中出现)→ 0.7×1 + 0.3×1 = 1.0。
        ResumeDocument withRedis = ResumeParser.parse(
                "专业技能\n熟练使用 Redis 缓存", DICT);
        ResumeScorer.Score preferredHitOnly = ResumeScorer.score(
                withRedis, List.of(), preferred(), 0);
        assertEquals(1.0, preferredHitOnly.requiredHit(), 1e-9, "必需空取优先命中值 1");
        assertEquals(1.0, preferredHitOnly.keywordCoverage(), 1e-9, "0.7×1 + 0.3×1");
    }

    @Test
    @DisplayName("空简历六维边界:全维 0 分(除格式 0.4 基准);单句简历手算")
    void emptyAndSingleLineResume() {
        ResumeDocument empty = ResumeParser.parse("", DICT);
        ResumeScorer.Score score = ResumeScorer.score(empty, required(), preferred(), 0);
        assertEquals(0.0, score.sectionCompleteness(), 1e-9, "空简历结构 0");
        assertEquals(0.0, score.keywordCoverage(), 1e-9, "空简历关键词 0");
        assertEquals(0.0, score.evidenceQuality(), 1e-9, "空简历证据 0(分母至少 1)");
        assertEquals(0.0, score.expressionQuality(), 1e-9, "空简历表达 0(无句)");
        assertEquals(0.4, score.formatScore(), 1e-9, "空简历格式 0.4 档(<300 且无分点)");
        assertEquals(0.0, score.jobFit(), 1e-9);
        assertEquals(4.0, score.total(), 0.06, "空简历总分 = 10×0.4(仅格式基准)");

        // 单句简历「会写代码」:1 句、无标题无段落。
        String single = "会写代码";
        ResumeDocument doc = ResumeParser.parse(single, DICT);
        assertEquals(1, doc.sentences().size());
        ResumeScorer.Score one = ResumeScorer.score(doc, required(), preferred(), 0);
        // 手算:sc0 / kc0 / ev0 / ex = 0.5×动作比 0 + 0.5×句长分(1-21/25=0.16)= 0.08
        double expectEx = 0.5 * 0.0 + 0.5 * (1.0 - Math.abs(4.0 - 25.0) / 25.0);
        assertEquals(0.08, round2(expectEx), 1e-9, "QA 先自证手算:句长 4 → 0.5×0.16 = 0.08");
        assertEquals(round2(expectEx), one.expressionQuality(), 1e-9, "单句表达独立复算");
        assertEquals(0.0, one.sectionCompleteness(), 1e-9);
        assertEquals(0.4, one.formatScore(), 1e-9);
    }

    @Test
    @DisplayName("格式分字数边界:300/1500/2500(含)与 299/1501/2501(不含)六档手算")
    void formatScoreLengthBounds() {
        // 六标题行共 24 个非空白字符,填充行凑到目标字数。
        for (int[] bound : new int[][]{
                {299, 600}, {300, 1000}, {1500, 1000}, {1501, 900},
                {2500, 900}, {2501, 600}}) {
            int len = bound[0];
            double expectFmt = bound[1] / 1000.0;
            String text = padded(len);
            int actualLen = (int) text.chars()
                    .filter(c -> !Character.isWhitespace(c)).count();
            assertEquals(len, actualLen, "填充文本长度精确命中 " + len + " 字");
            ResumeDocument doc = ResumeParser.parse(text, DICT);
            assertEquals(6, doc.sections().size(), "六标题均识别");
            ResumeScorer.Score score = ResumeScorer.score(doc, required(), preferred(), 0);
            assertEquals(expectFmt, score.formatScore(), 1e-9,
                    len + " 字格式分 = " + expectFmt);
        }
    }

    @Test
    @DisplayName("极端 matchTotalScore 与上限截断:fit 截断 [0,1],总分截断 [0,100]")
    void fitClampAndTotalBounds() {
        ResumeDocument doc = ResumeParser.parse(QA_RESUME, DICT);
        ResumeScorer.Score negative = ResumeScorer.score(
                doc, required(), preferred(), -50);
        assertEquals(0.0, negative.jobFit(), 1e-9, "负匹配分截断 0");
        ResumeScorer.Score overflow = ResumeScorer.score(
                doc, required(), preferred(), 999);
        assertEquals(1.0, overflow.jobFit(), 1e-9, "超百匹配分截断 1");
        assertTrue(overflow.total() <= 100, "总分不越 100");
        assertTrue(negative.total() >= 0, "总分不越 0");

        for (double[] dims : List.of(
                new double[]{1, 1, 1, 1, 1, 1},
                new double[]{0, 0, 0, 0, 0, 0})) {
            double total = 20 * dims[0] + 25 * dims[1] + 20 * dims[2]
                    + 15 * dims[3] + 10 * dims[4] + 10 * dims[5];
            assertTrue(total >= 0 && total <= 100,
                    "六维上限与 20/25/20/15/10/10 权重和 = 100");
        }
    }

    // ------------------------------------------------------------ 助手

    /** 六标题 + 填充到 target 个非空白字符(填充行「好」×n)。 */
    private static String padded(int target) {
        String headings = "教育经历\n项目经历\n实习经历\n专业技能\n证书荣誉\n自我评价\n";
        int headingChars = (int) headings.chars()
                .filter(c -> !Character.isWhitespace(c)).count();
        assertTrue(target > headingChars, "目标长度须大于标题本身");
        return headings + "好".repeat(target - headingChars);
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    /** 与实现 round2 同规格(保留 2 位,HALF_UP):六维输出的精度口径。 */
    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}