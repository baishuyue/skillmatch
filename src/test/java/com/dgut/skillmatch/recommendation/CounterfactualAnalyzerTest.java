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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v2.1 反事实解释单元用例(P9 §3.2 验收三;v3.0 共用同一实现):
 * 对每个差距技能(coverage < 0.8)设等级 = 3 重算总分,delta = 新−原,只保留 delta > 0,
 * 确定性可重复,预测分为真实重算(非线性近似),展示上限 topN。
 */
class CounterfactualAnalyzerTest {

    // ------------------------------------------------------------ 数据工厂(与 MatchEngineTest 同口径)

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

    /** fullProfile:必需达标 + Linux 2/3(部分缺口)+ RabbitMQ 0(未掌握)。 */
    private static StudentProfile fullProfile() {
        List<StudentSkill> skills = List.of(
                new StudentSkill(1, 1, 4, "证据"),
                new StudentSkill(1, 24, 4, "证据"),
                new StudentSkill(1, 9, 3, "证据"),
                new StudentSkill(1, 55, 3, "证据"),
                new StudentSkill(1, 49, 2, "证据"));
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

    /** v2.0 引擎口径的总分函数(分析器不依赖引擎口径,由调用方注入)。 */
    private static ToDoubleFunction<StudentProfile> v20Scorer(JobRequirement requirement) {
        return p -> MatchEngine.compute(0, 1, p, requirement).totalScore().doubleValue();
    }

    // ------------------------------------------------------------ 用例

    @Test
    @DisplayName("1 差距技能 → 正增益条目:delta > 0、目标等级 3、可复现")
    void gapsProducePositiveRepeatableDeltas() {
        StudentProfile full = fullProfile();
        JobRequirement requirement = backendRequirement(1);
        ToDoubleFunction<StudentProfile> scorer = v20Scorer(requirement);

        List<CounterfactualAnalyzer.Item> first =
                CounterfactualAnalyzer.analyze(full, requirement, scorer, 5);
        List<CounterfactualAnalyzer.Item> second =
                CounterfactualAnalyzer.analyze(full, requirement, scorer, 5);
        assertEquals(first, second, "同输入两次分析逐位一致(确定性、可重复)");

        assertFalse(first.isEmpty(), "fullProfile 对后端岗位存在差距技能(Linux 2/3、RabbitMQ 0)");
        for (CounterfactualAnalyzer.Item item : first) {
            assertTrue(item.delta() > 0.0, "反事实只保留正增益条目(delta > 0)");
            assertEquals(CounterfactualAnalyzer.TARGET_LEVEL, item.toLevel(),
                    "目标等级统一为 3(熟悉)");
        }
        // 差距技能口径(coverage < 0.8):Linux(2/3)与 RabbitMQ(0);
        // 非差距技能(Java/MySQL/Spring Boot/Git,coverage ≥ 0.8)不出现。
        Set<String> skills = first.stream()
                .map(CounterfactualAnalyzer.Item::skill).collect(Collectors.toSet());
        assertTrue(skills.contains("RabbitMQ"), "RabbitMQ(coverage 0,权重差距最大)应在列");
        assertTrue(skills.contains("Linux"), "Linux(coverage 2/3)应在列");
        assertFalse(skills.contains("Java"), "Java(coverage 1.0)不是差距技能");
        assertFalse(skills.contains("Git"), "Git(coverage 1.0)不是差距技能");
        // 展示口径:delta 降序(平分稳定)
        for (int i = 1; i < first.size(); i++) {
            assertTrue(first.get(i - 1).delta() >= first.get(i).delta(),
                    "delta 应降序:第 " + i + " 位 " + first.get(i).delta()
                            + " ≤ " + first.get(i - 1).delta());
        }
    }

    @Test
    @DisplayName("2 预测分为真实重算:提升差距技能到 3 级后的引擎总分逐位一致")
    void predictedScoreIsFullRecompute() {
        StudentProfile full = fullProfile();
        JobRequirement requirement = backendRequirement(1);
        ToDoubleFunction<StudentProfile> scorer = v20Scorer(requirement);
        double base = scorer.applyAsDouble(full);

        List<CounterfactualAnalyzer.Item> items =
                CounterfactualAnalyzer.analyze(full, requirement, scorer, 5);
        CounterfactualAnalyzer.Item rabbit = items.stream()
                .filter(i -> "RabbitMQ".equals(i.skill())).findFirst()
                .orElseThrow(() -> new IllegalStateException("应有 RabbitMQ 条目"));
        CounterfactualAnalyzer.Item linux = items.stream()
                .filter(i -> "Linux".equals(i.skill())).findFirst()
                .orElseThrow(() -> new IllegalStateException("应有 Linux 条目"));

        // 未掌握技能:fromLevel = 0(levelOf 口径),补一行后再算
        assertEquals(0, rabbit.fromLevel(), "RabbitMQ 未掌握 → fromLevel = 0");
        StudentProfile withRabbit = CounterfactualAnalyzer.withLevel(full, 16, 3);
        assertEquals(scorer.applyAsDouble(withRabbit), rabbit.predictedScore(), 1e-9,
                "predictedScore = 真实重算总分(重算而非线性近似)");
        assertTrue(rabbit.predictedScore() > base, "提升差距技能应提高总分");

        // 部分掌握技能:fromLevel = 当前等级,原等级替换后重算
        assertEquals(2, linux.fromLevel(), "Linux 当前 2 级 → fromLevel = 2");
        StudentProfile withLinux = CounterfactualAnalyzer.withLevel(full, 49, 3);
        assertEquals(scorer.applyAsDouble(withLinux), linux.predictedScore(), 1e-9,
                "Linux 的 predictedScore 同为真实重算总分");
        // 副本口径:withLevel 只动那一行技能,其余字段逐位保留
        assertEquals(full.projects(), withLinux.projects(),
                "withLevel 不动项目列表(纯技能等级副本)");
        assertEquals(3, withLinux.levelOf(49), "副本中 Linux 等级已改为 3");
        assertEquals(full.levelOf(16), withLinux.levelOf(16), "其余技能等级不变");
    }

    @Test
    @DisplayName("3 全覆盖 → 无差距技能 → 空列表(非 null)")
    void fullCoverageYieldsNoItems() {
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
        List<CounterfactualAnalyzer.Item> items = CounterfactualAnalyzer.analyze(
                mastered, requirement, v20Scorer(requirement), 5);
        assertTrue(items.isEmpty(), "全覆盖画像无差距技能 → 无反事实条目");
    }

    @Test
    @DisplayName("4 展示上限 topN:7 个差距技能只出前 3 条(差距权重降序)")
    void topNCapsOutputAtMost() {
        // 7 个必需技能全部未掌握(每个 coverage = 0,都是差距技能)
        List<JobSkill> skills = new ArrayList<>();
        long[] ids = {1, 24, 9, 55, 49, 16, 15};
        String[] names = {"Java", "MySQL", "Spring Boot", "Git", "Linux", "RabbitMQ", "Redis"};
        for (int i = 0; i < ids.length; i++) {
            skills.add(js(ids[i], names[i], RequirementType.REQUIRED, 3, 2.0));
        }
        JobRequirement requirement = new JobRequirement(job(1, 1, "东莞"), "后端开发",
                skills, List.of(jm(1, RequirementType.REQUIRED)));
        StudentProfile noSkills = new StudentProfile(student(), major(), List.of(),
                List.of(), List.of(), List.of(), null);
        ToDoubleFunction<StudentProfile> scorer = v20Scorer(requirement);

        List<CounterfactualAnalyzer.Item> items =
                CounterfactualAnalyzer.analyze(noSkills, requirement, scorer, 3);
        assertEquals(3, items.size(), "差距技能 7 个,但展示上限 topN=3 只出前 3 条");
        // 权重同为 2 → 差距序稳定(岗位要求顺序):前 3 = Java/MySQL/Spring Boot
        assertEquals(Set.of("Java", "MySQL", "Spring Boot"),
                items.stream().map(CounterfactualAnalyzer.Item::skill).collect(Collectors.toSet()),
                "同权重差距按差距序(要求列表顺序)稳定截断");
        for (CounterfactualAnalyzer.Item item : items) {
            assertEquals(0, item.fromLevel(), "全部未掌握 → fromLevel = 0");
        }
    }

    @Test
    @DisplayName("5 toMap 结构:enhance.counterfactual 的定序键(与 MatchInsights 解析口径对齐)")
    void toMapMatchesEnhanceCounterfactualSchema() {
        CounterfactualAnalyzer.Item item =
                new CounterfactualAnalyzer.Item("RabbitMQ", 0, 3, 3.8, 95.1);
        Map<String, Object> map = item.toMap();
        assertEquals(List.of("skill", "fromLevel", "toLevel", "delta", "predictedScore"),
                List.copyOf(map.keySet()), "键序稳定(LinkedHashMap,报告口径可 diff)");
        assertEquals("RabbitMQ", map.get("skill"));
        assertEquals(0, map.get("fromLevel"));
        assertEquals(3, map.get("toLevel"));
        assertEquals(3.8, map.get("delta"));
        assertEquals(95.1, map.get("predictedScore"));
    }
}