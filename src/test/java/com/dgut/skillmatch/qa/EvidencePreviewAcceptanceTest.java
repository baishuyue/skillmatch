package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.recommendation.EvidenceRanker;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Range;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.model.RequirementType.PREFERRED;
import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static org.junit.jupiter.api.Assertions.*;

/** E1 黑盒：直接枚举自评和门槛，不复制计算公式、打分函数或使用业务金标。 */
class EvidencePreviewAcceptanceTest {
    @Test
    void everyLegalCompletionWithinBoundsAndIncreasingAReportedLevelNeverLowersScore() {
        // 25 个双技能岗位；对每个岗位穷举两个自评 + 一个优先项的全部 125 种填法。
        List<Opening> jobs = new ArrayList<>();
        for (int a = 1; a <= 5; a++) {
            for (int b = 1; b <= 5; b++) {
                long id = a * 10L + b;
                jobs.add(new Opening(id, "测试岗位", "甲", List.of(
                        new JobSkill(id, 1, "A", REQUIRED, a, BigDecimal.ONE),
                        new JobSkill(id, 2, "B", REQUIRED, b, BigDecimal.valueOf(3)),
                        new JobSkill(id, 3, "C", PREFERRED, 4, BigDecimal.valueOf(2)))));
            }
        }
        var cold = EvidenceRanker.rank(Map.of(3L, 5), jobs);
        assertEquals(25, cold.size());
        assertTrue(cold.stream().allMatch(r -> r.range().isEmpty()));
        assertEquals(cold, EvidenceRanker.rank(Map.of(3L, 5), jobs.reversed()));

        var scores = new double[6][6][6][56];
        for (int a = 1; a <= 5; a++) {
            var partial = index(Map.of(1L, a), jobs);
            for (int b = 1; b <= 5; b++) {
                for (int preferred = 1; preferred <= 5; preferred++) {
                    var filled = index(Map.of(1L, a, 2L, b, 3L, preferred), jobs);
                    for (var job : jobs) {
                        long id = job.jobId();
                        Range bounds = partial.get(id);
                        Range result = filled.get(id);
                        assertEquals(result.lower(), result.upper());
                        assertTrue(bounds.lower() <= result.lower() && result.upper() <= bounds.upper());
                        int i = Math.toIntExact(id);
                        scores[a][b][preferred][i] = result.lower();
                        assertTrue(scores[a - 1][b][preferred][i] <= result.lower());
                        assertTrue(scores[a][b - 1][preferred][i] <= result.lower());
                        assertTrue(scores[a][b][preferred - 1][i] <= result.lower());
                        boolean complete = a >= id / 10 && b >= id % 10;
                        assertTrue(complete ? result.lower() >= 95 : result.upper() <= 94);
                    }
                }
            }
        }
    }

    private Map<Long, Range> index(Map<Long, Integer> levels, List<Opening> jobs) {
        var rows = EvidenceRanker.rank(levels, jobs);
        assertEquals(jobs.size(), rows.size());
        Map<Long, Range> values = new HashMap<>();
        for (var row : rows) {
            assertNull(values.put(row.opening().jobId(), row.range().orElseThrow()));
        }
        return values;
    }
}
