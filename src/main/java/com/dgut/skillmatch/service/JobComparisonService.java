package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.JobComparisonDao;
import com.dgut.skillmatch.repository.JobComparisonDao.Listing;
import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.repository.JobComparisonDao.Requirement;
import com.dgut.skillmatch.repository.JobComparisonDao.Snapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 只读、自评驱动的岗位对比；不推断未填技能，也不调用推荐、意向或投递接口。 */
public final class JobComparisonService {
    private final AccessService access;
    private final JobComparisonDao dao;

    public JobComparisonService(AccessService access, ConnectionManager db) {
        this.access = access;
        this.dao = new JobComparisonDao(db);
    }

    public enum Status { MET, BELOW, UNKNOWN }

    public record SkillCheck(long skillId, String skillName, RequirementType importance,
                             int requiredLevel, Integer currentLevel, Status status) {
        private static SkillCheck check(Requirement req) {
            Integer level = req.selfRating();
            if (level != null && (level < 1 || level > 5)) {
                level = null;
            }
            return new SkillCheck(req.skillId(), req.name(), req.type(), req.threshold(), level,
                    level == null ? Status.UNKNOWN : level >= req.threshold() ? Status.MET : Status.BELOW);
        }
    }

    public record ComparedJob(Listing listing, List<SkillCheck> skills, boolean verifyMajor) {
        public long jobId() { return listing.id(); }
        public String title() { return listing.title(); }
        public String company() { return listing.company(); }
        public String city() { return listing.city(); }
        public int requiredCount() { return count(null); }
        public int metCount() { return count(Status.MET); }
        public int belowCount() { return count(Status.BELOW); }
        public int unknownCount() { return count(Status.UNKNOWN); }

        private int count(Status status) {
            return (int) skills.stream().filter(s -> s.importance() == RequirementType.REQUIRED
                    && (status == null || s.status() == status)).count();
        }
    }

    public record TrainingTarget(long skillId, String skillName, int currentLevel,
                                 int targetLevel, List<Long> jobIds) {
        public int delta() { return targetLevel - currentLevel; }
    }

    /** targets 仅统计技能差距。向用户推荐练习时，必须先通过 preparation 核对其他条件。 */
    public record Comparison(Profile profile, List<ComparedJob> jobs, List<TrainingTarget> targets) {
        public JobPreparationPlan preparation() {
            return JobPreparationPlan.build(profile, jobs);
        }
    }

    public static final class UnavailableJobsException extends ValidationException {
        private final List<Long> jobIds;

        private UnavailableJobsException(List<Long> ids) {
            super("部分岗位已下架或不存在，请重新选择。");
            jobIds = List.copyOf(ids);
        }

        public List<Long> jobIds() { return jobIds; }
    }

    /** 推荐历史可能保留已下架岗位。加入对比前重新读取在招岗位，不能沿用历史快照。 */
    public Listing published(Session session, long id) {
        access.requireRole(session, Role.STUDENT);
        if (id <= 0) {
            throw new ValidationException("请选择有效岗位");
        }
        return snapshot(session, List.of(id)).jobs().get(id);
    }

    public Comparison compare(Session session, List<Long> jobIds) {
        access.requireRole(session, Role.STUDENT);
        if (jobIds == null || jobIds.size() < 2 || jobIds.size() > 3) {
            throw new ValidationException("请选择 2–3 个岗位");
        }
        var ids = new ArrayList<>(jobIds);
        if (ids.stream().anyMatch(id -> id == null || id <= 0) || ids.stream().distinct().count() != ids.size()) {
            throw new ValidationException("请选择不同的有效岗位");
        }
        Snapshot data = snapshot(session, ids);
        List<ComparedJob> jobs = ids.stream().map(id -> new ComparedJob(data.jobs().get(id),
                data.skills().getOrDefault(id, List.of()).stream().map(SkillCheck::check).toList(),
                data.verifyMajor().contains(id))).toList();
        return new Comparison(data.profile(), jobs, targets(jobs));
    }

    private Snapshot snapshot(Session session, List<Long> ids) {
        Snapshot data = dao.read(session.userId(), ids)
                .orElseThrow(() -> new AuthorizationException("AUTH-004", "仅学生本人可对比岗位"));
        List<Long> stale = ids.stream().filter(id -> !data.jobs().containsKey(id)).toList();
        if (!stale.isEmpty()) {
            throw new UnavailableJobsException(stale);
        }
        return data;
    }

    /** 每项技能枚举能跨过的必需门槛，保留单位等级增益最大的一个目标。 */
    static List<TrainingTarget> targets(List<ComparedJob> jobs) {
        Map<Long, Map<Long, SkillCheck>> gaps = new HashMap<>();
        for (ComparedJob job : jobs) {
            for (SkillCheck skill : job.skills()) {
                if (skill.importance() == RequirementType.REQUIRED && skill.status() == Status.BELOW) {
                    gaps.computeIfAbsent(skill.skillId(), ignored -> new LinkedHashMap<>())
                            .put(job.jobId(), skill);
                }
            }
        }
        List<TrainingTarget> best = new ArrayList<>();
        for (var required : gaps.values()) {
            required.values().stream().map(SkillCheck::requiredLevel).distinct().map(target -> {
                SkillCheck skill = required.values().iterator().next();
                List<Long> ids = required.entrySet().stream()
                        .filter(entry -> entry.getValue().requiredLevel() <= target)
                        .map(Map.Entry::getKey).toList();
                return new TrainingTarget(skill.skillId(), skill.skillName(), skill.currentLevel(), target, ids);
            }).filter(goal -> goal.jobIds().size() >= 2).min(JobComparisonService::priority).ifPresent(best::add);
        }
        return best.stream().sorted(JobComparisonService::priority).limit(3).toList();
    }

    /** 使用交叉乘法精确比较 B/Δ，平局依次按受益岗位数、等级跨度、技能编号。 */
    private static int priority(TrainingTarget a, TrainingTarget b) {
        int order = Integer.compare(b.jobIds().size() * a.delta(), a.jobIds().size() * b.delta());
        if (order == 0) order = Integer.compare(b.jobIds().size(), a.jobIds().size());
        if (order == 0) order = Integer.compare(a.delta(), b.delta());
        if (order == 0) order = Long.compare(a.skillId(), b.skillId());
        return order;
    }
}
