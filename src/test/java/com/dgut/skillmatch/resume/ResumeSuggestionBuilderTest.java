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
 * P8-D §2.9 简历建议:3-5 条正向措辞建议 + 缺失关键词(必需优先、按权重降序)
 * + 本地模板改写示例(脱敏原句 + 基于本人证据的提示)。
 */
class ResumeSuggestionBuilderTest {

    private static JobSkill req(long skillId, String name, double weight) {
        return new JobSkill(1, skillId, name, RequirementType.REQUIRED,
                3, BigDecimal.valueOf(weight));
    }

    private static JobSkill pref(long skillId, String name, double weight) {
        return new JobSkill(1, skillId, name, RequirementType.PREFERRED,
                2, BigDecimal.valueOf(weight));
    }

    private static ResumeDocument doc(Set<ResumeSection> sections, List<String> projects,
                                      Set<Long> skillIds) {
        return new ResumeDocument(sections, projects, List.of(), List.of(),
                500, false, skillIds, List.of());
    }

    private static final Set<ResumeSection> ALL_SECTIONS = Set.of(
            ResumeSection.EDUCATION, ResumeSection.PROJECT, ResumeSection.INTERNSHIP,
            ResumeSection.SKILLS, ResumeSection.CERTIFICATE, ResumeSection.SUMMARY);

    /** 缺失关键词:必需先于优先、各按权重降序、去重封顶 8 个。 */
    @Test
    void missingKeywordsOrderAndCap() {
        List<JobSkill> required = List.of(
                req(24, "MySQL", 2.0), req(1, "Java", 3.0), req(9, "Spring Boot", 2.0));
        List<JobSkill> preferred = List.of(
                pref(16, "RabbitMQ", 1.0), pref(55, "Git", 1.0));
        // 简历只掌握 Java(id 1):必需缺 MySQL/Spring Boot,优先缺 RabbitMQ/Git。
        ResumeDocument d = doc(ALL_SECTIONS, List.of(), Set.of(1L));

        List<String> missing = ResumeSuggestionBuilder.build(d,
                new ResumeScorer.Score(1, 1, 1, 1, 1, 1, 0.33, 0, 100),
                required, preferred).missingKeywords();

        assertEquals(List.of("MySQL", "Spring Boot", "RabbitMQ", "Git"), missing,
                "必需(权重降序、同权重稳定)在先,优先后");

        List<String> noMissing = ResumeSuggestionBuilder.build(d,
                new ResumeScorer.Score(1, 1, 1, 1, 1, 1, 1, 1, 100),
                List.of(req(1, "Java", 3)), List.of()).missingKeywords();
        assertTrue(noMissing.isEmpty(), "全覆盖时缺失关键词为空");
    }

    /** 建议 3-5 条:无缺失 3 条,有缺失追加第 4 条;取分数最低的三个维度。 */
    @Test
    void suggestionCountAndLowestDimensions() {
        List<JobSkill> none = List.of();
        // 六维:证据 0.1 < 表达 0.2 < 格式 0.3 < 其余 1.0 → 建议取前三个维度。
        ResumeScorer.Score score = new ResumeScorer.Score(1, 1, 0.1, 0.2, 0.3, 1,
                1, 1, 90);
        ResumeDocument d = doc(ALL_SECTIONS, List.of(), Set.of(1L, 24L, 55L));

        ResumeSuggestionBuilder.Advice advice = ResumeSuggestionBuilder.build(
                d, score, none, none);
        assertEquals(3, advice.suggestions().size(), "无缺失关键词 → 恰好 3 条");
        String joined = String.join(";", advice.suggestions());
        assertTrue(joined.contains("证据质量"), "最低维度一:证据质量");
        assertTrue(joined.contains("表达质量"), "最低维度二:表达质量");
        assertTrue(joined.contains("格式"), "最低维度三:格式");
        assertFalse(joined.contains("关键词覆盖"), "非最低维度不出建议");
        assertFalse(joined.contains("岗位契合"), "非最低维度不出建议");
        assertTrue(advice.missingKeywords().isEmpty(), "无岗位技能要求 → 无缺失");

        // 有缺失关键词 → 追加一条,共 4 条(≤5)。
        ResumeSuggestionBuilder.Advice withMissing = ResumeSuggestionBuilder.build(
                d, new ResumeScorer.Score(1, 1, 1, 1, 1, 1, 1, 1, 100),
                List.of(req(16, "RabbitMQ", 2)), List.of());
        assertEquals(4, withMissing.suggestions().size(), "有缺失 → 3 条维度建议 + 1 条补齐建议");
        assertTrue(withMissing.suggestions().get(3).contains("简历中未识别"));
        assertTrue(withMissing.suggestions().get(3).contains("RabbitMQ"));
    }

    /** 全维并列 1.0:稳定排序取前三个(section/keyword/evidence 固定顺序)。 */
    @Test
    void tiedDimensionsStableOrder() {
        ResumeDocument d = doc(ALL_SECTIONS, List.of(), Set.of(1L, 24L, 55L));
        ResumeSuggestionBuilder.Advice advice = ResumeSuggestionBuilder.build(
                d, new ResumeScorer.Score(1, 1, 1, 1, 1, 1, 1, 1, 100),
                List.of(req(1, "Java", 3)), List.of(pref(24, "MySQL", 2)));

        assertEquals(3, advice.suggestions().size());
        String joined = String.join(";", advice.suggestions());
        assertTrue(joined.contains("结构完整度"), "并列时固定顺序第一:结构");
        assertTrue(joined.contains("关键词覆盖"), "并列时固定顺序第二:关键词");
        assertTrue(joined.contains("证据质量"), "并列时固定顺序第三:证据");
    }

    /** 改写示例:缺数字的项目段落为原句,只提示补充可核实的证据。 */
    @Test
    void rewritePairFromProjectWithoutNumber() {
        ResumeDocument d = doc(ALL_SECTIONS,
                List.of("负责后端接口开发"), Set.of(1L));
        ResumeSuggestionBuilder.Advice advice = ResumeSuggestionBuilder.build(
                d, new ResumeScorer.Score(1, 1, 1, 1, 1, 1, 1, 1, 100),
                List.of(), List.of());

        assertEquals("负责后端接口开发", advice.rewriteOriginal(), "原句为缺数字的项目段落");
        assertFalse(advice.rewriteExample().contains("Spring Boot"));
        assertFalse(advice.rewriteExample().contains("800ms"));
        assertTrue(advice.rewriteExample().contains("如何验收"));
    }

    @Test
    void quantifiedProjectGetsReviewPromptNotInventedQuotation() {
        ResumeDocument d = doc(ALL_SECTIONS, List.of("整理了 12 份检验记录"), Set.of());
        var advice = ResumeSuggestionBuilder.build(d, new ResumeScorer.Score(1,1,1,1,1,1,1,1,100), List.of(), List.of());
        assertEquals("", advice.rewriteOriginal());
        assertTrue(advice.rewriteExample().contains("已有数字"));
    }

    @Test
    void noProjectGetsAnInvitationNotAnInventedQuotation() {
        ResumeDocument d = doc(ALL_SECTIONS, List.of(), Set.of());
        var advice = ResumeSuggestionBuilder.build(d, new ResumeScorer.Score(1,1,1,1,1,1,1,1,100), List.of(), List.of());
        assertEquals("", advice.rewriteOriginal());
        assertTrue(advice.rewriteExample().contains("未识别到项目段落"));
    }

    /** 原句取第一句(句号前),超 40 字截断加省略号。 */
    @Test
    void rewriteOriginalTruncated() {
        String longProject = "负责".repeat(21);
        assertTrue(longProject.length() > 40);
        ResumeDocument d = doc(ALL_SECTIONS, List.of(longProject), Set.of(1L));
        ResumeSuggestionBuilder.Advice advice = ResumeSuggestionBuilder.build(
                d, new ResumeScorer.Score(1, 1, 1, 1, 1, 1, 1, 1, 100),
                List.of(), List.of());

        assertEquals(42, advice.rewriteOriginal().length(), "40 字 + 省略号两字符");
        assertTrue(advice.rewriteOriginal().endsWith("……"));
    }

    @Test
    @SuppressWarnings("deprecation")
    void olderCallersGetTheSameGuidanceAndExcerptsPreserveSupplementaryCharacters() {
        String prefix = "工".repeat(39) + "𠮷";
        var d = doc(ALL_SECTIONS, List.of(prefix + "后续"), Set.of());
        var score = new ResumeScorer.Score(1,1,1,1,1,1,1,1,100);
        var current = ResumeSuggestionBuilder.build(d, score, List.of(), List.of());
        assertEquals(prefix + "……", current.rewriteOriginal());
        assertEquals(current, ResumeSuggestionBuilder.build(d, score, List.of(), List.of(), "PLC"));
    }

    /** 全部建议措辞为正向「提升空间」式:不含负向评价词。 */
    @Test
    void suggestionsAlwaysPositive() {
        ResumeScorer.Score low = new ResumeScorer.Score(0, 0, 0, 0, 0.4, 0, 0, 0, 4);
        ResumeDocument d = doc(Set.of(), List.of(), Set.of());
        ResumeSuggestionBuilder.Advice advice = ResumeSuggestionBuilder.build(
                d, low, List.of(req(24, "MySQL", 2)), List.of());

        assertEquals(4, advice.suggestions().size());
        for (String suggestion : advice.suggestions()) {
            assertFalse(suggestion.contains("太差"), "禁用负向词:太差");
            assertFalse(suggestion.contains("不合格"), "禁用负向词:不合格");
            assertFalse(suggestion.contains("落后"), "禁用负向词:落后");
            assertFalse(suggestion.contains("糟糕"), "禁用负向词:糟糕");
        }
    }
}