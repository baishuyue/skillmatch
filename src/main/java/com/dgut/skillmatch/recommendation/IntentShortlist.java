package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.util.JsonUtils;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static com.dgut.skillmatch.recommendation.IntentShortlist.Signal.*;

/**
 * I1：在已入榜结果内按生成时记录分组；不重算分数，不根据分值猜偏好或补齐名额。
 * 偏好差异不代表不符合招聘条件。类别是短名单必需的正向依据，其他偏好只核对已填项。
 */
public final class IntentShortlist {
    private IntentShortlist() {}

    public enum Band { FOCUS, REVIEW, OTHER, CONFLICT }
    public enum Signal { MATCH, DIFFERENT, UNKNOWN, NOT_SET }

    /** 仅存核对结果，不复制期望薪资、城市、简历、备注等原始值。 */
    public record Snapshot(String revision, long jobId, Signal category, Signal city,
                           Signal salary, Signal employment, Signal workMode) {
        public Snapshot {
            if (!"I1".equals(revision) || category == null || city == null || salary == null
                    || employment == null || workMode == null) {
                throw new IllegalArgumentException("偏好核对依据缺失或版本不符");
            }
        }
    }

    private static final ObjectReader READER = JsonUtils.mapper().readerFor(Snapshot.class)
            .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .with(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

    public static Snapshot capture(StudentProfile profile, JobRequirement requirement) {
        CareerPreference pref = profile.preference();
        Job job = requirement.job();
        if (pref == null) {
            return new Snapshot("I1", job.id(), NOT_SET, NOT_SET, NOT_SET, NOT_SET, NOT_SET);
        }
        Long categoryId = pref.preferredCategoryId();
        Signal category = categoryId == null ? NOT_SET
                : categoryId <= 0 || job.categoryId() <= 0 ? UNKNOWN
                : compare(categoryId == job.categoryId());
        String city = pref.preferredCity();
        Signal location = city == null || city.isBlank() ? NOT_SET
                : job.city() == null || job.city().isBlank() ? UNKNOWN
                : compare(city.strip().equalsIgnoreCase(job.city().strip()));
        EmploymentType type = pref.employmentType();
        Signal employment = type == null || type == EmploymentType.BOTH ? NOT_SET
                : job.employmentType() == null ? UNKNOWN
                : compare(type == job.employmentType() || job.employmentType() == EmploymentType.BOTH);
        RemotePreference mode = pref.remotePreference();
        Signal office = mode == null || mode == RemotePreference.ANY ? NOT_SET
                : job.workMode() == null ? UNKNOWN : compare(mode.toWorkMode() == job.workMode());
        return new Snapshot("I1", job.id(), category, location, salary(pref, job), employment, office);
    }

    private static Signal compare(boolean same) {
        return same ? MATCH : DIFFERENT;
    }

    private static Signal salary(CareerPreference pref, Job job) {
        Integer pMin = pref.salaryMin(), pMax = pref.salaryMax();
        Integer jMin = job.salaryMin(), jMax = job.salaryMax();
        if (pMin == null && pMax == null) return NOT_SET;
        if (!validBounds(pMin, pMax) || !validBounds(jMin, jMax)) return UNKNOWN;
        // 只核对结构化元/月。即使区间不完整，已知的上限低于另一方的下限就不可能相交。
        if ((pMin != null && jMax != null && pMin > jMax)
                || (jMin != null && pMax != null && jMin > pMax)) return DIFFERENT;
        // 缺失的端点不是零或无穷大。只有两个完整闭区间才给出正向匹配依据。
        return pMin != null && pMax != null && jMin != null && jMax != null ? MATCH : UNKNOWN;
    }

    private static boolean validBounds(Integer min, Integer max) {
        return validBound(min) && validBound(max) && (min == null || max == null || min <= max);
    }

    private static boolean validBound(Integer value) {
        return value == null || (value >= 0 && value <= 1_000_000);
    }

    public static Band classify(RequirementAudit audit, Snapshot intent) {
        if (audit.jobId() != intent.jobId()) {
            throw new IllegalArgumentException("两份核对依据不属于同一岗位");
        }
        var tier = audit.tier();
        if (tier == RequirementAudit.Tier.CONFLICT) return Band.CONFLICT;
        var signals = List.of(intent.category(), intent.city(), intent.salary(),
                intent.employment(), intent.workMode());
        if (signals.contains(DIFFERENT)) return Band.OTHER;
        if (tier == RequirementAudit.Tier.REVIEW || intent.category() != MATCH
                || signals.contains(UNKNOWN)) return Band.REVIEW;
        return Band.FOCUS;
    }

    public record Result<T>(List<T> focus, List<T> review, List<T> other, List<T> conflict) {
        public Result {
            focus = List.copyOf(focus);
            review = List.copyOf(review);
            other = List.copyOf(other);
            conflict = List.copyOf(conflict);
        }
    }

    /** 输入须为同一次运行的原始排名；仅按桶分派一次，桶内保留原先所有同分规则。 */
    public static <T> Result<T> partition(List<T> ranked, Function<T, RequirementAudit> checks,
                                         Function<T, Snapshot> intents) {
        var focus = new ArrayList<T>();
        var review = new ArrayList<T>();
        var other = new ArrayList<T>();
        var conflict = new ArrayList<T>();
        for (T row : ranked) {
            switch (classify(checks.apply(row), intents.apply(row))) {
                case FOCUS -> focus.add(row);
                case REVIEW -> review.add(row);
                case OTHER -> other.add(row);
                case CONFLICT -> conflict.add(row);
            }
        }
        return new Result<>(focus, review, other, conflict);
    }

    /** 只认绑定到同一岗位的 v3 快照；读失败不得对历史行推测当前偏好。 */
    public static Optional<Snapshot> read(MatchDetail detail) {
        if (detail != null && detail.verifiedIntent() != null) {
            var checked = detail.verifiedIntent();
            return checked.jobId() == detail.jobId() ? Optional.of(checked) : Optional.empty();
        }
        if (!"3.0".equals(detail.insights().effectiveVersion())) return Optional.empty();
        try {
            var node = JsonUtils.parseTree(detail.explanationJson()).path("enhance").path("intent");
            if (!node.isObject() || !node.path("jobId").isIntegralNumber()) return Optional.empty();
            Snapshot intent = READER.readValue(node);
            return intent.jobId() == detail.jobId() ? Optional.of(intent) : Optional.empty();
        } catch (java.io.IOException | IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
