package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.model.WorkMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v3.0 技能分拆解用例(P9 §3.3,公式以金标数值手推实证,防丢负号/丢括号,P9 §7):
 * skillScore = 45×(0.7×exact + 0.3×graph) − 5×(1 − required),下限 0;
 * graphCoverage = 0.75×(亲和度加权必需) + 0.25×(亲和度加权优先);
 * 无优先技能两口径都取必需值;graphConfidence 可 &gt; 1(解释用)。
 * 亲和度由用例注入(PPR 产物在引擎级用例实证,这里锁公式)。
 */
class GraphSkillScorerTest {

    // ------------------------------------------------------------ 数据工厂(与 GapPenaltyTest 同口径)

    private static Student student() {
        return new Student(1, 11, "202442330001", "测试甲",
                1L, "2024级", EducationLevel.BACHELOR, 2028, "测试画像", true);
    }

    private static Major major() {
        return new Major(1, "计算机科学与技术", "计算机类");
    }

    private static JobSkill js(long skillId, String name, RequirementType importance,
                                int minLevel, double weight) {
        return new JobSkill(1, skillId, name, importance, minLevel, BigDecimal.valueOf(weight));
    }

    private static JobMajor jm(long majorId, RequirementType type) {
        return new JobMajor(1, majorId, "计算机科学与技术", "计算机类", type);
    }

    private static Job job(long id, long categoryId, String city) {
        return new Job(id, "Java 后端开发实习生", categoryId, "星图科技", city,
                4000, 6000, EducationRequirement.BACHELOR, 2026, 2028,
                "岗位描述", "岗位职责", EmploymentType.INTERNSHIP, WorkMode.ONSITE,
                com.dgut.skillmatch.model.JobStatus.PUBLISHED, "SEED",
                LocalDateTime.of(2026, 12, 1, 9, 0));
    }

    private static CareerPreference fullPreference(long categoryId, String city) {
        return new CareerPreference(1, categoryId, city, 5000, 7000,
                EmploymentType.INTERNSHIP, RemotePreference.ONSITE, null);
    }

    /**
     * 混合岗位要求:必需 技能A(101,w3,m3)+ 技能B(102,w2,m5),优先 技能C(103,w1,m4)。
     * 学生掌握 技能B(102,L5,达标)与 技能C(103,L4,优先达标),技能A 未掌握。
     */
    private static JobRequirement mixedRequirement(long jobId) {
        List<JobSkill> skills = List.of(
                js(101, "技能A", RequirementType.REQUIRED, 3, 3.0),
                js(102, "技能B", RequirementType.REQUIRED, 5, 2.0),
                js(103, "技能C", RequirementType.PREFERRED, 4, 1.0));
        List<JobMajor> majors = List.of(jm(1, RequirementType.REQUIRED));
        return new JobRequirement(job(jobId, 1, "东莞"), "后端开发", skills, majors);
    }

    private static StudentProfile profileOfBC() {
        List<StudentSkill> skills = List.of(
                new StudentSkill(1, 102, 5, "证据"),
                new StudentSkill(1, 103, 4, "证据"));
        return new StudentProfile(student(), major(), skills,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
    }

    // ------------------------------------------------------------ 用例

    @Test
    @DisplayName("1 金标拆解(手推):0.55 精确 / 0.65 图谱 → 26.1 − 3 = 23.1")
    void goldenBreakdownHandDerived() {
        Map<Long, Double> affinity = Map.of(101L, 0.5, 102L, 1.0, 103L, 0.5);
        GraphSkillScorer.SkillBreakdown b = GraphSkillScorer.breakdown(
                profileOfBC(), mixedRequirement(1), affinity, 0.3);
        assertEquals(0.4, b.requiredCoverage(), 1e-9,
                "必需 = (3×0 + 2×min(5/5,1))/5 = 0.4(技能A 未掌握、技能B 达标)");
        assertEquals(1.0, b.preferredCoverage(), 1e-9,
                "优先 = 1×min(4/4,1)/1 = 1(技能C 优先达标)");
        assertEquals(0.55, b.exactCoverage(), 1e-9,
                "精确 = 0.75×0.4 + 0.25×1 = 0.55(与 v2.0 同式)");
        assertEquals(0.65, b.graphCoverage(), 1e-9,
                "图谱 = 0.75×(3×0.5+2×1)/5 + 0.25×(1×0.5)/1 = 0.75×0.7 + 0.25×0.5 = 0.65");
        assertEquals(23.1, b.skillScore(), 1e-9,
                "技能分 = 45×(0.7×0.55 + 0.3×0.65) − 5×(1−0.4) = 26.1 − 3 = 23.1");
        assertEquals(13.0 / 11.0, b.graphConfidence(), 1e-9,
                "graphConfidence = 0.65/max(0.55, 0.01) = 13/11 ≈ 1.182(可 > 1)");
        assertTrue(b.graphConfidence() > 1.0,
                "图谱口径高于精确口径 → 置信比超过 1(解释用,不封顶)");
    }

    @Test
    @DisplayName("2 图谱部分学分(G-09 口径):未掌握技能靠亲和度拿部分图谱分")
    void relatedSkillAffinityGivesPartialCredit() {
        Map<Long, Double> affinity = Map.of(101L, 0.5, 102L, 1.0, 103L, 0.5);
        GraphSkillScorer.SkillBreakdown b = GraphSkillScorer.breakdown(
                profileOfBC(), mixedRequirement(1), affinity, 0.3);
        assertTrue(b.graphCoverage() > b.exactCoverage(),
                "技能A 精确覆盖 0 但亲和度 0.5 → 图谱口径 0.65 > 精确 0.55(部分分)");
        assertEquals(45.0 * (0.7 * b.exactCoverage() + 0.3 * b.graphCoverage())
                        - 5.0 * (1.0 - b.requiredCoverage()),
                b.skillScore(), 1e-9,
                "对照式:45×(0.7×精确 + 0.3×图谱) − 缺口惩罚 = 26.1 − 3 = 23.1(与金标同值)");
    }

    @Test
    @DisplayName("3 缺口惩罚低于 v2.0(G-08 口径):23.1 &lt; v2.0 的 24.75")
    void gapPenaltyBelowV20Skill() {
        Map<Long, Double> affinity = Map.of(101L, 0.5, 102L, 1.0, 103L, 0.5);
        GraphSkillScorer.SkillBreakdown b = GraphSkillScorer.breakdown(
                profileOfBC(), mixedRequirement(1), affinity, 0.3);
        assertEquals(24.75, MatchEngine.skillScore(profileOfBC(), mixedRequirement(1)),
                1e-9, "v2.0 = 45×(0.75×0.4 + 0.25×1) = 24.75(前置自检)");
        assertTrue(b.skillScore() < 24.75 - 0.5,
                "v3.0 技能分(23.1)&lt; v2.0(24.75):固定缺口惩罚 5×(1−必需覆盖)");
    }

    @Test
    @DisplayName("4 全零口径:空画像 + 空亲和度 → 各覆盖 0,技能分下限 0")
    void emptyProfileAndAffinityScoreZero() {
        StudentProfile empty = new StudentProfile(student(), major(),
                List.of(), List.of(), List.of(), List.of(), null);
        GraphSkillScorer.SkillBreakdown b = GraphSkillScorer.breakdown(
                empty, mixedRequirement(1), Map.of(), 0.3);
        assertEquals(0.0, b.requiredCoverage(), 1e-9, "无技能 → 必需覆盖 0");
        assertEquals(0.0, b.preferredCoverage(), 1e-9, "无技能 → 优先覆盖 0");
        assertEquals(0.0, b.exactCoverage(), 1e-9);
        assertEquals(0.0, b.graphCoverage(), 1e-9, "空亲和度 → 图谱覆盖 0(键缺省计 0)");
        assertEquals(0.0, b.graphConfidence(), 1e-9, "graphConfidence = 0/max(0, 0.01) = 0");
        assertEquals(0.0, b.skillScore(), 1e-9, "max(0, 0 − 5) → 下限 0,不为负");
    }

    @Test
    @DisplayName("5 图谱权重 0 → 回纯精确口径 − 缺口惩罚(45×1 − 3 = 42)")
    void graphWeightZeroUsesExactOnly() {
        Map<Long, Double> affinity = Map.of(101L, 0.5, 102L, 1.0, 103L, 0.5);
        GraphSkillScorer.SkillBreakdown b = GraphSkillScorer.breakdown(
                profileOfBC(), mixedRequirement(1), affinity, 0.0);
        assertEquals(45.0 * b.exactCoverage() - 5.0 * (1.0 - b.requiredCoverage()),
                b.skillScore(), 1e-9, "0 权重 = 精确口径 − 惩罚(45×0.55 − 3 = 21.75)");
        assertEquals(21.75, b.skillScore(), 1e-9, "金标:45×0.55 − 3 = 21.75");
    }

    @Test
    @DisplayName("6 亲和度缺键计 0;无优先技能两口径取必需值(图谱覆盖 = 必需亲和度)")
    void missingAffinityKeyZeroAndNoPreferredUsesRequired() {
        // 必需 单技能(104,w2,m3)且学生达标(L3)、无优先技能;
        // 亲和度只给了别的技能 → 104 缺键 → 图谱覆盖 0
        List<JobSkill> requiredOnly = List.of(
                js(104, "技能D", RequirementType.REQUIRED, 3, 2.0));
        JobRequirement requirement = new JobRequirement(job(2, 1, "东莞"),
                "后端开发", requiredOnly, List.of(jm(1, RequirementType.REQUIRED)));
        List<StudentSkill> skills = List.of(new StudentSkill(1, 104, 3, "证据"));
        StudentProfile profile = new StudentProfile(student(), major(), skills,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));

        GraphSkillScorer.SkillBreakdown withOther = GraphSkillScorer.breakdown(
                profile, requirement, Map.of(101L, 1.0), 0.3);
        assertEquals(1.0, withOther.requiredCoverage(), 1e-9, "达标 → 必需覆盖 1(前置自检)");
        assertEquals(0.0, withOther.graphCoverage(), 1e-9,
                "无优先技能 → 图谱覆盖 = 必需口径 = (2×0)/2 = 0(104 缺键计 0)");
        assertEquals(31.5, withOther.skillScore(), 1e-9,
                "技能分 = 45×(0.7×(0.75×1 + 0.25×1) + 0.3×0) = 45×0.7 = 31.5(惩罚 0)");
        assertEquals(0.0, withOther.graphConfidence(), 1e-9, "图谱覆盖 0 → 置信比 0");

        GraphSkillScorer.SkillBreakdown withSelf = GraphSkillScorer.breakdown(
                profile, requirement, Map.of(104L, 1.0), 0.3);
        assertEquals(1.0, withSelf.graphCoverage(), 1e-9,
                "亲和度补上 104 → 图谱覆盖 = 必需口径 = 1");
        assertEquals(45.0, withSelf.skillScore(), 1e-9, "全覆盖 + 满亲和 → 45 满分");
    }
}