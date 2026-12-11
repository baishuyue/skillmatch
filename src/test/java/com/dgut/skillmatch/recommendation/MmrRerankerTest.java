package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.WorkMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v2.1 MMR 多样性重排单元用例(P9 §3.2 验收二):
 * Top-1 恒不变 / Diversity@5 在堆叠同构岗位的数据上提升 / 确定性(纯函数)/
 * 平分先出现者胜(稳定口径)/ 开关关闭原样返回 / Jaccard 边界。
 * 构造数据:分数降序 [B1..B5(同类别同城市同技能,sim 互为 1)> F1 > F2(类别互异,sim 0)]。
 */
class MmrRerankerTest {

    // ------------------------------------------------------------ 合成数据

    /** 分数序:B1..B5 = 岗位 1..5(同构,sim=1),F1 = 岗位 6,F2 = 岗位 7(sim 与 B 为 0)。 */
    private static List<MatchResult> scoreSorted() {
        return new ArrayList<>(List.of(
                result(1, 90.0), result(2, 89.0), result(3, 88.0),
                result(4, 87.0), result(5, 86.0),
                result(6, 60.0), result(7, 59.0)));
    }

    /** 岗位 1..5:类别 1/东莞/Java·MySQL·Spring Boot;6:类别 2/广州/Vue·JS;7:类别 3/深圳/Py。 */
    private static Map<Long, JobRequirement> scenario() {
        Map<Long, JobRequirement> requirements = new LinkedHashMap<>();
        for (long i = 1; i <= 5; i++) {
            requirements.put(i, requirement(i, 1, "东莞", "Java", "MySQL", "Spring Boot"));
        }
        requirements.put(6L, requirement(6, 2, "广州", "Vue", "JavaScript"));
        requirements.put(7L, requirement(7, 3, "深圳", "Python", "PyTorch"));
        return requirements;
    }

    private static JobRequirement requirement(long jobId, long categoryId, String city,
                                              String... skillNames) {
        List<JobSkill> skills = new ArrayList<>();
        for (String name : skillNames) {
            skills.add(new JobSkill(1, 99, name, RequirementType.REQUIRED, 3,
                    BigDecimal.valueOf(2.0)));
        }
        List<JobMajor> majors = List.of(
                new JobMajor(1, 1, "计算机科学与技术", "计算机类", RequirementType.REQUIRED));
        return new JobRequirement(job(jobId, categoryId, city), "测试类别", skills, majors);
    }

    private static Job job(long id, long categoryId, String city) {
        return new Job(id, "测试岗位", categoryId, "测试公司", city,
                4000, 6000, EducationRequirement.BACHELOR, 2026, 2028,
                "岗位描述", "岗位职责", EmploymentType.INTERNSHIP, WorkMode.ONSITE,
                com.dgut.skillmatch.model.JobStatus.PUBLISHED, "SEED",
                LocalDateTime.of(2026, 12, 1, 9, 0));
    }

    /** 合成匹配行(MMR 只读总分与岗位 id,五维分/置信度取合法占位值)。 */
    private static MatchResult result(long jobId, double total) {
        return new MatchResult(0, 1, jobId, BigDecimal.valueOf(total),
                BigDecimal.valueOf(total), BigDecimal.valueOf(10),
                BigDecimal.valueOf(10), BigDecimal.valueOf(10),
                BigDecimal.valueOf(10), BigDecimal.valueOf(0.9),
                MatchLevel.GOOD, "[]", "[]", "{}");
    }

    private static List<Long> jobIds(List<MatchResult> list) {
        return list.stream().map(MatchResult::jobId).toList();
    }

    // ------------------------------------------------------------ 用例

    @Test
    @DisplayName("1 Top-1 恒不变:贪心首轮直接取分数第一")
    void topOneNeverChanges() {
        List<MatchResult> sorted = scoreSorted();
        MmrReranker.Reranked reranked = MmrReranker.rerank(sorted, scenario(), true);
        assertEquals(sorted.get(0).jobId(), reranked.ordered().get(0).jobId(),
                "首轮取分数 Top-1,MMR 永不改变 Top-1");
        assertTrue(reranked.applied(), "开关开启且候选 ≥ 2 → applied = true");
    }

    @Test
    @DisplayName("2 贪心序金标:B1 → F(sim=0)→ F2 → B2..B5(λ=0.7 实测推算)")
    void greedyOrderMatchesHandDerivedMmr() {
        MmrReranker.Reranked reranked = MmrReranker.rerank(scoreSorted(), scenario(), true);
        // 复算:MMR(x) = 0.7×relevance − 0.3×maxSim。
        // B2..B5 对已选 B1:maxSim=1 → 0.7r−0.3 ≈ 0.32;F1/F2 sim=0 → 0.42/0.41 先取;
        // 再回到 B 链(0.32 > 0.113 的 F2 对 F1)。逐位期望序 = [1, 6, 7, 2, 3, 4, 5]。
        assertEquals(List.of(1L, 6L, 7L, 2L, 3L, 4L, 5L), jobIds(reranked.ordered()),
                "λ=0.7 硬编码口径下的逐位贪心序(0.42/0.41 的 F 类优先于 0.32 的同构 B 类)");
        // 重排是置换:不丢岗位、不重复
        assertEquals(new HashSet<>(jobIds(scoreSorted())),
                new HashSet<>(jobIds(reranked.ordered())), "重排只是换序(不丢不重)");
    }

    @Test
    @DisplayName("3 Diversity@5 提升:同类别堆叠 → MMR 换类(1/5 → 3/5)")
    void improvesDiversityAtFive() {
        List<MatchResult> sorted = scoreSorted();
        Map<Long, JobRequirement> requirements = scenario();
        MmrReranker.Reranked reranked = MmrReranker.rerank(sorted, requirements, true);
        double before = MmrReranker.categoryDiversityAtK(sorted, requirements, 5);
        double after = MmrReranker.categoryDiversityAtK(
                reranked.ordered(), requirements, 5);
        assertEquals(1.0 / 5.0, before, 1e-9, "分数序前 5 全是类别 1(1/5,前置自检)");
        assertTrue(after > before, "Diversity@5 应提升(同构堆叠 → MMR 换类): "
                + before + " → " + after);
        assertEquals(3.0 / 5.0, after, 1e-9, "实测 3/5(前 5 含类别 1/2/3)");
    }

    @Test
    @DisplayName("4 确定性:同输入两次重排逐位一致(纯函数)")
    void deterministicAcrossCalls() {
        MmrReranker.Reranked first = MmrReranker.rerank(scoreSorted(), scenario(), true);
        MmrReranker.Reranked second = MmrReranker.rerank(scoreSorted(), scenario(), true);
        assertEquals(jobIds(first.ordered()), jobIds(second.ordered()),
                "两次调用产出逐位一致的最终展示序");
        assertEquals(first.rankBeforeMmr(), second.rankBeforeMmr(),
                "MMR 前名次映射也一致");
    }

    @Test
    @DisplayName("5 平分口径:MMR 分数相同的两候选 → 先出现者胜(稳定)")
    void tieBreaksPreferEarlierCandidate() {
        // 岗位 8 与 9:同类别/同城市/同技能(sim(8,9)=1)、总分同为 80 →
        // 对已选 {岗位 1} 的 maxSim 都是 0 → MMR 分数完全相同 → 先出现者(8)胜。
        List<MatchResult> sorted = new ArrayList<>(List.of(
                result(1, 90.0), result(8, 80.0), result(9, 80.0)));
        Map<Long, JobRequirement> requirements = new LinkedHashMap<>();
        requirements.put(1L, requirement(1, 1, "东莞", "Java", "MySQL", "Spring Boot"));
        requirements.put(8L, requirement(8, 4, "佛山", "Go", "Docker", "Kubernetes"));
        requirements.put(9L, requirement(9, 4, "佛山", "Go", "Docker", "Kubernetes"));
        MmrReranker.Reranked reranked = MmrReranker.rerank(sorted, requirements, true);
        assertEquals(List.of(1L, 8L, 9L), jobIds(reranked.ordered()),
                "8 与 9 的 MMR 分数相同(同特征同分)→ 先出现者(岗位 8)胜出");
    }

    @Test
    @DisplayName("6 开关关闭 / 候选不足 2 → 原样返回(applied=false),前名次恒等")
    void disabledOrTooFewKeepsScoreOrder() {
        List<MatchResult> sorted = scoreSorted();
        Map<Long, JobRequirement> requirements = scenario();
        MmrReranker.Reranked disabled = MmrReranker.rerank(sorted, requirements, false);
        assertFalse(disabled.applied(), "开关关闭 → applied=false");
        assertEquals(jobIds(sorted), jobIds(disabled.ordered()), "关闭时不重排(原样返回)");
        assertEquals(Map.of(1L, 1, 2L, 2, 3L, 3, 4L, 4, 5L, 5, 6L, 6, 7L, 7),
                disabled.rankBeforeMmr(), "rankBeforeMmr = 重排前的 1 基名次(恒等映射)");

        MmrReranker.Reranked enabled = MmrReranker.rerank(sorted, requirements, true);
        assertEquals(1, enabled.rankBeforeMmr().get(1L), "Top-1 的 MMR 前名次 = 1");
        assertEquals(6, enabled.rankBeforeMmr().get(6L), "F1 原分数序第 6(1 基)");

        List<MatchResult> single = List.of(result(42, 90.0));
        MmrReranker.Reranked lonely = MmrReranker.rerank(single, requirements, true);
        assertFalse(lonely.applied(), "候选不足 2 个 → 不重排");
        assertEquals(List.of(42L), jobIds(lonely.ordered()));
        assertEquals(Map.of(42L, 1), lonely.rankBeforeMmr());
    }

    @Test
    @DisplayName("7 Jaccard 边界:相同→1 / 不相交→0 / 空 or null→0 / 部分重叠→2/3")
    void jaccardSanity() {
        assertEquals(1.0, MmrReranker.jaccard(
                Set.of("a", "b"), Set.of("a", "b")), 1e-9, "相同集合 → 1");
        assertEquals(0.0, MmrReranker.jaccard(
                Set.of("a"), Set.of("b")), 1e-9, "不相交 → 0");
        assertEquals(0.5, MmrReranker.jaccard(
                Set.of("a", "b", "c"), Set.of("a", "b", "d")), 1e-9, "交 2 / 并 4 = 0.5");
        assertEquals(0.0, MmrReranker.jaccard(
                Set.of(), Set.of("a")), 1e-9, "空集 → 0");
        assertEquals(0.0, MmrReranker.jaccard(
                null, Set.of("a")), 1e-9, "null(岗位要求缺失)→ 0");
    }
}