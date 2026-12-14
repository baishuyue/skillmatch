package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.recommendation.EvidenceRanker.Assessment;
import com.dgut.skillmatch.recommendation.EvidenceRanker.State;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.dgut.skillmatch.model.RequirementType.REQUIRED;

/**
 * 一次 E1 预览的补评试算。只增加评分依据，不推荐修改已填等级。
 * 最多两题，按能额外评分的岗位数精确选择，不按岗位分数挑题。
 */
public final class EvidenceTrial {
    public record Prompt(long id, String name) {
    }

    private record Gap(long jobId, int needed, List<Long> unknown) {
    }

    /** 一题用相同 ID 表示；两题按 ID 升序保存。 */
    private record Choice(int gain, long first, long second) {
        private static final Comparator<Choice> ORDER = Comparator.comparingInt(Choice::gain).reversed()
                .thenComparing(c -> c.first != c.second)
                .thenComparingLong(Choice::first).thenComparingLong(Choice::second);

        Choice consider(int count, long a, long b) {
            if (count < gain || count == 0) {
                return this;
            }
            var other = new Choice(count, Math.min(a, b), Math.max(a, b));
            return ORDER.compare(other, this) < 0 ? other : this;
        }

        boolean covers(Gap gap) {
            int hits = gap.unknown().contains(first) ? 1 : 0;
            if (first != second && gap.unknown().contains(second)) {
                hits++;
            }
            return hits >= gap.needed();
        }
    }

    private final List<Assessment> baseline;
    private final List<Prompt> prompts;
    private final List<Long> targets;

    private EvidenceTrial(List<Assessment> baseline, List<Prompt> prompts, List<Long> targets) {
        this.baseline = List.copyOf(baseline);
        this.prompts = List.copyOf(prompts);
        this.targets = List.copyOf(targets);
    }

    public List<Assessment> baseline() {
        return baseline;
    }

    public List<Prompt> prompts() {
        return prompts;
    }

    /** 两题均填或唯一一题已填时，新增有足够评分依据的岗位 ID。 */
    public List<Long> targets() {
        return targets;
    }

    /** 仅用于有必需项的岗位；未列必需项的岗位无法通过补评打分。 */
    public static int remaining(Assessment row) {
        return Math.max(0, row.unknown() - row.required() / 2);
    }

    public static EvidenceTrial from(List<Assessment> rows) {
        Map<Long, String> names = new HashMap<>();
        List<Gap> gaps = new ArrayList<>();
        for (var row : rows) {
            int needed = remaining(row);
            if (needed == 0 || needed > 2) {
                continue;
            }
            List<Long> unknown = new ArrayList<>();
            for (var check : row.checks()) {
                var requirement = check.requirement();
                if (requirement.importance() == REQUIRED && check.state() == State.UNKNOWN) {
                    unknown.add(requirement.skillId());
                    names.put(requirement.skillId(), requirement.skillName());
                }
            }
            gaps.add(new Gap(row.opening().jobId(), needed, unknown));
        }
        Choice best = bestChoice(gaps);
        if (best.gain() == 0) {
            return new EvidenceTrial(rows, List.of(), List.of());
        }
        var prompts = List.of(best.first(), best.second()).stream().distinct()
                .map(id -> new Prompt(id, names.get(id))).toList();
        var jobs = gaps.stream().filter(best::covers).map(Gap::jobId).sorted().toList();
        return new EvidenceTrial(rows, prompts, jobs);
    }

    /**
     * 单题得分 = 还差一项的岗位数。两题总分 = 两个单题得分之和
     * − 共同命中的一项缺口 + 共同命中的两项缺口。
     * 对固定第一题，只为共同出现的第二题暂存修正，其他题只需取单题得分最高、ID 最小者。
     * 避免构造技能全集的平方矩阵。若各岗有 u 个未知项，时间 O(S log S + Σu²)，空间 O(S + Σu)。
     */
    private static Choice bestChoice(List<Gap> gaps) {
        Map<Long, List<Gap>> index = new HashMap<>();
        Map<Long, Integer> singles = new HashMap<>();
        for (var gap : gaps) {
            for (long id : gap.unknown()) {
                index.computeIfAbsent(id, k -> new ArrayList<>()).add(gap);
                singles.merge(id, gap.needed() == 1 ? 1 : 0, Integer::sum);
            }
        }
        var order = singles.keySet().stream().sorted(Comparator.<Long>comparingInt(singles::get)
                .reversed().thenComparingLong(Long::longValue)).toList();
        Choice best = new Choice(0, 0, 0);
        for (long a : order) {
            int one = singles.get(a);
            best = best.consider(one, a, a);
            Map<Long, Integer> shared = new HashMap<>();
            for (var gap : index.get(a)) {
                for (long b : gap.unknown()) {
                    shared.merge(b, gap.needed() == 1 ? -1 : 1, Integer::sum);
                }
            }
            for (var entry : shared.entrySet()) {
                long b = entry.getKey();
                if (a < b) {
                    best = best.consider(one + singles.get(b) + entry.getValue(), a, b);
                }
            }
            for (long b : order) {
                if (!shared.containsKey(b)) { // a 本身一定出现在 shared 中。
                    best = best.consider(one + singles.get(b), a, b);
                    break;
                }
            }
        }
        return best;
    }

    /** 每次独立地从原快照出发，允许只答一题。空输入即撤回，绝不填补其他未知项。 */
    public List<Assessment> preview(Map<Long, Integer> supplied) {
        if (supplied.isEmpty()) {
            return baseline;
        }
        Map<Long, Integer> levels = new HashMap<>();
        supplied.forEach((id, level) -> {
            if (level == null || level < 1 || level > 5
                    || prompts.stream().noneMatch(p -> Objects.equals(p.id(), id))) {
                throw new IllegalArgumentException("只能为本轮提示的未填技能填写 1–5 级自评");
            }
            levels.put(id, level);
        });
        for (var row : baseline) {
            for (var check : row.checks()) {
                if (check.level() != null) {
                    levels.put(check.requirement().skillId(), check.level());
                }
            }
        }
        return EvidenceRanker.rank(levels, baseline.stream().map(Assessment::opening).toList());
    }
}
