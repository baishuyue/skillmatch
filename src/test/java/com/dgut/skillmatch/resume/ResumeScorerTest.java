package com.dgut.skillmatch.resume;

import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.JobSkill;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D §2.4-§2.8 六维打分:总分公式、各维公式精确值与边界
 * (空简历/超短简历/全命中/全未命中,总分区间 [0,100])。
 */
class ResumeScorerTest {

    private static JobSkill req(long skillId, String name, int minLevel, double weight) {
        return new JobSkill(1, skillId, name, RequirementType.REQUIRED,
                minLevel, BigDecimal.valueOf(weight));
    }

    private static JobSkill pref(long skillId, String name, int minLevel, double weight) {
        return new JobSkill(1, skillId, name, RequirementType.PREFERRED,
                minLevel, BigDecimal.valueOf(weight));
    }

    /** 直接构造文档(六维各公式单独断言用)。 */
    private static ResumeDocument doc(Set<ResumeSection> sections,
                                      List<String> projects, List<String> internships,
                                      List<String> sentences, int textLength, boolean bullets,
                                      Set<Long> skillIds) {
        return new ResumeDocument(sections, projects, internships, sentences,
                textLength, bullets, skillIds, List.of());
    }

    private static final Set<Long> NO_SKILL = Set.of();
    private static final Set<ResumeSection> NO_SECTION = Set.of();

    /** 空简历:各维 0(格式 0.4 兜底),总分 = 10×0.4 = 4。 */
    @Test
    void emptyResume() {
        ResumeDocument empty = doc(NO_SECTION, List.of(), List.of(), List.of(),
                0, false, NO_SKILL);
        ResumeScorer.Score s = ResumeScorer.score(empty,
                List.of(req(1, "Java", 3, 3.0)), List.of(pref(55, "Git", 2, 1.0)), 0);

        assertEquals(0, s.sectionCompleteness(), 1e-9);
        assertEquals(0, s.keywordCoverage(), 1e-9);
        assertEquals(0, s.evidenceQuality(), 1e-9);
        assertEquals(0, s.expressionQuality(), 1e-9);
        assertEquals(0.4, s.formatScore(), 1e-9);
        assertEquals(0, s.jobFit(), 1e-9);
        assertEquals(4.0, s.total(), 1e-9, "总分 = 10×格式分 0.4");
    }

    /** 全命中:关键词覆盖 1(必需 1、优先 1)。 */
    @Test
    void keywordFullCoverage() {
        ResumeDocument full = doc(NO_SECTION, List.of(), List.of(), List.of(),
                0, false, Set.of(1L, 24L, 55L));
        ResumeScorer.Score s = ResumeScorer.score(full,
                List.of(req(1, "Java", 3, 3.0), req(24, "MySQL", 3, 2.0)),
                List.of(pref(55, "Git", 2, 1.0)), 0);

        assertEquals(1.0, s.keywordCoverage(), 1e-9);
        assertEquals(1.0, s.requiredHit(), 1e-9);
        assertEquals(1.0, s.preferredHit(), 1e-9);
    }

    /** 部分命中:必需 1/2、优先 1/2 → kc = 0.7×0.5 + 0.3×0.5 = 0.5。 */
    @Test
    void keywordPartialCoverage() {
        ResumeDocument half = doc(NO_SECTION, List.of(), List.of(), List.of(),
                0, false, Set.of(1L, 55L));
        ResumeScorer.Score s = ResumeScorer.score(half,
                List.of(req(1, "Java", 3, 3.0), req(24, "MySQL", 3, 2.0)),
                List.of(pref(55, "Git", 2, 1.0), pref(49, "Linux", 3, 1.0)), 0);

        assertEquals(0.5, s.requiredHit(), 1e-9);
        assertEquals(0.5, s.preferredHit(), 1e-9);
        assertEquals(0.5, s.keywordCoverage(), 1e-9);
    }

    /** 全未命中:覆盖率 0(其余维度正常)。 */
    @Test
    void keywordNoHit() {
        ResumeDocument none = doc(NO_SECTION, List.of(), List.of(), List.of(),
                300, false, Set.of(9L));
        ResumeScorer.Score s = ResumeScorer.score(none,
                List.of(req(1, "Java", 3, 3.0)),
                List.of(pref(55, "Git", 2, 1.0)), 80);

        assertEquals(0.0, s.keywordCoverage(), 1e-9);
        assertEquals(0.0, s.requiredHit(), 1e-9);
        assertEquals(0.0, s.preferredHit(), 1e-9);
    }

    /** 口径对齐 MatchEngine.skillScore:优先空取必需值,必需空对称取优先值,双空为 0。 */
    @Test
    void emptyPreferredFallsBackToRequired() {
        ResumeDocument d = doc(NO_SECTION, List.of(), List.of(), List.of(),
                0, false, Set.of(1L));
        ResumeScorer.Score onlyOne = ResumeScorer.score(d,
                List.of(req(1, "Java", 3, 3.0), req(24, "MySQL", 3, 2.0)),
                List.of(), 0);
        assertEquals(0.5, onlyOne.requiredHit(), 1e-9);
        assertEquals(onlyOne.requiredHit(), onlyOne.preferredHit(), 1e-9,
                "优先空 → 优先命中取必需值");
        assertEquals(0.5, onlyOne.keywordCoverage(), 1e-9,
                "0.7×0.5 + 0.3×0.5 = 0.5(继承必需命中率)");

        ResumeDocument symDoc = doc(NO_SECTION, List.of(), List.of(), List.of(),
                0, false, Set.of(55L));
        ResumeScorer.Score sym = ResumeScorer.score(symDoc,
                List.of(), List.of(pref(55, "Git", 2, 1.0)), 0);
        assertEquals(1.0, sym.preferredHit(), 1e-9);
        assertEquals(1.0, sym.requiredHit(), 1e-9, "必需空 → 必需命中取优先值(对称)");

        ResumeScorer.Score bothEmpty = ResumeScorer.score(d, List.of(), List.of(), 0);
        assertEquals(0.0, bothEmpty.keywordCoverage(), 1e-9, "双空 → 0");
    }

    /** 证据质量:0.6×完整项目比 + 0.4×有结果实习比(分母至少 1)。 */
    @Test
    void evidenceQualityFormula() {
        ResumeDocument d = doc(NO_SECTION,
                List.of("实现订单模块,将处理时长降低 40%", "负责后端接口开发"),
                List.of("参与订单模块重构,单元测试覆盖率提升至 85%"),
                List.of(), 400, false, NO_SKILL);
        ResumeScorer.Score s = ResumeScorer.score(d, List.of(), List.of(), 0);

        assertEquals(0.7, s.evidenceQuality(), 1e-9,
                "0.6×(1/2) + 0.4×(1/1) = 0.7");
        assertTrue(ResumeScorer.isCompleteEntry("实现订单模块,将处理时长降低 40%"));
        assertFalse(ResumeScorer.isCompleteEntry("负责后端接口开发"), "有动作无数字不算完整");
    }

    /** 表达质量:0.5×动作句占比 + 0.5×句长得分(基准 25 字)。 */
    @Test
    void expressionQualityFormula() {
        ResumeDocument d = doc(NO_SECTION, List.of(), List.of(),
                List.of("实现接口开发"), 400, false, NO_SKILL);
        ResumeScorer.Score s = ResumeScorer.score(d, List.of(), List.of(), 0);
        assertEquals(0.62, s.expressionQuality(), 1e-9,
                "0.5×1 + 0.5×(1-19/25) = 0.62(6 字句全动作)");

        ResumeDocument passive = doc(NO_SECTION, List.of(), List.of(),
                List.of("负责日常事务处理工作"), 400, false, NO_SKILL);
        ResumeScorer.Score p = ResumeScorer.score(passive, List.of(), List.of(), 0);
        assertEquals(0.2, p.expressionQuality(), 1e-9,
                "无动作动词 → 0.5×(1-15/25) = 0.2(10 字句)");
    }

    /** 格式分边界:300-1500→1.0,1501-2500→0.7,其余 0.4;分点/分段 +0.2 封顶 1。 */
    @Test
    void formatScoreBoundaries() {
        assertEquals(1.0, formatOf(300, false, Set.of()), 1e-9);
        assertEquals(1.0, formatOf(1500, false, Set.of()), 1e-9);
        assertEquals(0.7, formatOf(1501, false, Set.of()), 1e-9);
        assertEquals(0.7, formatOf(2500, false, Set.of()), 1e-9);
        assertEquals(0.4, formatOf(2501, false, Set.of()), 1e-9);
        assertEquals(0.4, formatOf(299, false, Set.of()), 1e-9);
        assertEquals(0.6, formatOf(299, true, Set.of()), 1e-9, "分点加分 0.2");
        assertEquals(0.9, formatOf(2000, true, Set.of()), 1e-9, "0.7+0.2");
        assertEquals(1.0, formatOf(400, true, Set.of()), 1e-9, "加分封顶 1.0");
        assertEquals(1.0, formatOf(400, false,
                Set.of(ResumeSection.EDUCATION, ResumeSection.PROJECT)), 1e-9,
                "两个及以上段落也加分,封顶 1.0");
    }

    private static double formatOf(int len, boolean bullets, Set<ResumeSection> sections) {
        return ResumeScorer.score(doc(sections, List.of(), List.of(), List.of(),
                len, bullets, NO_SKILL), List.of(), List.of(), 0).formatScore();
    }

    /** 总分公式:六维加权和四舍五入到 0.1,范围 [0,100]。 */
    @Test
    void totalFormulaAndRange() {
        ResumeDocument good = doc(
                Set.of(ResumeSection.EDUCATION, ResumeSection.PROJECT,
                        ResumeSection.INTERNSHIP, ResumeSection.SKILLS,
                        ResumeSection.CERTIFICATE, ResumeSection.SUMMARY),
                List.of("实现订单模块,将处理时长降低 40%"),
                List.of("参与订单模块重构,单元测试覆盖率提升至 85%"),
                List.of("实现接口开发"), 500, false, NO_SKILL);
        ResumeScorer.Score s = ResumeScorer.score(good, List.of(), List.of(), 85);
        // sc=1, ev=1(1/1 与 1/1), ex=0.62, fmt=1, fit=0.85, kc=0(双空)
        assertEquals(20 + 20 + 15 * 0.62 + 10 + 8.5, s.total(), 1e-9,
                "= 67.8(0.62 表达质量下精确求和)");
        assertTrue(s.total() >= 0 && s.total() <= 100, "总分始终在 [0,100]");

        ResumeScorer.Score ceiling = ResumeScorer.score(
                doc(Set.of(ResumeSection.EDUCATION, ResumeSection.PROJECT,
                                ResumeSection.INTERNSHIP, ResumeSection.SKILLS,
                                ResumeSection.CERTIFICATE, ResumeSection.SUMMARY),
                        List.of("实现订单模块,将处理时长降低 40%"),
                        List.of("参与订单模块重构,单元测试覆盖率提升至 85%"),
                        List.of("实现接口开发"), 500, false, Set.of(1L)),
                List.of(req(1, "Java", 3, 3)), List.of(), 100);
        // sc=1, kc=1, ev=1, ex=0.62, fmt=1, fit=1(优先空继承必需命中)
        assertEquals(20 + 25 + 20 + 15 * 0.62 + 10 + 10, ceiling.total(), 1e-9,
                "= 94.3(全维满、表达质量 0.62)");
        assertTrue(ceiling.total() <= 100, "六维全满总分不超过 100");

        ResumeScorer.Score floor = ResumeScorer.score(
                doc(NO_SECTION, List.of(), List.of(), List.of(), 0, false, NO_SKILL),
                List.of(req(1, "Java", 3, 3)), List.of(pref(55, "Git", 2, 1)), 0);
        assertEquals(4.0, floor.total(), 1e-9, "空简历总分 4(仅格式兜底 0.4)");
    }

    /** 岗位契合 = 匹配总分/100,且受 [0,1] 截断。 */
    @Test
    void jobFitNormalized() {
        ResumeScorer.Score s = ResumeScorer.score(
                doc(NO_SECTION, List.of(), List.of(), List.of(), 300, false, NO_SKILL),
                List.of(), List.of(), 85);
        assertEquals(0.85, s.jobFit(), 1e-9);
        ResumeScorer.Score over = ResumeScorer.score(
                doc(NO_SECTION, List.of(), List.of(), List.of(), 300, false, NO_SKILL),
                List.of(), List.of(), 250);
        assertEquals(1.0, over.jobFit(), 1e-9, "0-1 截断");
    }
}