package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Certificate;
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
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 推荐算法用例(纯逻辑单元测试,无 I/O、无 DB)。
 * 覆盖:完全匹配 / 缺少核心技能 / 只有加分技能 / 等级高于要求 /
 * 偏好匹配 / 偏好为空 / 排序稳定(纯函数性与平局可区分) / 解释完整。
 */
class MatchEngineTest {

    // ------------------------------------------------------------ 数据工厂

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

    /** 全达标画像:必需 Java/MySQL/Spring Boot + 优先 Git/Linux,项目实习证书齐全。 */
    private static StudentProfile fullProfile() {
        List<StudentSkill> skills = List.of(
                new StudentSkill(1, 1, 4, "证据"),   // Java 要求 3
                new StudentSkill(1, 24, 4, "证据"),  // MySQL 要求 3
                new StudentSkill(1, 9, 3, "证据"),   // Spring Boot 要求 2
                new StudentSkill(1, 55, 3, "证据"),  // Git 优先 2
                new StudentSkill(1, 49, 2, "证据")); // Linux 优先 3 → 覆盖率 2/3
        List<Project> projects = List.of(new Project(1, 1, "项目A", "后端开发",
                "Java,Spring Boot,MySQL", "完整项目描述",
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30), null));
        List<Experience> experiences = List.of(new Experience(1, 1, "星图科技",
                "Java 后端开发实习生", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 9, 30),
                "后端实习描述"));
        List<Certificate> certificates = List.of(
                new Certificate(1, 1, "软考初级程序员", "工业和信息化部",
                        LocalDate.of(2025, 11, 15), null));
        return new StudentProfile(student(), major(), skills, projects, experiences,
                certificates, fullPreference(1, "东莞"));
    }

    /** 岗位要求:必需 Java3/MySQL3/SpringBoot2 + 优先 Git2/Linux3/RabbitMQ2。 */
    private static JobRequirement backendRequirement(long jobId) {
        List<JobSkill> skills = List.of(
                js(1, "Java", RequirementType.REQUIRED, 3, 3.0),
                js(24, "MySQL", RequirementType.REQUIRED, 3, 2.0),
                js(9, "Spring Boot", RequirementType.REQUIRED, 2, 2.0),
                js(55, "Git", RequirementType.PREFERRED, 2, 1.0),
                js(49, "Linux", RequirementType.PREFERRED, 3, 1.0),
                js(16, "RabbitMQ", RequirementType.PREFERRED, 2, 1.0));
        List<JobMajor> majors = List.of(jm(1, RequirementType.REQUIRED));
        return new JobRequirement(job(jobId, 1, "东莞"), "后端开发", skills, majors);
    }

    // ------------------------------------------------------------ 用例

    // ------------------------------------------------- v2.0 增补工厂

    /** 完整项目(role/techStack/description 全非空,§4.4 口径)。 */
    private static Project prj(String name, String techStack, String description) {
        return new Project(1, 1, name, "后端开发", techStack, description,
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30), null);
    }

    /** 无技能画像(质量分/经历分边界用;项目列表可变)。 */
    private static StudentProfile profileWith(List<Project> projects) {
        return new StudentProfile(student(), major(), List.of(), projects,
                List.of(), List.of(), fullPreference(1, "东莞"));
    }

    @Test
    @DisplayName("1 完全匹配:必需技能等级全部达标 → 技能分接近 45")
    void fullMatchSkillScoreNear45() {
        // 满分口径:必需与优先全部达标时技能分 = 45。
        // (fullProfile 的 Linux 覆盖率只有 2/3,不满足满分条件,故单独构造。)
        List<StudentSkill> allMastered = List.of(
                new StudentSkill(1, 1, 5, "证据"),
                new StudentSkill(1, 24, 5, "证据"),
                new StudentSkill(1, 9, 5, "证据"),
                new StudentSkill(1, 55, 5, "证据"),
                new StudentSkill(1, 49, 5, "证据"),
                new StudentSkill(1, 16, 5, "证据"));
        StudentProfile mastered = new StudentProfile(student(), major(), allMastered,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        JobRequirement requirement = backendRequirement(1);
        assertEquals(45.0, MatchEngine.skillScore(mastered, requirement), 1e-9,
                "必需与优先覆盖率都为 1 → 技能分 45");
        MatchResult result = MatchEngine.compute(1, 1, mastered, requirement);
        assertEquals(0, BigDecimal.valueOf(45.0).compareTo(result.skillScore()),
                "compute 产出的技能分应为 45.0");
    }

    @Test
    @DisplayName("2 缺少核心技能:缺 Java → 技能分明显下降")
    void missingCoreSkillDropsSkillScore() {
        StudentProfile full = fullProfile();
        // 缺 Java(未掌握,level 0):必需覆盖降为 (0*3 + 1*2 + 1*2)/(3+2+2) = 4/7
        List<StudentSkill> missingJava = List.of(
                new StudentSkill(1, 24, 4, "证据"),
                new StudentSkill(1, 9, 3, "证据"),
                new StudentSkill(1, 55, 3, "证据"),
                new StudentSkill(1, 49, 2, "证据"));
        StudentProfile withoutJava = new StudentProfile(student(), major(), missingJava,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        JobRequirement requirement = backendRequirement(1);
        double fullScore = MatchEngine.skillScore(full, requirement);
        double missingScore = MatchEngine.skillScore(withoutJava, requirement);
        assertTrue(missingScore < fullScore * 0.75,
                "缺 Java(权重3 必需)后技能分应至少下降 25%: " + missingScore + " vs " + fullScore);
        MatchResult result = MatchEngine.compute(2, 1, withoutJava, requirement);
        assertTrue(result.skillScore().doubleValue() < fullScore,
                "compute 结果的技能分也应低于全达标画像");
    }

    @Test
    @DisplayName("3 只有加分技能:所有必需技能缺失 → 技能分很低")
    void onlyPreferredSkillsGiveLowScore() {
        // 只掌握优先技能 Git(level 3),必需 Java/MySQL/SpringBoot 全缺。
        List<StudentSkill> onlyPreferred = List.of(
                new StudentSkill(1, 55, 3, "证据"),
                new StudentSkill(1, 49, 2, "证据"));
        StudentProfile profile = new StudentProfile(student(), major(), onlyPreferred,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        JobRequirement requirement = backendRequirement(1);
        double score = MatchEngine.skillScore(profile, requirement);
        // 必需覆盖 0,优先覆盖 (1*1 + 2/3*1 + 0)/3 = 0.5556 → 45*(0.25*0.5556) ≈ 6.25
        assertTrue(score < 15.0, "所有必需技能缺失时技能分应很低,实际 " + score);
        assertEquals(0.0, MatchEngine.weightedCoverage(profile,
                requirement.requiredSkills()), 1e-9, "必需技能覆盖率应为 0");
    }

    @Test
    @DisplayName("4 等级高于要求:学生 5 级、要求 3 级 → coverage = 1.0")
    void levelAboveRequirementCoverageCappedAt1() {
        List<StudentSkill> skills = List.of(new StudentSkill(1, 1, 5, "证据"));
        StudentProfile profile = new StudentProfile(student(), major(), skills,
                List.of(), List.of(), List.of(), null);
        JobSkill requireLevel3 = js(1, "Java", RequirementType.REQUIRED, 3, 3.0);
        assertEquals(1.0, MatchEngine.coverageOf(profile, requireLevel3), 1e-9,
                "覆盖率封顶 1.0(等级超要求不加分)");
        JobSkill requireLevel5 = js(1, "Java", RequirementType.REQUIRED, 5, 3.0);
        assertEquals(1.0, MatchEngine.coverageOf(profile, requireLevel5), 1e-9,
                "恰好达标也算 1.0");
        List<StudentSkill> lower = List.of(new StudentSkill(1, 1, 2, "证据"));
        StudentProfile lowerProfile = new StudentProfile(student(), major(), lower,
                List.of(), List.of(), List.of(), null);
        assertEquals(2.0 / 3.0, MatchEngine.coverageOf(lowerProfile, requireLevel3),
                1e-9, "不足等级按比例:2/3");
        assertEquals(0.0, MatchEngine.coverageOf(new StudentProfile(student(), major(),
                List.of(), List.of(), List.of(), List.of(), null), requireLevel3), 1e-9,
                "未掌握 → 0");
    }

    @Test
    @DisplayName("5 偏好匹配:类别与城市一致 → 意向分满 20")
    void matchedPreferenceScoresFull() {
        StudentProfile profile = fullProfile();
        JobRequirement requirement = backendRequirement(1);
        // 画像偏好:类别 1(= 岗位类别)、城市东莞(=岗位城市)、薪资 5000-7000 与
        // 岗位 4000-6000 重叠、用工 INTERNSHIP 一致、办公 ONSITE 一致 → 6+6+4+2+2 = 20。
        assertEquals(20.0, MatchEngine.preferenceScore(profile, requirement), 1e-9,
                "类别/城市/薪资/用工/办公全一致 → 意向分 20");
    }

    @Test
    @DisplayName("6 偏好为空:未填写偏好 → 使用中性分(10)")
    void nullPreferenceUsesNeutralScores() {
        StudentProfile empty = new StudentProfile(student(), major(), List.of(),
                List.of(), List.of(), List.of(), null);
        JobRequirement requirement = backendRequirement(1);
        assertEquals(10.0, MatchEngine.preferenceScore(empty, requirement), 1e-9,
                "偏好为空 → 类别 3 + 城市 3 + 薪资 2 + 用工默认1 + 办公默认1 = 10");
        assertEquals(3.0, MatchEngine.categoryScore(null, requirement.job()), 1e-9);
        assertEquals(3.0, MatchEngine.cityScore(null, requirement.job()), 1e-9);
    }

    @Test
    @DisplayName("7 排序稳定:纯函数 + 平局岗位分数一致且 jobId 可区分")
    void pureFunctionAndTieBreakable() {
        // 引擎是纯函数:同输入两次调用产出完全一致(可复现 → 排序稳定的前提)。
        StudentProfile profile = fullProfile();
        JobRequirement requirementA = backendRequirement(1);
        MatchResult first = MatchEngine.compute(9, 1, profile, requirementA);
        MatchResult second = MatchEngine.compute(9, 1, profile, requirementA);
        assertEquals(first, second, "同输入应得到完全相同的结果(record 相等)");

        // 平局可区分:两个只有 id 不同的岗位对同一画像产出同分,jobId 打破平局。
        JobRequirement requirementB = backendRequirement(2);
        MatchResult other = MatchEngine.compute(9, 1, profile, requirementB);
        assertEquals(0, first.totalScore().compareTo(other.totalScore()),
                "仅岗位 id 不同的两个岗位总分应相同");
        assertEquals(0, first.confidence().compareTo(other.confidence()),
                "置信度与岗位无关,应相同");
        assertNotEquals(first.jobId(), other.jobId(), "jobId 不同,排序键可区分");
        // 完整排序口径(总分↓置信度↓发布时间↓岗位id↑)由 RecommendationService
        // 生产实现,在集成测试 Ev01EvaluationTest / DaoIntegrationTest 中覆盖。
    }

    @Test
    @DisplayName("8 解释完整:任意结果 → 优势/缺口/解释均非空可解析")
    void explanationComplete() {
        StudentProfile profile = fullProfile();
        JobRequirement requirement = backendRequirement(1);
        MatchResult result = MatchEngine.compute(3, 1, profile, requirement);

        List<Map<String, Object>> strengths = JsonUtils.readListOfMaps(result.strengthsJson());
        List<Map<String, Object>> gaps = JsonUtils.readListOfMaps(result.gapsJson());
        assertTrue(!strengths.isEmpty(), "优势技能应非空(4 项达标)");
        assertTrue(!gaps.isEmpty(), "缺口技能应非空(Linux 覆盖率 2/3 < 0.8)");
        Map<String, Object> explanation = JsonUtils.readMap(result.explanationJson());
        for (String key : new String[]{"summary", "skill", "preference", "background",
                "experience", "potential", "confidence"}) {
            assertTrue(explanation.containsKey(key), "解释 JSON 应含键 " + key);
        }
        // strengths/gaps 条目结构(A.6):skill/level/requiredLevel/weight/coverage(/gap)
        Map<String, Object> strength = strengths.get(0);
        assertTrue(strength.containsKey("skill"), "优势条目应含技能名");
        assertTrue(strength.containsKey("coverage"), "优势条目应含覆盖率");
        Map<String, Object> gap = gaps.get(0);
        assertTrue(gap.containsKey("gap"), "缺口条目应含差距等级");
        // 等级徽标与总分一致(A.7)
        assertEquals(MatchLevel.fromScore(result.totalScore().doubleValue()),
                result.matchLevel(), "等级由总分映射");
    }

    @Test
    @DisplayName("9 v2.0 置信度(P0-2):有项目无实习 → 经历完整度 1.0,不再低估")
    void confidenceCountsProjectsWithoutInternship() {
        // 有项目、5 项技能全佐证、偏好完整,但无实习:
        // v2.0 经历完整度 1.0(v1.0 只看实习 → 0.0),置信度 0.925 而非 0.725。
        List<StudentSkill> fiveSkills = List.of(
                new StudentSkill(1, 1, 3, "证据"),
                new StudentSkill(1, 24, 3, "证据"),
                new StudentSkill(1, 9, 3, "证据"),
                new StudentSkill(1, 55, 3, "证据"),
                new StudentSkill(1, 49, 3, "证据"));
        StudentProfile noIntern = new StudentProfile(student(), major(), fiveSkills,
                List.of(prj("项目A", "Java,Spring Boot,MySQL", "完整描述")),
                List.of(), List.of(), fullPreference(1, "东莞"));
        assertEquals(1.0, MatchEngine.experienceCompleteness(noIntern, false), 1e-9,
                "v2.0:项目或实习至少一类 → 1.0(有项目无实习也算)");
        assertEquals(0.0, MatchEngine.experienceCompleteness(noIntern, true), 1e-9,
                "v1.0 口径:只看实习 → 0.0");
        // 0.35×技能 1.0 + 0.25×0.7(1 段项目) + 0.20×偏好 1.0 + 0.20×1.0 = 0.925
        assertEquals(0.925, MatchEngine.round3(MatchEngine.confidence(noIntern, false)), 1e-9,
                "v2.0 置信度 0.925(v1.0 会给 0.725)");
        assertEquals(0.725, MatchEngine.round3(MatchEngine.confidence(noIntern, true)), 1e-9,
                "v1.0 口径对照:经历完整度 0 → 0.725");
        // 项目与实习都无 → 两口径都 0.0
        StudentProfile emptyBoth = new StudentProfile(student(), major(), List.of(),
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        assertEquals(0.0, MatchEngine.experienceCompleteness(emptyBoth, false), 1e-9);
        assertEquals(0.0, MatchEngine.experienceCompleteness(emptyBoth, true), 1e-9);
    }

    @Test
    @DisplayName("10 项目质量分四档(§4.4):完整≥2→2 / 完整=1→1.5 / 仅不完整→1 / 无→0")
    void qualityScoreFourTiersPerSpec() {
        Project completeA = prj("项目A", "Java,Spring Boot,MySQL", "完整描述");
        Project completeB = prj("项目B", "Vue,JavaScript", "完整描述");
        // 不完整:3 种缺项形式(缺描述 / 缺角色 / 缺技术栈)都算不完整项目。
        Project missingDesc = new Project(3, 1, "项目C", "后端开发", "Java",
                null, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30), null);
        Project missingRole = new Project(4, 1, "项目D", null, "Java",
                "描述", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30), null);
        Project missingStack = new Project(5, 1, "项目E", "后端开发", null,
                "描述", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30), null);
        assertEquals(2.0, MatchEngine.qualityScore(profileWith(List.of(completeA, completeB))), 1e-9,
                "完整项目 ≥2 段 → 2.0");
        assertEquals(1.5, MatchEngine.qualityScore(profileWith(List.of(completeA, missingDesc))), 1e-9,
                "完整项目 =1 段(另 1 段不完整)→ 1.5");
        assertEquals(1.5, MatchEngine.qualityScore(
                profileWith(List.of(completeA, missingRole, missingStack))), 1e-9,
                "完整仍 =1 段 → 1.5(多个不完整项目不降档)");
        assertEquals(1.0, MatchEngine.qualityScore(
                profileWith(List.of(missingDesc, missingRole))), 1e-9,
                "无完整但有项目 → 1.0");
        assertEquals(0.0, MatchEngine.qualityScore(profileWith(List.of())), 1e-9,
                "无项目 → 0.0");
    }

    @Test
    @DisplayName("11 技能名归一化:技术栈写别名 vue.js → v2.0 相关项目、v1.0 不相关")
    void normalizationAffectsProjectRelatednessOnly() {
        // 岗位:前端,必需 Vue(名 "Vue")/JavaScript,与学生技能 ID 无交集(学生无技能)。
        JobRequirement frontEnd = new JobRequirement(job(3, 2, "广州"), "前端开发",
                List.of(js(21, "Vue", RequirementType.REQUIRED, 2, 2.0),
                        js(12, "JavaScript", RequirementType.REQUIRED, 3, 3.0)),
                List.of(jm(1, RequirementType.REQUIRED)));
        // 学生唯一项目技术栈只写别名 "vue.js"(v1.0 精确匹配命不中,v2.0 归一化为 "vue")。
        StudentProfile aliasOnly = new StudentProfile(student(), major(), List.of(),
                List.of(prj("活动报名页", "vue.js", "基于 Vue.js 的页面")),
                List.of(), List.of(), fullPreference(2, "广州"));
        assertTrue(MatchEngine.isRelatedProject(
                aliasOnly.projects().get(0), frontEnd, false), "v2.0:vue.js ≡ Vue → 相关");
        assertTrue(!MatchEngine.isRelatedProject(
                aliasOnly.projects().get(0), frontEnd, true), "v1.0:vue.js ≠ vue → 不相关");
        // 经历分:v2 = 相关项目 2.0 + 质量 1.5(1 段完整)= 3.5;v1 = 0 + 1.5 = 1.5。
        assertEquals(3.5, MatchEngine.experienceScore(aliasOnly, frontEnd, false), 1e-9);
        assertEquals(1.5, MatchEngine.experienceScore(aliasOnly, frontEnd, true), 1e-9);
        // 技能分与置信度不受归一化影响(技能覆盖按技能 ID,别名不产生覆盖)。
        MatchResult v2 = MatchEngine.compute(0, 1, aliasOnly, frontEnd);
        MatchResult v1 = MatchEngine.computeV1(0, 1, aliasOnly, frontEnd);
        assertEquals(0, v1.skillScore().compareTo(v2.skillScore()),
                "技能分按技能 ID 计算,两口径一致(都不受技术栈别名影响)");
        assertEquals(0.0, v2.skillScore().doubleValue(), 1e-9, "无技能 → 技能分 0");
        assertEquals(2.0, v2.totalScore().doubleValue() - v1.totalScore().doubleValue(), 1e-9,
                "总分差只来自相关项目(v2 = v1 + 2.0)");
    }

    @Test
    @DisplayName("12 v1.0 口径对照:技术栈写规范名时 v1/v2 总分一致")
    void legacyAndV2AgreeOnCanonicalNames() {
        StudentProfile full = fullProfile();
        JobRequirement requirement = backendRequirement(1);
        MatchResult v2 = MatchEngine.compute(0, 1, full, requirement);
        MatchResult v1 = MatchEngine.computeV1(0, 1, full, requirement);
        assertEquals(0, v1.totalScore().compareTo(v2.totalScore()),
                "fullProfile 技术栈写规范技能名(精确匹配即相关)→ 两口径总分一致");
        assertEquals(0, v1.confidence().compareTo(v2.confidence()),
                "fullProfile 有实习 → 两口径经历完整度都为 1.0 → 置信度一致");
    }
}