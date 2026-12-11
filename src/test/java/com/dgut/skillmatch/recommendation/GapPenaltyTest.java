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

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * v2.1 缺口惩罚边界用例(P9 §3.2 四验收之一,公式以金标数值实测而非读码核对):
 * skillScoreV21 = v2.0 口径 − gap_penalty×(1−必需覆盖率),系数 ≤ 0 关闭,下限 0。
 * 数据工厂与 {@link MatchEngineTest} 同口径(六技能后端岗位),可交叉复算。
 */
class GapPenaltyTest {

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

    /** 岗位要求:必需 Java3/MySQL3/SpringBoot2 + 优先 Git2/Linux3/RabbitMQ2(权重同 A.6)。 */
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

    /** 六技能全 5 级(全覆盖画像:必需与优先覆盖率都为 1)。 */
    private static StudentProfile masteredProfile() {
        List<StudentSkill> allMastered = List.of(
                new StudentSkill(1, 1, 5, "证据"),
                new StudentSkill(1, 24, 5, "证据"),
                new StudentSkill(1, 9, 5, "证据"),
                new StudentSkill(1, 55, 5, "证据"),
                new StudentSkill(1, 49, 5, "证据"),
                new StudentSkill(1, 16, 5, "证据"));
        return new StudentProfile(student(), major(), allMastered,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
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

    // ------------------------------------------------------------ 用例

    @Test
    @DisplayName("1 必需全覆盖 → 不扣(45×(0.75+0.25) = 45,与 v2.0 逐位一致)")
    void fullCoverageNoDeduction() {
        StudentProfile mastered = masteredProfile();
        JobRequirement requirement = backendRequirement(1);
        assertEquals(45.0, MatchEngine.skillScore(mastered, requirement), 1e-9,
                "v2.0 满分口径(前置自检)");
        assertEquals(45.0, MatchEngine.skillScoreV21(mastered, requirement, 5.0), 1e-9,
                "必需覆盖率 = 1 → 缺口惩罚项 = 5×(1−1) = 0,无扣减");
        assertEquals(0.0, MatchEngine.gapPenaltyTerm(1.0, 5.0), 1e-9,
                "惩罚项边界:全覆盖 → 0");
    }

    @Test
    @DisplayName("2 必需全缺 → 恰好扣 gap_penalty(45×0.25 − 5 = 6.25)")
    void zeroRequiredCoverageDeductsExactlyGapPenalty() {
        List<StudentSkill> onlyPreferred = List.of(
                new StudentSkill(1, 55, 5, "证据"),
                new StudentSkill(1, 49, 5, "证据"),
                new StudentSkill(1, 16, 5, "证据"));
        StudentProfile profile = new StudentProfile(student(), major(), onlyPreferred,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        JobRequirement requirement = backendRequirement(1);
        assertEquals(0.0, MatchEngine.weightedCoverage(profile,
                requirement.requiredSkills()), 1e-9, "必需覆盖率 = 0(前置自检)");
        assertEquals(1.0, MatchEngine.weightedCoverage(profile,
                requirement.preferredSkills()), 1e-9, "优先覆盖率 = 1(前置自检)");
        assertEquals(11.25, MatchEngine.skillScore(profile, requirement), 1e-9,
                "v2.0 口径 = 45×(0.75×0 + 0.25×1) = 11.25(前置自检)");
        assertEquals(5.0, MatchEngine.gapPenaltyTerm(0.0, 5.0), 1e-9,
                "惩罚项 = gap_penalty×(1−0) = 5");
        assertEquals(11.25 - 5.0,
                MatchEngine.skillScoreV21(profile, requirement, 5.0), 1e-9,
                "必需覆盖率 = 0 → 恰好扣 gap_penalty(默认 5)");
        assertEquals(6.25, MatchEngine.skillScoreV21(profile, requirement, 5.0), 1e-9,
                "金标:11.25 − 5 = 6.25");
    }

    @Test
    @DisplayName("3 部分覆盖 → 按比例扣(缺 Java:必需覆盖 4/7 → 扣 5×3/7)")
    void partialCoverageDeductsProportionally() {
        List<StudentSkill> missingJava = List.of(
                new StudentSkill(1, 24, 4, "证据"),
                new StudentSkill(1, 9, 3, "证据"),
                new StudentSkill(1, 55, 3, "证据"),
                new StudentSkill(1, 49, 2, "证据"));
        StudentProfile withoutJava = new StudentProfile(student(), major(), missingJava,
                List.of(), List.of(), List.of(), fullPreference(1, "东莞"));
        JobRequirement requirement = backendRequirement(1);
        double reqCov = MatchEngine.weightedCoverage(withoutJava,
                requirement.requiredSkills());
        assertEquals(4.0 / 7.0, reqCov, 1e-9, "缺 Java(权重 3)→ 必需覆盖 4/7(前置自检)");
        assertEquals(5.0 * (1.0 - 4.0 / 7.0),
                MatchEngine.gapPenaltyTerm(reqCov, 5.0), 1e-9,
                "惩罚项 = gap_penalty×(1−4/7) = 15/7");
        assertEquals(MatchEngine.skillScore(withoutJava, requirement)
                        - 5.0 * (1.0 - reqCov),
                MatchEngine.skillScoreV21(withoutJava, requirement, 5.0), 1e-9,
                "skillScoreV21 = v2.0 口径 − gap_penalty×(1−必需覆盖率)");
    }

    @Test
    @DisplayName("4 系数 ≤ 0 → 关闭(v2.1 与 v2.0 总分/技能分/置信度逐位一致)")
    void zeroOrNegativeGapPenaltyIdenticalToV20() {
        StudentProfile full = fullProfile();
        JobRequirement requirement = backendRequirement(1);
        assertEquals(MatchEngine.skillScore(full, requirement),
                MatchEngine.skillScoreV21(full, requirement, 0.0), 1e-9,
                "gapPenalty = 0 → 惩罚项关闭,技能分回到 v2.0 口径");
        MatchResult v2 = MatchEngine.compute(0, 1, full, requirement);
        MatchResult v21Zero = MatchEngine.computeV21(0, 1, full, requirement, 0.0);
        assertEquals(0, v2.totalScore().compareTo(v21Zero.totalScore()),
                "系数 0 时 v2.1 总分与 v2.0 逐位一致");
        assertEquals(0, v2.skillScore().compareTo(v21Zero.skillScore()),
                "技能分逐位一致");
        assertEquals(0, v2.confidence().compareTo(v21Zero.confidence()),
                "置信度不受缺口惩罚影响(口径不变)");
        MatchResult v21Negative = MatchEngine.computeV21(0, 1, full, requirement, -2.0);
        assertEquals(0, v2.totalScore().compareTo(v21Negative.totalScore()),
                "负系数同样按关闭处理(≤ 0 口径)");
    }

    @Test
    @DisplayName("5 下限保护:无技能画像扣减后不低于 0")
    void floorAtZeroWhenEverythingMissing() {
        StudentProfile empty = new StudentProfile(student(), major(), List.of(),
                List.of(), List.of(), List.of(), null);
        JobRequirement requirement = backendRequirement(1);
        assertEquals(0.0, MatchEngine.skillScore(empty, requirement), 1e-9,
                "v2.0 口径技能分 = 0(前置自检)");
        assertEquals(0.0, MatchEngine.skillScoreV21(empty, requirement, 5.0), 1e-9,
                "max(0, 0 − 5) → 技能分下限 0,不为负");
    }
}