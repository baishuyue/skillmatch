package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.SkillNormalizer;
import com.dgut.skillmatch.recommendation.StudentProfile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * P8-A QA 对抗性测试:引擎面(项目质量分空串口径 / 经历完整度 / 归一化边界 / v1-v2 差分解)。
 *
 * <p>QA 黑盒口径:不测包内私有方法,只走公开入口
 * {@code MatchEngine.compute / computeV1 / profileCompleteness} 与
 * {@code SkillNormalizer.normalizeSkill},从总分/分项/置信度差值反推口径。
 *
 * <p>实测口径结论(报告用):
 * <ul>
 * <li>质量分「完整项目」字段判空用 isBlank 口径:角色/技术栈/描述为空串、
 *     纯空格或纯 tab 都算「未填」(与 null 同档)——1 段不完整项目 → 1.0 档;</li>
 * <li>经历完整度 v2.0:任一项目(哪怕不完整)即 1.0,四无才 0.0;v1.0 只认实习;</li>
 * <li>归一化只影响项目相关性:技能覆盖按技能 ID,名字归一同串不产生覆盖;
 *     项目技术栈 SpringBoot/Spring-Boot/Spring_Boot/Spring.Boot 与岗位技能
 *     「Spring Boot」v2 匹配、v1 不匹配;但技术栈写规范名「Spring Boot」(含空格)
 *     因 splitTechStack 按空格先切分成 spring/boot 两个 token,两版都不匹配
 *     (切分先于归一化,规范名带空格在技术栈里永不匹配,只有无空格别名可匹配);</li>
 * <li>v1/v2 总分差只来自相关项目计分(别名场景恰差 2.0),其余四项逐项相等;
 *     置信度差只来自经历完整度口径(无实习时恰差 0.2)。</li>
 * </ul>
 */
class P8aBrutalEngineTest {

    // ------------------------------------------------------------ 黑盒工厂

    private static Student student() {
        return new Student(1, 11, "202442330001", "测试甲",
                null, "2024级", EducationLevel.BACHELOR, 2028, null, true);
    }

    private static Major major() {
        return new Major(1, "计算机科学与技术", "计算机类");
    }

    private static JobSkill js(long skillId, String name, RequirementType importance,
                                int minLevel, double weight) {
        return new JobSkill(1, skillId, name, importance, minLevel, BigDecimal.valueOf(weight));
    }

    private static Job job(long id, long categoryId) {
        return new Job(id, "Java 后端开发实习生", categoryId, "星图科技", "东莞",
                4000, 6000, EducationRequirement.BACHELOR, 2026, 2028,
                "岗位描述", "岗位职责", EmploymentType.INTERNSHIP, WorkMode.ONSITE,
                JobStatus.PUBLISHED, "SEED", LocalDateTime.of(2026, 12, 1, 9, 0));
    }

    /** 岗位技能:Java(id 1)/MySQL(id 24)/Spring Boot(id 9),必需,Java 权重 3。 */
    private static JobRequirement backendRequirement() {
        List<JobSkill> skills = List.of(
                js(1, "Java", RequirementType.REQUIRED, 3, 3.0),
                js(24, "MySQL", RequirementType.REQUIRED, 3, 2.0),
                js(9, "Spring Boot", RequirementType.REQUIRED, 2, 2.0));
        return new JobRequirement(job(1, 1), "后端开发", skills, List.of());
    }

    private static Project project(String name, String role, String techStack, String description) {
        return new Project(1, 1, name, role, techStack, description,
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30), null);
    }

    private static Experience internship() {
        return new Experience(1, 1, "星图科技", "Java 后端实习生",
                LocalDate.of(2026, 7, 1), LocalDate.of(2026, 9, 30), "后端实习描述");
    }

    /** 无技能画像(只给项目/实习,偏好 null):五维中技能恒 0,其余随输入。 */
    private static StudentProfile profile(List<Project> projects, List<Experience> experiences) {
        return new StudentProfile(student(), major(), List.of(), projects,
                experiences, List.of(), null);
    }

    // ------------------------------------------------------------ 1. 质量分三态(isBlank 口径)

    @Test
    @DisplayName("1 质量分三态:角色空串/null/纯空格/纯 tab 同档(1.0);规范完整角色才升 1.5 档(+0.5)")
    void qualityBlankThreeStateIsBlankSemantics() {
        JobRequirement r = backendRequirement();
        // 基准:1 段不完整项目(role 未填,技术栈 Java 与岗位技能相关计分保持恒定)。
        MatchResult nullRole = MatchEngine.compute(0, 1,
                profile(List.of(project("项目A", null, "Java", "描述")), List.of()), r);
        // 三态实测:role 空串 / 纯空格 / 纯 tab —— 总分与 null 完全一致 → isBlank 口径(纯空格算空)。
        for (String blankRole : new String[]{"", "   ", "\t"}) {
            MatchResult blankVariant = MatchEngine.compute(0, 1,
                    profile(List.of(project("项目A", blankRole, "Java", "描述")), List.of()), r);
            assertEquals(0, nullRole.totalScore().compareTo(blankVariant.totalScore()),
                    "role=[" + escape(blankRole) + "] 应与 null 同档(纯空格算空,isBlank 口径)");
        }
        // 规范完整 role → 1 段完整项目 → 1.5 档,总分恰高 0.5(其他计分不变)。
        MatchResult completeRole = MatchEngine.compute(0, 1,
                profile(List.of(project("项目A", "队长", "Java", "描述")), List.of()), r);
        assertEquals(0, BigDecimal.valueOf(0.5).compareTo(
                        completeRole.totalScore().subtract(nullRole.totalScore())),
                "完整 role 升 1.5 档:恰 +0.5");

        // 技术栈/描述同为 isBlank 三态:空串与纯空格与 null 一致(都不算填)。
        MatchResult techNull = MatchEngine.compute(0, 1,
                profile(List.of(project("项目A", "队长", null, "描述")), List.of()), r);
        MatchResult techBlank = MatchEngine.compute(0, 1,
                profile(List.of(project("项目A", "队长", "   ", "描述")), List.of()), r);
        assertEquals(0, techNull.totalScore().compareTo(techBlank.totalScore()),
                "技术栈纯空格与 null 同档(不算相关也不算完整)");
        // 技术栈从空到规范名:相关 +2.0 且质量升 0.5 → 恰 +2.5。
        MatchResult techJava = MatchEngine.compute(0, 1,
                profile(List.of(project("项目A", "队长", "Java", "描述")), List.of()), r);
        assertEquals(0, BigDecimal.valueOf(2.5).compareTo(
                        techJava.totalScore().subtract(techBlank.totalScore())),
                "技术栈空→Java:相关 +2.0 + 完整 +0.5 = 恰 +2.5");

        MatchResult descNull = MatchEngine.compute(0, 1,
                profile(List.of(project("项目A", "队长", "Java", null)), List.of()), r);
        MatchResult descBlank = MatchEngine.compute(0, 1,
                profile(List.of(project("项目A", "队长", "Java", "   ")), List.of()), r);
        assertEquals(0, descNull.totalScore().compareTo(descBlank.totalScore()),
                "描述纯空格与 null 同档(不完整项目)");
        MatchResult descComplete = MatchEngine.compute(0, 1,
                profile(List.of(project("项目A", "队长", "Java", "描述")), List.of()), r);
        assertEquals(0, BigDecimal.valueOf(0.5).compareTo(
                        descComplete.totalScore().subtract(descNull.totalScore())),
                "描述从不完整到完整:恰 +0.5");
    }

    // ------------------------------------------------------------ 2. 经历完整度 v2 口径

    @Test
    @DisplayName("2 经历完整度 v2:任一项目(不完整也算)→1.0;四无→0.0;v1 只认实习(差恰 0.2)")
    void experienceCompletenessAnyProjectCounts() {
        JobRequirement r = backendRequirement();
        // 仅 1 个不完整项目(role 纯空格):v2 经历完整度 1.0 → 置信度 0.375;
        // v1 只认实习 → 0 → 0.175;差恰 0.2(实测绝对值)。
        StudentProfile projectOnly = profile(
                List.of(project("项目A", "   ", "Java", "描述")), List.of());
        MatchResult v2Project = MatchEngine.compute(0, 1, projectOnly, r);
        MatchResult v1Project = MatchEngine.computeV1(0, 1, projectOnly, r);
        assertEquals("0.375", v2Project.confidence().toPlainString(),
                "0.35×0 + 0.25×0.7(1 段) + 0.20×0 + 0.20×1.0 = 0.375(v2)");
        assertEquals("0.175", v1Project.confidence().toPlainString(),
                "经历完整度 0 → 0.175(v1 只认实习)");
        assertEquals(0, BigDecimal.valueOf(0.2).compareTo(
                        v2Project.confidence().subtract(v1Project.confidence())),
                "置信度差恰 0.2 = 0.20×(1.0-0.0)");
        assertEquals(0.375, MatchEngine.profileCompleteness(projectOnly), 1e-9,
                "profileCompleteness 公开口径与 compute 置信度一致(v2)");

        // 四无:两口径经历完整度都 0.0 → 置信度相等(0.25×0.3 兜底 = 0.075)。
        StudentProfile nothing = profile(List.of(), List.of());
        MatchResult v2Nothing = MatchEngine.compute(0, 1, nothing, r);
        MatchResult v1Nothing = MatchEngine.computeV1(0, 1, nothing, r);
        assertEquals("0.075", v2Nothing.confidence().toPlainString(), "四无置信度 0.075");
        assertEquals(0, v2Nothing.confidence().compareTo(v1Nothing.confidence()),
                "四无:项目或实习都无 → v2 经历完整度也是 0.0,置信度一致");

        // 仅实习(无项目):v1/v2 都 1.0 → 置信度一致。
        StudentProfile internshipOnly = profile(List.of(), List.of(internship()));
        assertEquals(0, MatchEngine.compute(0, 1, internshipOnly, r).confidence()
                        .compareTo(MatchEngine.computeV1(0, 1, internshipOnly, r).confidence()),
                "仅实习:v1(只认实习)与 v2(项目或实习)经历完整度都 1.0");

        // 实习 + 项目:两口径都 1.0 → 置信度一致。
        StudentProfile both = profile(
                List.of(project("项目A", "   ", "Java", "描述")), List.of(internship()));
        assertEquals(0, MatchEngine.compute(0, 1, both, r).confidence()
                        .compareTo(MatchEngine.computeV1(0, 1, both, r).confidence()),
                "项目+实习:两口径经历完整度都 1.0,置信度一致");
    }

    // ------------------------------------------------------------ 3. 归一化不改技能分(按 ID)

    @Test
    @DisplayName("3 归一化不改技能覆盖:名字归一同串(Node JS ≡ nodejs)不产生覆盖,技能分按 ID 恒同")
    void normalizationDoesNotChangeSkillScoreByd() {
        // 岗位:必需 Node JS(id 70)与 JavaScript(id 12)——技能名与项目技术栈别名归一后同串。
        JobRequirement nodeJob = new JobRequirement(job(3, 2), "前端开发",
                List.of(js(70, "Node JS", RequirementType.REQUIRED, 2, 2.0),
                        js(12, "JavaScript", RequirementType.REQUIRED, 3, 3.0)),
                List.of());
        // 学生持有的是另一技能 id 80(等级 5):名字口径上与 70 归一同串,但 ID 不同。
        StudentSkill knowsOtherNode = new StudentSkill(1, 80, 5, "证据");
        StudentProfile alias = new StudentProfile(student(), major(),
                List.of(knowsOtherNode),
                List.of(project("Node 站点", "队长", "nodejs", "描述")),
                List.of(), List.of(), null);
        MatchResult v2 = MatchEngine.compute(0, 1, alias, nodeJob);
        MatchResult v1 = MatchEngine.computeV1(0, 1, alias, nodeJob);

        // 归一化源核验(public):两个不同写法归一到同一串。
        assertEquals(SkillNormalizer.normalizeSkill("Node JS"),
                SkillNormalizer.normalizeSkill("nodejs"),
                "\"Node JS\" 与 \"nodejs\" 归一后同串");
        assertEquals("node.js", SkillNormalizer.normalizeSkill("Node JS"),
                "Node JS 归一为 node.js");

        // 技能覆盖按 ID:岗位技能 id 70 未掌握 → 覆盖 0,归一同串不产生覆盖。
        assertEquals(0, v2.skillScore().compareTo(v1.skillScore()),
                "技能分按技能 ID 计算,v1/v2 恒同(不受技术栈别名影响)");
        assertEquals(0, v2.skillScore().compareTo(BigDecimal.ZERO),
                "id 70 未掌握(学生只有 id 80)→ 技能分 0");
        // 总分差恰 = 相关项目计分差 2.0(v2 相关 / v1 不相关),其余分项逐项一致。
        assertEquals(0, v2.skillScore().compareTo(v1.skillScore()), "技能分一致");
        assertEquals(0, v2.preferenceScore().compareTo(v1.preferenceScore()), "意向分一致");
        assertEquals(0, v2.backgroundScore().compareTo(v1.backgroundScore()), "背景分一致");
        assertEquals(0, v2.potentialScore().compareTo(v1.potentialScore()), "潜力分一致");
        assertEquals(0, BigDecimal.valueOf(2.0).compareTo(
                        v2.totalScore().subtract(v1.totalScore())),
                "总分差恰 2.0 = 相关项目计分差(v2 归一后 nodejs ≡ Node JS 相关)");
    }

    // ------------------------------------------------------------ 4. SpringBoot 别名四形式 vs 带空格规范名

    @Test
    @DisplayName("4 SpringBoot/连字符/下划线/句点四形式 v2 相关(+2.0);规范名「Spring Boot」含空格两版都不相关")
    void springBootAliasFormsMatchV2Only() {
        JobRequirement r = backendRequirement();
        for (String aliasForm : new String[]{"SpringBoot", "Spring-Boot",
                "Spring_Boot", "Spring.Boot"}) {
            StudentProfile alias = profile(
                    List.of(project("项目A", "队长", aliasForm, "描述")), List.of());
            MatchResult v2 = MatchEngine.compute(0, 1, alias, r);
            MatchResult v1 = MatchEngine.computeV1(0, 1, alias, r);
            assertEquals(0, BigDecimal.valueOf(2.0).compareTo(
                            v2.totalScore().subtract(v1.totalScore())),
                    "技术栈 " + aliasForm + " ≡ 岗位技能 Spring Boot:恰差 2.0(v2 相关/v1 不相关)");
        }
        // 带空格的规范名「Spring Boot」:splitTechStack 按空格切分为 spring/boot 两 token,
        // 与岗位技能归一串 spring boot 都不等 → v1/v2 都不相关,总分一致。
        StudentProfile spaced = profile(
                List.of(project("项目A", "队长", "Spring Boot", "描述")), List.of());
        MatchResult v2Spaced = MatchEngine.compute(0, 1, spaced, r);
        MatchResult v1Spaced = MatchEngine.computeV1(0, 1, spaced, r);
        assertEquals(0, v2Spaced.totalScore().compareTo(v1Spaced.totalScore()),
                "技术栈写规范名(含空格):切分先于归一化 → 两版都不相关,总分一致");
        // 对照:同画像把技术栈换成「写了但无关」的技能(Figma)——两版总分都与 spaced 一致,
        // 证明 spring/boot 两个 token 确实一个技能都没命中(空格切分先于归一化)。
        StudentProfile irrelevant = profile(
                List.of(project("项目A", "队长", "Figma", "描述")), List.of());
        MatchResult v2Irrelevant = MatchEngine.compute(0, 1, irrelevant, r);
        MatchResult v1Irrelevant = MatchEngine.computeV1(0, 1, irrelevant, r);
        assertEquals(0, v1Spaced.totalScore().compareTo(v1Irrelevant.totalScore()),
                "规范名(含空格)与「写了但无关」的技术栈 v1 总分一致:切分后未命中任何技能");
        assertEquals(0, v2Spaced.totalScore().compareTo(v2Irrelevant.totalScore()),
                "v2 同理:归一化救不回被空格切开的 spring/boot,与无关技术栈同分");
    }

    // ------------------------------------------------------------ 5. v1/v2 差分解(四场景)

    @Test
    @DisplayName("5 v1/v2 差分解:规范名+实习全一致;无实习差恰 0.2;别名差恰 2.0(+无实习再加 0.2)")
    void v1V2TotalDifferenceDecomposition() {
        JobRequirement r = backendRequirement();
        Project canonical = project("项目A", "队长", "Java", "描述");
        Project alias = project("项目A", "队长", "SpringBoot", "描述");
        Experience intern = internship();

        // 场景 1:规范技术栈(Java 两版都相关)+ 有实习 → 总分与置信度完全一致。
        MatchResult s1v1 = MatchEngine.computeV1(0, 1,
                profile(List.of(canonical), List.of(intern)), r);
        MatchResult s1v2 = MatchEngine.compute(0, 1,
                profile(List.of(canonical), List.of(intern)), r);
        assertEquals(0, s1v1.totalScore().compareTo(s1v2.totalScore()), "场景 1 总分一致");
        assertEquals(0, s1v1.confidence().compareTo(s1v2.confidence()),
                "场景 1 置信度一致(实习在 v1 也算经历完整)");

        // 场景 2:规范技术栈 + 无实习 → 总分一致;置信度差恰 0.2(经历完整度口径)。
        MatchResult s2v1 = MatchEngine.computeV1(0, 1,
                profile(List.of(canonical), List.of()), r);
        MatchResult s2v2 = MatchEngine.compute(0, 1,
                profile(List.of(canonical), List.of()), r);
        assertEquals(0, s2v1.totalScore().compareTo(s2v2.totalScore()), "场景 2 总分一致");
        assertEquals(0, BigDecimal.valueOf(0.2).compareTo(
                        s2v2.confidence().subtract(s2v1.confidence())),
                "场景 2 置信度差恰 0.2(v2 项目即算经历完整)");

        // 场景 3:别名技术栈 + 有实习 → 总分差恰 2.0;置信度一致。
        MatchResult s3v1 = MatchEngine.computeV1(0, 1,
                profile(List.of(alias), List.of(intern)), r);
        MatchResult s3v2 = MatchEngine.compute(0, 1,
                profile(List.of(alias), List.of(intern)), r);
        assertEquals(0, BigDecimal.valueOf(2.0).compareTo(
                        s3v2.totalScore().subtract(s3v1.totalScore())),
                "场景 3 总分差恰 2.0(相关项目计分)");
        assertEquals(0, s3v1.confidence().compareTo(s3v2.confidence()), "场景 3 置信度一致");

        // 场景 4:别名技术栈 + 无实习 → 总分差 2.0 且置信度差 0.2(两效应叠加)。
        MatchResult s4v1 = MatchEngine.computeV1(0, 1,
                profile(List.of(alias), List.of()), r);
        MatchResult s4v2 = MatchEngine.compute(0, 1,
                profile(List.of(alias), List.of()), r);
        assertEquals(0, BigDecimal.valueOf(2.0).compareTo(
                        s4v2.totalScore().subtract(s4v1.totalScore())),
                "场景 4 总分差恰 2.0");
        assertEquals(0, BigDecimal.valueOf(0.2).compareTo(
                        s4v2.confidence().subtract(s4v1.confidence())),
                "场景 4 置信度差恰 0.2");

        // 四场景中除经历分与置信度外的分项 v1/v2 逐项相等(差值仅来自这两处)。
        MatchResult[][] pairs = {{s1v1, s1v2}, {s2v1, s2v2}, {s3v1, s3v2}, {s4v1, s4v2}};
        String[] names = {"规范+实习", "规范+无实习", "别名+实习", "别名+无实习"};
        for (int i = 0; i < pairs.length; i++) {
            MatchResult v1 = pairs[i][0];
            MatchResult v2 = pairs[i][1];
            assertEquals(0, v1.skillScore().compareTo(v2.skillScore()),
                    names[i] + " 技能分一致");
            assertEquals(0, v1.preferenceScore().compareTo(v2.preferenceScore()),
                    names[i] + " 意向分一致");
            assertEquals(0, v1.backgroundScore().compareTo(v2.backgroundScore()),
                    names[i] + " 背景分一致");
            assertEquals(0, v1.potentialScore().compareTo(v2.potentialScore()),
                    names[i] + " 潜力分一致");
        }
        // 经历分:规范场景一致;别名场景差恰 2.0。
        assertEquals(0, s1v1.experienceScore().compareTo(s1v2.experienceScore()),
                "规范+实习 经历分一致");
        assertEquals(0, BigDecimal.valueOf(2.0).compareTo(
                        s3v2.experienceScore().subtract(s3v1.experienceScore())),
                "别名+实习 经历分差恰 2.0");
        // 等级徽标:总差只 2.0 时不跨档的样本两版同级(抽查)。
        assertEquals(s1v1.matchLevel(), s1v2.matchLevel(), "场景 1 等级一致");
        assertEquals(MatchLevel.fromScore(s1v2.totalScore().doubleValue()),
                s1v2.matchLevel(), "等级由总分映射(v2 口径)");
    }

    // ------------------------------------------------------------ 辅助

    private static String escape(String s) {
        return s == null ? "null" : "[" + s.replace("\t", "\\t") + "]";
    }
}