package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.MatchResult;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 排序口径(A.7 / v3 设计 §5.11,2.0-3.0 全版本一致,P9 起抽为单一实现):
 * 总分 ↓ → 置信度 ↓ → 发布时间 ↓ → 岗位 id ↑。
 * 该顺序是 MMR 重排前的基线顺序;最终展示顺序(rank_no)在 v2.1/MMR 下可能与之不同。
 */
public final class MatchComparator {

    private MatchComparator() {
    }

    /** publishedAt:jobId → 发布时间(null 视为最小,与既有服务层口径一致)。 */
    public static Comparator<MatchResult> byScore(Map<Long, LocalDateTime> publishedAt) {
        return (a, b) -> {
            int c = b.totalScore().compareTo(a.totalScore());
            if (c != 0) {
                return c;
            }
            c = b.confidence().compareTo(a.confidence());
            if (c != 0) {
                return c;
            }
            LocalDateTime pb = publishedAt.getOrDefault(b.jobId(), LocalDateTime.MIN);
            LocalDateTime pa = publishedAt.getOrDefault(a.jobId(), LocalDateTime.MIN);
            c = pb.compareTo(pa);
            if (c != 0) {
                return c;
            }
            return Long.compare(a.jobId(), b.jobId());
        };
    }

    /** 无发布时间时的退化口径(总分 ↓ → 置信度 ↓ → 岗位 id ↑)。 */
    public static Comparator<MatchResult> byScore() {
        return (a, b) -> {
            int c = b.totalScore().compareTo(a.totalScore());
            if (c != 0) {
                return c;
            }
            c = b.confidence().compareTo(a.confidence());
            if (c != 0) {
                return c;
            }
            return Long.compare(a.jobId(), b.jobId());
        };
    }

    /** 发布时间快照(jobId → publishedAt,缺失/null → MIN)。 */
    public static Map<Long, LocalDateTime> publishedAtOf(Iterable<Job> jobs) {
        Map<Long, LocalDateTime> map = new LinkedHashMap<>();
        for (Job job : jobs) {
            map.put(job.id(), job.publishedAt() == null ? LocalDateTime.MIN : job.publishedAt());
        }
        return map;
    }
}