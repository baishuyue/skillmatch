package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.ltr.FeatureExtractor;
import com.dgut.skillmatch.ltr.FeatureSchema;
import com.dgut.skillmatch.ltr.LtrModel;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 小型对照题。固定除技能外的岗位条件，不使用录取结果或身份属性作为标签。 */
class EvidenceRankingTest {
    private static final SkillGraph GRAPH = SkillGraph.builder()
            .addSkill(1, "Java").addSkill(2, "JavaScript").addSkill(3, "C").addSkill(4, "C++")
            .addSkill(5, "Go").addSkill(6, "Django").addSkill(7, "MySQL").addSkill(8, "SQL")
            .addSkill(9, "Node.js").addSkill(10, "Spring Boot").addSkill(11, "CI/CD")
            .addSkill(12, "Kubernetes").addSkill(13, "SQL优化")
            .addAlias("golang", 5).addAlias("SpringBoot", 10)
            .addAlias("K8S", 12).addAlias("JS", 2).build();
    private static final GraphMatchEngine ENGINE = new GraphMatchEngine(
            GRAPH, 0.85, 50, 1e-6, 0.3, Map.of(), Map.of());
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 12, 0);

    private static StudentProfile profile(String stack, String description, StudentSkill... skills) {
        Student student = new Student(1, 1, "001", "匿名", 1L, "", EducationLevel.BACHELOR,
                2028, "", true);
        List<Project> projects = stack == null ? List.of() : List.of(
                new Project(1, 1, "示例", "开发", stack, "项目说明", null, null, null));
        List<Experience> experiences = description == null ? List.of() : List.of(
                new Experience(1, 1, "示例公司", "实习生", null, null, description));
        return new StudentProfile(student, null, List.of(skills), projects, experiences,
                List.of(), null);
    }

    private static JobSkill skill(long id, int level, int weight) {
        return new JobSkill(1, id, GRAPH.skillName(id), RequirementType.REQUIRED,
                level, BigDecimal.valueOf(weight));
    }

    private static JobRequirement requirement(JobSkill... skills) {
        Job job = new Job(1, "技术岗位", 1, "示例公司", "广州", 4000, 6000,
                EducationRequirement.ANY, null, null, "", "", EmploymentType.INTERNSHIP,
                WorkMode.ONSITE, JobStatus.PUBLISHED, "TEST", NOW);
        return new JobRequirement(job, "软件开发", List.of(skills), List.of());
    }

    @ParameterizedTest
    @CsvSource({
            "参与JavaScript开发, 2, 1",
            "熟悉JavaScript和前端框架, 2, 3",
            "采用Django开发, 6, 5",
            "使用MySQL建表, 7, 8",
            "使用C++编码, 4, 3",
            "维护Node.js服务, 9, 2",
            "部署Ｋ８Ｓ集群, 12, 1",
            "参与SQL优化, 13, 8",
            "使用ＧｏＬａｎｇ, 5, 3"
    })
    void internshipRanksMentionAboveSubstringOrUnrelatedJob(String description, long correct, long other) {
        StudentProfile student = profile(null, description);
        var prepared = ENGINE.prepare(student);
        var actual = prepared.compute(0, 1, requirement(skill(correct, 3, 2)));
        var decoy = prepared.compute(0, 1, requirement(skill(other, 3, 2)));
        assertTrue(actual.totalScore().compareTo(decoy.totalScore()) > 0);
        assertEquals(4, actual.experienceScore().doubleValue());
        assertEquals(2, decoy.experienceScore().doubleValue());
        assertEquals(Set.of(correct), ENGINE.personalization(student).keySet());
        assertTrue(JsonUtils.readMap(actual.explanationJson()).containsKey("relatedExperience"));
        assertFalse(JsonUtils.readMap(decoy.explanationJson()).containsKey("relatedExperience"));
        assertEquals(0, student.levelOf(correct), "仅文本提及，不凭空补技能等级");
        assertFalse(actual.explanationJson().contains(description), "不输出实习描述原文");
    }

    @Test
    void compoundProjectAndAliasAreNeitherSplitNorDoubleCounted() {
        var student = profile("Spring Boot、CI/CD；SpringBoot Spring-Boot, Ｋ８Ｓ", "K8S k8s");
        var vector = ENGINE.personalization(student);
        assertEquals(Set.of(10L, 11L, 12L), vector.keySet());
        assertEquals(0.25, vector.get(10L));
        assertEquals(0.25, vector.get(11L));
        assertEquals(0.4, vector.get(12L), 1e-9);
        var result = ENGINE.compute(0, 1, student, requirement(skill(11, 3, 2)));
        assertTrue(result.explanationJson().contains("项目技术栈提及：CI/CD"));
        assertEquals(5.5, result.experienceScore().doubleValue());
    }

    @Test
    void undocumentedSkillIsNotInferredFromFragments() {
        var index = new SkillMentionIndex(GRAPH);
        assertEquals(Set.of(), index.scan("C#、NoSQL、JavaFX、Mango、CSS、page.js"));
        assertEquals(Set.of(3L, 4L, 1L, 7L), index.scan("C/C++，Java+MySQL。"));
        assertEquals(Set.of(), index.scan(null));
        assertEquals(Set.of(), index.scan("   "));
        var collisions = SkillGraph.builder().addSkill(1, "A").addSkill(2, "Ａ").build();
        assertTrue(new SkillMentionIndex(collisions).scan("A").isEmpty());
    }

    @Test
    void samePreparedSnapshotAsIndependentCallsAndNoCrossStudentState() {
        var js = profile("Spring Boot", "JS");
        var java = profile("Java", null);
        var jsSnapshot = ENGINE.prepare(js);
        var javaSnapshot = ENGINE.prepare(java);
        for (long id : GRAPH.skillIds()) {
            var job = requirement(skill(id, 3, 2));
            assertEquals(ENGINE.compute(0, 1, js, job), jsSnapshot.compute(0, 1, job));
            assertEquals(ENGINE.compute(0, 2, java, job), javaSnapshot.compute(0, 2, job));
            assertEquals(ENGINE.breakdown(js, job), jsSnapshot.breakdown(job));
            assertEquals(CounterfactualAnalyzer.analyze(js, job, p -> ENGINE.totalScoreOf(p, job), 5),
                    jsSnapshot.counterfactuals(job, 5));
        }
    }

    @Test
    void allGapsAreComparedBeforeLimitAndTiesAreStable() {
        var job = requirement(skill(1, 3, 3), skill(2, 3, 2), skill(3, 3, 1));
        var student = profile(null, null);
        var result = CounterfactualAnalyzer.analyze(student, job,
                p -> p.levelOf(1) + 2 * p.levelOf(2) + 2 * p.levelOf(3), 1);
        assertEquals(1, result.size());
        assertEquals("JavaScript", result.getFirst().skill());
        assertEquals(6.0, result.getFirst().delta());
        assertTrue(CounterfactualAnalyzer.analyze(student, job,
                p -> { throw new AssertionError("上限为零无需打分"); }, 0).isEmpty());
    }

    @Test
    void predictedGainUsesRoundedDisplayScores() {
        var job = requirement(skill(1, 3, 3));
        var student = profile(null, null);
        var result = CounterfactualAnalyzer.analyze(student, job,
                p -> p.levelOf(1) == 0 ? 62.049 : 62.051, 1);
        assertEquals(62.1, result.getFirst().predictedScore());
        assertEquals(0.1, result.getFirst().delta());
        assertTrue(CounterfactualAnalyzer.analyze(student, job,
                p -> p.levelOf(1) == 0 ? 62.051 : 62.149, 1).isEmpty());
    }

    @Test
    void advancedCandidateCanTakeAnActualNextStep() {
        var job = requirement(skill(1, 5, 3));
        for (int current : List.of(3, 4)) {
            StudentProfile student = profile(null, null, new StudentSkill(1, 1, current, null));
            var prepared = ENGINE.prepare(student);
            MatchResult match = prepared.compute(0, 1, job);
            assertTrue(match.gapsJson().contains("Java"));
            var step = prepared.counterfactuals(job, 1).getFirst();
            assertEquals(current + 1, step.toLevel());
            assertEquals(ENGINE.totalScoreOf(CounterfactualAnalyzer.withLevel(student, 1, current + 1),
                    job), step.predictedScore());
            assertTrue(step.delta() > 0);
        }
    }

    @Test
    void penaltyCannotPushTotalBelowZero() {
        StudentProfile base = profile(null, null);
        CareerPreference preference = new CareerPreference(1, 2L, "深圳", 12000, 18000,
                EmploymentType.FULL_TIME, RemotePreference.REMOTE, null);
        var student = new StudentProfile(base.student(), null, List.of(), List.of(), List.of(),
                List.of(), preference);
        var job = new Job(1, "数据", 1, "匿名", "杭州", 3000, 4000, EducationRequirement.DOCTOR,
                2024, 2025, "", "", EmploymentType.INTERNSHIP, WorkMode.ONSITE, JobStatus.PUBLISHED,
                "TEST", NOW);
        var req = new JobRequirement(job, "数据", List.of(skill(1, 4, 3)), List.of());
        var result = ENGINE.compute(0, 1, student, req);
        assertEquals(0.0, result.totalScore().doubleValue());
        assertEquals(0.0, ENGINE.totalScoreOf(student, req));
        assertTrue(result.explanationJson().contains("岗位条件扣 10 分"));
    }

    @Test
    void v4WhatIfRefreshesGraphForNewSkillInsteadOfKeepingOldProfileAffinity() {
        var student = profile(null, null, new StudentSkill(1, 1, 3, null));
        var req = requirement(skill(2, 3, 2));
        double[] weights = new double[FeatureSchema.SIZE];
        weights[FeatureSchema.indexOf("graph_affinity")] = 1;
        var model = new LtrModel("test", FeatureSchema.VERSION, FeatureSchema.NAMES, weights,
                0, 1, 0, "test", Map.of());
        FeatureExtractor extractor = new FeatureExtractor(ENGINE.affinity(student), GRAPH, Map.of(), NOW);
        var ltr = new LtrMatchEngine(model, extractor);
        assertEquals(50, ltr.totalScoreOf(student, req));
        assertTrue(ltr.counterfactuals(student, req, null, 1).isEmpty());
        var item = ltr.counterfactuals(student, req, ENGINE, 1).getFirst();
        // JavaScript 亲和从 0 到 1，sigmoid(1) * 100 = 73.1058…
        assertEquals(73.1, item.predictedScore());
        assertEquals(23.1, item.delta());
    }
}
