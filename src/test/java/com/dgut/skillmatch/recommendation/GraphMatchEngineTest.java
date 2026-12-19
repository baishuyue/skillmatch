package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.graph.LearningPathFinder;
import com.dgut.skillmatch.graph.RelationType;
import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.model.WorkMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v3.0 图谱引擎用例(P9 §3.3,公式以金标数值手推实证):
 * 技能分 = 45×(0.7×精确 + 0.3×图谱) − 5×(1−必需覆盖),五维 v2.0 口径不变,
 * 总分再减硬约束软扣分(核心必需未掌握 −2 / 学历未达 −5 / 毕业年份区间外 −3)。
 * 孤图(无边)上 PPR 收敛到 0.15×p → 亲和度 = 个人化比值,金标全程手推不依赖 PPR 代数。
 * 反事实注入引擎总分函数(重算口径),与 v2.1 共用一份分析器。
 */
class GraphMatchEngineTest {

    private static final double D = 0.85;
    private static final int MAX_ITER = 50;
    private static final double TOLERANCE = 1e-6;

    // ------------------------------------------------------------ 数据工厂(与 GapPenaltyTest 同口径)

    private static Student studentWith(EducationLevel edu, Integer year) {
        return new Student(1, 11, "202442330001", "测试甲",
                1L, "2024级", edu, year, "测试画像", true);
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

    private static Job jobOf(EducationRequirement edu, Integer gradMin, Integer gradMax) {
        return new Job(10, "Java 后端开发实习生", 1, "星图科技", "东莞",
                4000, 6000, edu, gradMin, gradMax,
                "岗位描述", "岗位职责", EmploymentType.INTERNSHIP, WorkMode.ONSITE,
                com.dgut.skillmatch.model.JobStatus.PUBLISHED, "SEED",
                LocalDateTime.of(2026, 12, 1, 9, 0));
    }

    private static CareerPreference fullPreference(long categoryId, String city) {
        return new CareerPreference(1, categoryId, city, 5000, 7000,
                EmploymentType.INTERNSHIP, RemotePreference.ONSITE, null);
    }

    /** 孤图:两技能无任何边(PPR 收敛 0.15×p,亲和度 = 个人化比值,金标可手推)。 */
    private static SkillGraph isolatedGraph() {
        return SkillGraph.builder()
                .addSkill(1001, "Java").addSkill(1002, "Spring Boot")
                .build();
    }

    /** 路径图:Java → Spring Boot → Redis 先修链 + 孤立技能 Vue/MySQL。 */
    private static SkillGraph pathGraph() {
        return SkillGraph.builder()
                .addSkill(1001, "Java").addSkill(1002, "Spring Boot")
                .addSkill(1003, "Redis").addSkill(1004, "Vue").addSkill(1005, "MySQL")
                .addEdge(1001, 1002, RelationType.PREREQUISITE, 1.0)
                .addEdge(1002, 1003, RelationType.PREREQUISITE, 1.0)
                .build();
    }

    /** 个人化用图:Java / Spring Boot(带别名 SpringBoot)/ Vue。 */
    private static SkillGraph personalizationGraph() {
        return SkillGraph.builder()
                .addSkill(1001, "Java").addSkill(1002, "Spring Boot").addSkill(1003, "Vue")
                .addAlias("SpringBoot", 1002)
                .build();
    }

    /** 基准岗位:必需 Java(3,m3,w3)+ Spring Boot(4,m4,w2),无优先技能。 */
    private static JobRequirement jobA() {
        List<JobSkill> required = List.of(
                js(1001, "Java", RequirementType.REQUIRED, 3, 3.0),
                js(1002, "Spring Boot", RequirementType.REQUIRED, 4, 2.0));
        return new JobRequirement(jobOf(EducationRequirement.BACHELOR, 2026, 2028),
                "后端开发", required, List.of(jm(1, RequirementType.REQUIRED)));
    }

    /** 学生 A:Java 5 级 + Spring Boot 3 级(均有佐证),意向完全匹配。 */
    private static StudentProfile profileA() {
        List<StudentSkill> skills = List.of(
                new StudentSkill(1, 1001, 5, "证据"),
                new StudentSkill(1, 1002, 3, "证据"));
        return new StudentProfile(studentWith(EducationLevel.BACHELOR, 2028), major(),
                skills, List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
    }

    /** 学生 B:Java 5 级 + Spring Boot 2 级(必需差半跳,反事实金标用)。 */
    private static StudentProfile profileB() {
        List<StudentSkill> skills = List.of(
                new StudentSkill(1, 1001, 5, "证据"),
                new StudentSkill(1, 1002, 2, "证据"));
        return new StudentProfile(studentWith(EducationLevel.BACHELOR, 2028), major(),
                skills, List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
    }

    private static GraphMatchEngine engineA() {
        return new GraphMatchEngine(isolatedGraph(), D, MAX_ITER, TOLERANCE,
                0.3, Map.of(), Map.of());
    }

    @Test
    void employerConditionTravelsWithStrengthAndGapWithoutAddingGraphNeighbors() {
        var job = jobA();
        var engine = new GraphMatchEngine(pathGraph(), D, MAX_ITER, TOLERANCE, 0.3, Map.of(), Map.of());
        for (var type : List.of(RequirementType.REQUIRED, RequirementType.PREFERRED)) {
            var requirement = new JobRequirement(job.job(), job.categoryName(), List.of(
                    js(1001, "Java", type, 4, 2.0), js(1003, "Redis", type, 3, 2.0)), job.majors());
            var result = engine.compute(0, 1, profileA(), requirement);
            var strengths = com.dgut.skillmatch.util.JsonUtils.readListOfMaps(result.strengthsJson());
            var gaps = com.dgut.skillmatch.util.JsonUtils.readListOfMaps(result.gapsJson());
            assertEquals(List.of("Java"), strengths.stream().map(m -> m.get("skill")).toList());
            assertEquals(List.of("Redis"), gaps.stream().map(m -> m.get("skill")).toList(),
                    "中间图谱节点 Spring Boot 不是这份岗位列出的条件");
            assertEquals(type.name(), strengths.getFirst().get("importance"), strengths.toString());
            assertEquals(type.name(), gaps.getFirst().get("importance"), gaps.toString());
            var classic = MatchEngine.compute(0, 1, profileA(), requirement);
            String words = com.dgut.skillmatch.util.JsonUtils.readMap(classic.explanationJson()).get("skill").toString();
            assertTrue(words.contains("Java(" + type.label() + "，现 5/目标 4)"), words);
            assertTrue(words.contains("Redis(" + type.label() + "，目标 3,自评未填)"), words);
            assertEquals(Boolean.FALSE, gaps.getFirst().get("selfRated"));
            assertEquals(Boolean.TRUE, strengths.getFirst().get("selfRated"));
        }
    }

    @Test
    void classicEvidenceUsesActualRatedLevelsNotMissingSentinels() {
        var job = jobA();
        var requirement = new JobRequirement(job.job(), job.categoryName(), List.of(
                js(1001, "已评", RequirementType.REQUIRED, 4, 1.0),
                js(1002, "无自评记录", RequirementType.PREFERRED, 3, 1.0),
                js(1003, "超出自评范围", RequirementType.PREFERRED, 3, 1.0),
                js(1004, "类别未记录", null, 3, 1.0)), job.majors());
        var original = profileA();
        var p = new StudentProfile(original.student(), original.major(), List.of(
                    new StudentSkill(1, 1001, 2, ""), new StudentSkill(1, 1003, 6, "")),
                List.of(), List.of(), List.of(), original.preference());
        for (var result : List.of(MatchEngine.computeV1(0, 1, p, requirement),
                MatchEngine.compute(0, 1, p, requirement), MatchEngine.computeV21(0, 1, p, requirement, 0))) {
            String words = com.dgut.skillmatch.util.JsonUtils.readMap(result.explanationJson()).get("skill").toString();
            assertTrue(words.contains("已评(必需，目标 4,现 2)"), words);
            assertTrue(words.contains("无自评记录(优先，目标 3,自评未填)"), words);
            assertTrue(words.contains("超出自评范围(优先，自评未填/目标 3)"), words);
            assertTrue(words.contains("类别未记录(未区分，目标 3,自评未填)"), words);
            assertFalse(words.contains("现 0"), words);
            assertFalse(words.contains("现 6"), words);
        }
    }

    // ------------------------------------------------------------ 金标:全量计算(手推)

    @Test
    @DisplayName("1 全量计算金标(手推):5 维 39.2/20/15/0/2.9,总分 77.1,置信 0.499,GOOD")
    void fullComputeGoldenHandDerived() {
        GraphMatchEngine engine = engineA();
        MatchResult r = engine.compute(0, 1, profileA(), jobA());
        assertEquals(39.2, r.skillScore().doubleValue(), 1e-9,
                "孤图亲和度 {1.0, 0.6}:45×(0.7×0.9 + 0.3×0.84) − 5×(1−0.9) = 39.69 − 0.5 = 39.19 → 39.2");
        assertEquals(20.0, r.preferenceScore().doubleValue(), 1e-9, "五维之意向(意向完全匹配)");
        assertEquals(15.0, r.backgroundScore().doubleValue(), 1e-9,
                "5 维之背景(专业必需命中 7 + 学历 5 + 毕业年份 3)");
        assertEquals(0.0, r.experienceScore().doubleValue(), 1e-9, "5 维之经历(无项目无实习)");
        assertEquals(2.9, r.potentialScore().doubleValue(), 1e-9,
                "5 维之潜力(广度 0.6 + 深度 2.25 → 2.85 → 2.9)");
        assertEquals(77.1, r.totalScore().doubleValue(), 1e-9,
                "总分 = round1(39.2 + 20 + 15 + 0 + 2.9 − 0)= 77.1(硬约束全达标不扣)");
        assertEquals(0.499, r.confidence().doubleValue(), 1e-9,
                "置信 = 0.35×0.64 + 0.25×0.3 + 0.20×1 + 0.20×0 = 0.499");
        assertEquals(MatchLevel.GOOD, r.matchLevel(), "77.1 → GOOD(≥ 70)");

        GraphSkillScorer.SkillBreakdown b = engine.breakdown(profileA(), jobA());
        assertEquals(0.9, b.exactCoverage(), 1e-9,
                "精确 = 0.75×((3×1 + 2×0.75)/5) + 0.25×0.9 = 0.9(无优先技能取必需值)");
        assertEquals(0.9, b.requiredCoverage(), 1e-9, "必需 = 4.5/5 = 0.9(前置自检)");
        assertEquals(0.84, b.graphCoverage(), 1e-9,
                "图谱 = (3×亲和度1.0 + 2×亲和度0.6)/5 = 0.84(4.2/5)");
        assertEquals(0.84 / 0.9, b.graphConfidence(), 1e-9, "graphConfidence = 0.84/0.9");
    }

    @Test
    @DisplayName("2 孤图亲和度金标:个人化 {0.6, 0.36} → 亲和度 {1.0, 0.6}(比值口径)")
    void affinityOnIsolatedGraphIsPersonalizationRatio() {
        Map<Long, Double> affinity = engineA().affinityOf(profileA());
        assertEquals(1.0, affinity.get(1001L), 1e-9,
                "孤图上 r = 0.15×p′ → max 归一后 Java(α 权重最大)→ 1.0");
        assertEquals(0.6, affinity.get(1002L), 1e-9,
                "Spring Boot = p′(1002)/p′(1001) = 0.36/0.6 = 0.6");
        assertEquals(2, affinity.size(), "图内技能全量为键(2 节点)");
    }

    @Test
    @DisplayName("3 个人化原始向量(纯 α):{1001: 0.6, 1002: 0.36},归一在 PPR 内做")
    void personalizationRawAlphaOnly() {
        Map<Long, Double> raw = engineA().personalization(profileA());
        assertEquals(0.6, raw.get(1001L), 1e-12, "0.6×5/5 = 0.6(Java 5 级)");
        assertEquals(0.36, raw.get(1002L), 1e-12, "0.6×3/5 = 0.36(Spring Boot 3 级)");
        assertEquals(2, raw.size(), "无项目无实习 → 只有 α 项;和 0.96 ≠ 1(归一在 PPR 内)");
    }

    // ------------------------------------------------------------ 硬约束(设计 §5.6)

    @Test
    @DisplayName("4 硬约束扣分叠加口径:核心未掌握 2(一次性)/ 学历未达 5 / 年份区间外 3")
    void hardPenaltyRules() {
        // 全达标 → 0
        assertEquals(0.0, GraphMatchEngine.hardPenalty(profileA(), jobA()), 1e-9,
                "核心技能已掌握、BACHELOR 达标、2028 ∈ [2026, 2028] → 不扣");
        // 核心必需技能未掌握 → 2(整岗位一次,不逐技能累加)
        List<StudentSkill> onlySpring = List.of(new StudentSkill(1, 1002, 3, "证据"));
        StudentProfile withoutJava = new StudentProfile(
                studentWith(EducationLevel.BACHELOR, 2028), major(), onlySpring,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        assertEquals(2.0, GraphMatchEngine.hardPenalty(withoutJava, jobA()), 1e-9,
                "Java(w3 ≥ 2.5)等级 0 → 核心缺口扣 2(Spring Boot w2 &lt; 2.5 非核心)");
        List<JobSkill> twoCore = List.of(
                js(1001, "Java", RequirementType.REQUIRED, 3, 3.0),
                js(1002, "Spring Boot", RequirementType.REQUIRED, 4, 2.6));
        JobRequirement coreBothJob = new JobRequirement(
                jobOf(EducationRequirement.BACHELOR, 2026, 2028),
                "后端开发", twoCore, List.of(jm(1, RequirementType.REQUIRED)));
        StudentProfile empty = new StudentProfile(
                studentWith(EducationLevel.BACHELOR, 2028), major(),
                List.of(), List.of(), List.of(), List.of(), null);
        assertEquals(2.0, GraphMatchEngine.hardPenalty(empty, coreBothJob), 1e-9,
                "两条核心都未掌握 → 仍扣 2 一次(anyMatch 口径,不累加成 4)");
        // 学历未达 → 5(岗位不限学历 ANY 不计)
        JobRequirement masterJob = new JobRequirement(
                jobOf(EducationRequirement.MASTER, 2026, 2028),
                "后端开发", List.of(js(1001, "Java", RequirementType.REQUIRED, 3, 3.0),
                js(1002, "Spring Boot", RequirementType.REQUIRED, 4, 2.0)),
                List.of(jm(1, RequirementType.REQUIRED)));
        assertEquals(5.0, GraphMatchEngine.hardPenalty(profileA(), masterJob), 1e-9,
                "本科对硕士岗位 → 5");
        List<StudentSkill> both = List.of(
                new StudentSkill(1, 1001, 5, "证据"),
                new StudentSkill(1, 1002, 3, "证据"));
        StudentProfile eduNull = new StudentProfile(
                studentWith(null, 2028), major(), both,
                List.of(), List.of(), List.of(), null);
        assertEquals(5.0, GraphMatchEngine.hardPenalty(eduNull, masterJob), 1e-9,
                "学历为空同样视为未达(核心已掌握,不叠加核心缺口 2)");
        JobRequirement anyJob = new JobRequirement(
                jobOf(EducationRequirement.ANY, 2026, 2028),
                "后端开发", List.of(js(1001, "Java", RequirementType.REQUIRED, 3, 3.0)),
                List.of(jm(1, RequirementType.REQUIRED)));
        assertEquals(0.0, GraphMatchEngine.hardPenalty(eduNull, anyJob), 1e-9,
                "岗位不限学历(ANY)→ 不扣");
        // 毕业年份区间外 → 3(任一侧未填不扣)
        StudentProfile year2029 = new StudentProfile(
                studentWith(EducationLevel.BACHELOR, 2029), major(), both,
                List.of(), List.of(), List.of(), null);
        assertEquals(3.0, GraphMatchEngine.hardPenalty(year2029, jobA()), 1e-9,
                "2029 &gt; max 2028 → 3(核心已掌握不叠加 2;背景维度另扣 3,两项独立)");
        StudentProfile year2025 = new StudentProfile(
                studentWith(EducationLevel.BACHELOR, 2025), major(), both,
                List.of(), List.of(), List.of(), null);
        assertEquals(3.0, GraphMatchEngine.hardPenalty(year2025, jobA()), 1e-9,
                "2025 &lt; min 2026 → 3");
        assertEquals(0.0, GraphMatchEngine.hardPenalty(new StudentProfile(
                studentWith(EducationLevel.BACHELOR, null), major(), both,
                List.of(), List.of(), List.of(), null), jobA()), 1e-9,
                "年份未填 → 不扣(任一侧空不判)");
        JobRequirement boundsNullJob = new JobRequirement(
                jobOf(EducationRequirement.BACHELOR, null, null),
                "后端开发", List.of(js(1001, "Java", RequirementType.REQUIRED, 3, 3.0)),
                List.of(jm(1, RequirementType.REQUIRED)));
        assertEquals(0.0, GraphMatchEngine.hardPenalty(profileA(), boundsNullJob), 1e-9,
                "岗位无年份要求 → 不扣");
        // 学历 + 年份同时不达 → 5 + 3 = 8(叠加)
        assertEquals(8.0, GraphMatchEngine.hardPenalty(year2029, masterJob), 1e-9,
                "硕士要求 + 年份区间外 → 5 + 3 = 8(叠加口径)");
    }

    @Test
    @DisplayName("5 学历未达差分:硕士岗位总分 67.1(77.1 − 10 = 背景 −5 + 硬扣 5)")
    void educationDifferentialMinusTen() {
        GraphMatchEngine engine = engineA();
        JobRequirement masterJob = new JobRequirement(
                jobOf(EducationRequirement.MASTER, 2026, 2028),
                "后端开发", List.of(js(1001, "Java", RequirementType.REQUIRED, 3, 3.0),
                js(1002, "Spring Boot", RequirementType.REQUIRED, 4, 2.0)),
                List.of(jm(1, RequirementType.REQUIRED)));
        MatchResult master = engine.compute(0, 1, profileA(), masterJob);
        assertEquals(10.0, master.backgroundScore().doubleValue(), 1e-9,
                "背景 = 7 + 0(学历分未达)+ 3 = 10");
        assertEquals(67.1, master.totalScore().doubleValue(), 1e-9,
                "总分 = round1(39.2 + 20 + 10 + 0 + 2.9 − 5) = 67.1");
        assertEquals(10.0, 77.1 - master.totalScore().doubleValue(), 1e-9,
                "对基准 77.1 差分 −10(学历维度 5 + 硬约束 5)");
    }

    @Test
    @DisplayName("6 毕业年份差分:2029 总分 71.1(77.1 − 6 = 背景维度 3 + 硬扣 3)")
    void graduationDifferentialMinusSix() {
        GraphMatchEngine engine = engineA();
        List<StudentSkill> skills = List.of(
                new StudentSkill(1, 1001, 5, "证据"),
                new StudentSkill(1, 1002, 3, "证据"));
        StudentProfile year2029 = new StudentProfile(
                studentWith(EducationLevel.BACHELOR, 2029), major(), skills,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        MatchResult r = engine.compute(0, 1, year2029, jobA());
        assertEquals(12.0, r.backgroundScore().doubleValue(), 1e-9,
                "背景 = 7 + 5 + 0(年份分未达)= 12");
        assertEquals(71.1, r.totalScore().doubleValue(), 1e-9,
                "总分 = round1(39.2 + 20 + 12 + 0 + 2.9 − 3) = 71.1");
        assertEquals(6.0, 77.1 - r.totalScore().doubleValue(), 1e-9,
                "对基准 77.1 差分 −6(背景维度 3 + 硬约束 3)");
    }

    @Test
    @DisplayName("7 核心必需未掌握(G-08):总分 44.0 / LOW(硬扣 2 + 固定缺口惩罚)")
    void coreGapDropsTotal() {
        GraphMatchEngine engine = engineA();
        JobRequirement coreJob = new JobRequirement(
                jobOf(EducationRequirement.BACHELOR, 2026, 2028),
                "后端开发", List.of(js(1001, "Java", RequirementType.REQUIRED, 3, 3.0),
                js(1002, "Spring Boot", RequirementType.REQUIRED, 5, 2.0)),
                List.of(jm(1, RequirementType.REQUIRED)));
        List<StudentSkill> onlySpring = List.of(new StudentSkill(1, 1002, 3, "证据"));
        StudentProfile withoutJava = new StudentProfile(
                studentWith(EducationLevel.BACHELOR, 2028), major(), onlySpring,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        MatchResult r = engine.compute(0, 1, withoutJava, coreJob);
        assertEquals(2.0, GraphMatchEngine.hardPenalty(withoutJava, coreJob), 1e-9,
                "Java 核心未掌握 → 硬扣 2(前置自检)");
        assertEquals(9.2, r.skillScore().doubleValue(), 1e-9,
                "必需覆盖 0.24(Java 0 + 2×0.6)/5 → 45×(0.7×0.24 + 0.3×0.4) − 5×0.76 = 12.96 − 3.8 = 9.16 → 9.2");
        assertEquals(1.8, r.potentialScore().doubleValue(), 1e-9,
                "潜力 = 广度 0.3 + 深度 1.5 = 1.8");
        assertEquals(44.0, r.totalScore().doubleValue(), 1e-9,
                "总分 = round1(9.2 + 20 + 15 + 0 + 1.8 − 2) = 44.0");
        assertEquals(MatchLevel.LOW, r.matchLevel(), "44.0 → LOW");
    }

    // ------------------------------------------------------------ 反事实(注入引擎总分,重算口径)

    @Test
    @DisplayName("8 反事实金标:Spring Boot 2→3 级,总分 72.0 → 77.1,delta = 5.1 &gt; 0(G-10 口径)")
    void counterfactualGoldenDelta() {
        GraphMatchEngine engine = engineA();
        assertEquals(72.0, engine.totalScoreOf(profileB(), jobA()), 1e-9,
                "基准 = round1(34.5 + 20 + 15 + 0 + 2.5) = 72.0(前置自检)");
        assertEquals(77.1, engine.totalScoreOf(profileA(), jobA()), 1e-9,
                "提升后 = 77.1(3 级覆盖 0.75 → 必需 0.9、亲和度 0.4 → 0.6)");
        List<CounterfactualAnalyzer.Item> items = CounterfactualAnalyzer.analyze(
                profileB(), jobA(), p -> engine.totalScoreOf(p, jobA()), 5);
        assertEquals(1, items.size(), "差距技能只有 Spring Boot(覆盖 0.5 &lt; 0.8)");
        CounterfactualAnalyzer.Item item = items.get(0);
        assertEquals("Spring Boot", item.skill(), "差距技能名(岗位要求口径)");
        assertEquals(2, item.fromLevel(), "当前 2 级");
        assertEquals(3, item.toLevel(), "统一提升到 3 级(TARGET_LEVEL=3,P9 决策)");
        assertEquals(5.1, item.delta(), 1e-9, "delta = round1(77.1 − 72.0) = 5.1");
        assertEquals(77.1, item.predictedScore(), 1e-9, "predictedScore = 77.1");
        assertTrue(item.delta() > 0.0, "G-10:反事实提升技能等级 → 总分增益为正");
    }

    // ------------------------------------------------------------ 个人化 β/γ 项

    @Test
    @DisplayName("9 个人化 β/γ 项:项目技术栈(含别名解析)0.25 + 实习描述出现 0.15,同一技能不累加")
    void personalizationBetaGammaAndDeduplication() {
        GraphMatchEngine engine = new GraphMatchEngine(personalizationGraph(),
                D, MAX_ITER, TOLERANCE, 0.3, Map.of(), Map.of());
        List<StudentSkill> skills = List.of(
                new StudentSkill(1, 1001, 4, "证据"),
                new StudentSkill(1, 1003, 2, "证据"));
        List<Project> projects = List.of(
                new Project(1, 1, "项目一", "后端开发", "SpringBoot,Vue",
                        "项目描述", LocalDate.of(2026, 3, 1),
                        LocalDate.of(2026, 6, 30), null),
                new Project(2, 1, "项目二", "后端开发", "Java,MySQL",
                        "项目描述", LocalDate.of(2026, 3, 1),
                        LocalDate.of(2026, 6, 30), null),
                new Project(3, 1, "项目三", "前端开发", "Vue,Vue",
                        "项目描述", LocalDate.of(2026, 3, 1),
                        LocalDate.of(2026, 6, 30), null));
        List<Experience> experiences = List.of(
                new Experience(1, 1, "星图科技", "Java 后端开发实习生",
                        LocalDate.of(2026, 7, 1), LocalDate.of(2026, 9, 30),
                        "负责 Java 后端接口开发"));
        StudentProfile profile = new StudentProfile(
                studentWith(EducationLevel.BACHELOR, 2028), major(), skills,
                projects, experiences, List.of(), fullPreference(1, "东莞"));
        Map<Long, Double> raw = engine.personalization(profile);
        assertEquals(3, raw.size(), "Java / Spring Boot / Vue 三技能均进向量");
        assertEquals(0.88, raw.get(1001L), 1e-12,
                "0.48(α L4)+ 0.25(项目 Java)+ 0.15(实习描述含 Java)= 0.88");
        assertEquals(0.25, raw.get(1002L), 1e-12,
                "无学生技能行、仅项目技术栈 SpringBoot(别名→Spring Boot)→ 0.25");
        assertEquals(0.49, raw.get(1003L), 1e-12,
                "0.24(α L2)+ 0.25(项目 Vue;两项目重复出现只记一次)= 0.49");
    }

    // ------------------------------------------------------------ 学习路径与路径证据

    /** 路径用学生:Java 3 级 / MySQL 2 级 / Redis 1 级(源集 {Java, MySQL})。 */
    private static StudentProfile profilePath() {
        List<StudentSkill> skills = List.of(
                new StudentSkill(1, 1001, 3, "证据"),
                new StudentSkill(1, 1005, 2, "证据"),
                new StudentSkill(1, 1003, 1, "证据"));
        return new StudentProfile(studentWith(EducationLevel.BACHELOR, 2028), major(),
                skills, List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
    }

    /** 路径用岗位:必需 Spring Boot(w2,m3,L0 差距)/ Java(w3,m3,达标)/ MySQL(w2.5,m2,达标)/ Redis(w2,m3,L1 差距)。 */
    private static JobRequirement pathRequirement() {
        List<JobSkill> required = List.of(
                js(1002, "Spring Boot", RequirementType.REQUIRED, 3, 2.0),
                js(1001, "Java", RequirementType.REQUIRED, 3, 3.0),
                js(1005, "MySQL", RequirementType.REQUIRED, 2, 2.5),
                js(1003, "Redis", RequirementType.REQUIRED, 3, 2.0));
        return new JobRequirement(jobOf(EducationRequirement.BACHELOR, 2026, 2028),
                "后端开发", required, List.of(jm(1, RequirementType.REQUIRED)));
    }

    private static GraphMatchEngine pathEngine() {
        return new GraphMatchEngine(pathGraph(), D, MAX_ITER, TOLERANCE, 0.3,
                Map.of(1002L, "Spring Boot 入门", 1003L, "Redis 实战"),
                Map.of(1002L, 24, 1003L, 8));
    }

    @Test
    @DisplayName("10 组合学习路径金标:差距两步 + 补优势两步 = 4 步(带资源/工时)")
    void learningPathPadsWithStrengthsToFourSteps() {
        List<LearningPathFinder.Step> steps = pathEngine()
                .learningPath(profilePath(), pathRequirement());
        assertEquals(List.of(1002L, 1003L, 1001L, 1005L),
                steps.stream().map(LearningPathFinder.Step::skillId).toList(),
                "2 步路径(Spring Boot ← Java、Redis ← Spring Boot ← Java,Java 已掌握跳过)"
                        + " + 补优势 Java/MySQL 巩固 = 4 步");
        assertEquals("Spring Boot", steps.get(0).skillName());
        assertEquals("Spring Boot 入门", steps.get(0).resource(), "路径步骤带学习资源");
        assertEquals(24, steps.get(0).hours().intValue(), "Spring Boot 资源工时 24");
        assertEquals("Redis", steps.get(1).skillName());
        assertEquals("Redis 实战", steps.get(1).resource());
        assertEquals(8, steps.get(1).hours().intValue());
        assertEquals(null, steps.get(2).resource(), "优势巩固步骤资源可缺省");
        assertEquals(8, steps.get(2).hours().intValue(), "无资源技能默认工时 8(Java 巩固)");
        assertEquals(8, steps.get(3).hours().intValue(), "MySQL 巩固默认 8");
    }

    @Test
    @DisplayName("11 路径证据:差距技能各一条 ≤3 跳最短路(目标名 + 学习顺序技能名)")
    void graphPathsEvidenceForGaps() {
        List<Map<String, Object>> paths = pathEngine()
                .graphPaths(profilePath(), pathRequirement());
        assertEquals(2, paths.size(), "两个差距技能(Spring Boot / Redis)各一条证据");
        assertEquals("Spring Boot", paths.get(0).get("target"), "第一差距(权重×缺口最大)");
        assertEquals(List.of("Java", "Spring Boot"), paths.get(0).get("path"),
                "Java → Spring Boot 一跳(1 ≤ 3,可补齐证据)");
        assertEquals("Redis", paths.get(1).get("target"), "第二差距");
        assertEquals(List.of("Java", "Spring Boot", "Redis"), paths.get(1).get("path"),
                "Java → Spring Boot → Redis 两跳(含中转,学习顺序)");
    }

    @Test
    @DisplayName("12 不可达差距:直接系统学习单步、不给路径证据(超跳数同口径)")
    void unreachableGapBecomesDirectStudyWithoutEvidence() {
        JobRequirement withVue = new JobRequirement(
                jobOf(EducationRequirement.BACHELOR, 2026, 2028), "后端开发",
                List.of(js(1002, "Spring Boot", RequirementType.REQUIRED, 3, 2.0),
                        js(1001, "Java", RequirementType.REQUIRED, 3, 3.0),
                        js(1005, "MySQL", RequirementType.REQUIRED, 2, 2.5),
                        js(1003, "Redis", RequirementType.REQUIRED, 3, 2.0),
                        js(1004, "Vue", RequirementType.REQUIRED, 3, 1.0)),
                List.of(jm(1, RequirementType.REQUIRED)));
        List<LearningPathFinder.Step> steps = pathEngine()
                .learningPath(profilePath(), withVue);
        assertEquals(List.of(1002L, 1003L, 1004L, 1001L),
                steps.stream().map(LearningPathFinder.Step::skillId).toList(),
                "Vue 孤岛不可达 → 直接系统学习单步(差距优先序第三),不足 4 步补 Java 巩固");
        assertEquals("Vue", steps.get(2).skillName());
        assertEquals(null, steps.get(2).resource(), "直接学习步骤资源可缺省");
        assertEquals(8, steps.get(2).hours().intValue(), "默认工时 8");
        List<Map<String, Object>> paths = pathEngine()
                .graphPaths(profilePath(), withVue);
        assertEquals(2, paths.size(), "不可达差距不出路径证据(Spring Boot / Redis 各一条)");
        assertTrue(paths.stream().map(p -> String.valueOf(p.get("target")))
                        .noneMatch(t -> "Vue".equals(t)),
                "Vue 无 ≤3 跳路径 → 不列证据(§10.2 直接推荐目标)");
    }

    // ------------------------------------------------------------ 确定性

    @Test
    @DisplayName("13 确定性:同输入两次全量计算逐位一致(PPR/Dijkstra 均为确定性迭代)")
    void deterministicAcrossRuns() {
        GraphMatchEngine engine = pathEngine();
        MatchResult first = engine.compute(0, 1, profilePath(), pathRequirement());
        MatchResult second = engine.compute(0, 1, profilePath(), pathRequirement());
        assertEquals(first, second, "MatchResult 全字段逐位一致(record equals)");
        assertEquals(first.explanationJson(), second.explanationJson(), "文本解释一致");
        assertEquals(first.strengthsJson(), second.strengthsJson(), "优势列表一致");
        assertEquals(first.gapsJson(), second.gapsJson(), "差距列表一致");
        assertEquals(engine.totalScoreOf(profilePath(), pathRequirement()),
                engine.totalScoreOf(profilePath(), pathRequirement()), 1e-12,
                "总分函数纯确定性");
        assertEquals(engine.learningPath(profilePath(), pathRequirement()),
                engine.learningPath(profilePath(), pathRequirement()),
                "学习路径一致");
        assertEquals(engine.graphPaths(profilePath(), pathRequirement()),
                engine.graphPaths(profilePath(), pathRequirement()), "路径证据一致");
    }
}