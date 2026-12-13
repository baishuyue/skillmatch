package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.dgut.skillmatch.model.RequirementType.REQUIRED;

/**
 * E1：给学生的技能自评试排。只比较结构化等级和当时的已发布岗位快照，
 * 不把缺省等级当成能力不足，不从履历、图谱或互动推断等级。见 docs/e1-preregistration.md。
 */
public final class EvidenceRanker {
    private EvidenceRanker() {
    }

    /** 岗位和公司名称仅供展示。要求按稳定顺序累计，避免输入顺序造成浮点漂移。 */
    public record Opening(long jobId, String title, String companyName, List<JobSkill> skills) {
        public Opening {
            Set<Long> seen = new HashSet<>();
            for (JobSkill s : skills) {
                if (s.jobId() != jobId || !seen.add(s.skillId()) || s.importance() == null
                        || !validLevel(s.minLevel()) || s.weight() == null
                        || s.weight().doubleValue() < 1 || s.weight().doubleValue() > 3) {
                    throw new IllegalArgumentException("岗位技能要求无效或重复");
                }
            }
            skills = skills.stream().sorted(Comparator.comparing(JobSkill::importance)
                    .thenComparingLong(JobSkill::skillId)).toList();
        }
    }

    public enum State { MET, BELOW, UNKNOWN }

    /** level 为 null 代表没有有效的自评，不用 0 级伪装。 */
    public record Check(JobSkill requirement, Integer level, double weight) {
        public State state() {
            if (level == null) {
                return State.UNKNOWN;
            }
            return level >= requirement.minLevel() ? State.MET : State.BELOW;
        }

        private double ratio(double unknownRatio) {
            return level == null ? unknownRatio : Math.min(1.0, (double) level / requirement.minLevel());
        }
    }

    /** 未填项暂不计入 / 假设未填项都达标，均保留已填等级。不是概率区间。 */
    public record Range(double lower, double upper) {
    }

    /** required、met、unknown 仅计必需项。range 为空表示不打分，岗位仍然可以查看。 */
    public record Assessment(Opening opening, List<Check> checks, int required,
                             int met, int unknown, Optional<Range> range) {
        public Assessment {
            checks = List.copyOf(checks);
        }

        private double floor() {
            return range.map(Range::lower).orElse(-1.0);
        }

        private long widthTenths() {
            return range.map(r -> Math.round(10 * (r.upper() - r.lower()))).orElse(0L);
        }
    }

    private record Term(RequirementType importance, long skillId) {
        Term(JobSkill s) {
            this(s.importance(), s.skillId());
        }
    }

    /** 同一岗位全量快照只统计一次文档频率。输入等级字典仅属于当前学生。 */
    public static List<Assessment> rank(Map<Long, Integer> levels, List<Opening> jobs) {
        Map<Term, Integer> frequency = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        for (Opening job : jobs) {
            if (!ids.add(job.jobId())) {
                throw new IllegalArgumentException("岗位重复");
            }
            for (JobSkill skill : job.skills()) {
                frequency.merge(new Term(skill), 1, Integer::sum);
            }
        }
        return jobs.stream().map(job -> assess(job, levels, jobs.size(), frequency))
                .sorted(Comparator.comparingDouble(Assessment::floor).reversed()
                        .thenComparingLong(Assessment::widthTenths)
                        .thenComparingLong(a -> a.opening().jobId()))
                .toList();
    }

    private static Assessment assess(Opening job, Map<Long, Integer> levels, int size,
                                     Map<Term, Integer> frequency) {
        List<Check> checks = new ArrayList<>(job.skills().size());
        int required = 0;
        int met = 0;
        int unknown = 0;
        for (JobSkill skill : job.skills()) {
            int df = frequency.get(new Term(skill));
            double idf = Math.min(1.5, 1 + Math.log((size + 1.0) / (df + 1.0)));
            Integer level = levels.get(skill.skillId());
            Check check = new Check(skill, validLevel(level) ? level : null,
                    skill.weight().doubleValue() * idf);
            checks.add(check);
            if (skill.importance() == REQUIRED) {
                required++;
                if (check.state() == State.MET) {
                    met++;
                } else if (check.state() == State.UNKNOWN) {
                    unknown++;
                }
            }
        }
        Optional<Range> range = required == 0 || 2 * unknown > required
                ? Optional.empty() : Optional.of(new Range(score(checks, 0), score(checks, 1)));
        return new Assessment(job, checks, required, met, unknown, range);
    }

    private static boolean validLevel(Integer level) {
        return level != null && level >= 1 && level <= 5;
    }

    /** 必需项有缺口时，最小达成比不超过 4/5，优先项即使全部达标也不能抹掉差距。 */
    private static double score(List<Check> checks, double unknownRatio) {
        double required = 0;
        double requiredWeight = 0;
        double weakest = 1;
        double preferred = 0;
        double preferredWeight = 0;
        for (Check check : checks) {
            double ratio = check.ratio(unknownRatio);
            if (check.requirement().importance() == REQUIRED) {
                required += ratio * check.weight();
                requiredWeight += check.weight();
                weakest = Math.min(weakest, ratio);
            } else {
                preferred += ratio * check.weight();
                preferredWeight += check.weight();
            }
        }
        double core = 65 * (required / requiredWeight) + 30 * weakest;
        double total = preferredWeight == 0 ? core / 0.95 : core + 5 * (preferred / preferredWeight);
        return Math.round(total * 10) / 10.0;
    }
}
