package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.recommendation.ActionGuidance;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementAudit.Check;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static com.dgut.skillmatch.recommendation.RequirementAudit.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class SelectedJobGuidanceTest {
    private static final Check OPEN = new Check("不限", UNLISTED);
    private static final Skill REDIS = new Skill(1, "Redis", 4, 1, BigDecimal.valueOf(3));
    private static final Skill JAVA = new Skill(4, "Java", 3, 3, BigDecimal.valueOf(2));
    private static final Skill GIT = new Skill(5, "Git", 2, 3, BigDecimal.valueOf(2));
    private static final Skill SQL = new Skill(6, "SQL", 2, null, BigDecimal.ONE);

    private static RequirementAudit audit(Skill... skills) {
        return new RequirementAudit("Q1", 10, OPEN, OPEN, OPEN, List.of(skills));
    }

    private static String summary(RequirementAudit audit) {
        String text = SelectedJobGuidance.summary(audit);
        assertTrue(text.startsWith("本轮生成时："));
        assertTrue(text.endsWith(ActionGuidance.plan(audit).next()));
        for (var word : List.of("E1", "Q1", "3.0", "录用", "排名", "总分", "原文链接")) {
            assertFalse(text.contains(word));
        }
        return text;
    }

    @Test
    void conflictsComeBeforeOtherChecksOrAnySkillAdvice() {
        String text = summary(new RequirementAudit("Q1", 10, new Check("本科", CONFLICT),
                new Check("2028", CONFLICT), new Check("其他专业", VERIFY), List.of(REDIS, JAVA)));
        assertTrue(text.contains("学历、毕业年份"));
        assertTrue(text.contains("例外"));
        assertFalse(text.contains("专业"));
        assertFalse(text.contains("Redis"));
        assertFalse(text.contains("Java"));
    }

    @Test
    void unresolvedMajorDoesNotPublishAnUnboundedListOrMakeARejection() {
        String text = summary(new RequirementAudit("Q1", 10, OPEN, new Check("年份", VERIFY),
                new Check("离散专业".repeat(2000), VERIFY), List.of(REDIS)));
        assertTrue(text.contains("毕业年份、专业"));
        assertTrue(text.contains("不等于不符合"));
        assertTrue(text.contains("相近专业"));
        assertFalse(text.contains("离散专业"));
        assertTrue(text.length() < 120);
    }

    @Test
    void noListedSkillsIsNotNoThreshold() {
        String text = summary(audit());
        assertTrue(text.contains("不代表没有门槛"));
        assertTrue(text.contains("日常任务"));
    }

    @Test
    void unknownComesBeforeHigherWeightGapAndOnlyOneMetSkillIsNamed() {
        String text = summary(audit(GIT, REDIS, JAVA, SQL));
        assertTrue(text.contains("Java 自评已达到"));
        assertTrue(text.contains("SQL 未填自评，不代表不会"));
        assertFalse(text.contains("Git"));
        assertFalse(text.contains("Redis"));
        assertFalse(text.contains("练习建议"));
        assertFalse(summary(audit(SQL)).contains("已达到"));
    }

    @Test
    void practiceUsesOneAttainableStepNotTheFinalTargetOrAnEmployerClaim() {
        String text = summary(audit(REDIS, JAVA));
        assertTrue(text.contains("Redis 自评低于"));
        assertTrue(text.contains("练习建议（非招聘要求）"));
        assertTrue(text.contains("跟着做"));
        assertTrue(text.contains("缓存"));
        assertFalse(text.contains("排查异常"));
    }

    @Test
    void sameJobNewSelfRatingChangesTheActionNotTheHistoricalAdvice() {
        var old = audit(SQL);
        var updated = audit(new Skill(SQL.id(), SQL.name(), SQL.target(), 2, SQL.weight()));
        String before = summary(old);
        String after = summary(updated);
        assertTrue(before.contains("未填自评"));
        assertTrue(after.contains("作品"));
        assertTrue(after.contains("SQL"));
        assertFalse(after.contains("练习"));
        assertEquals(before, summary(old));
    }
}
