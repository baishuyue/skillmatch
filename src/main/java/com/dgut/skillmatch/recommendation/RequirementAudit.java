package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.util.JsonUtils;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Q1：生成时核对岗位明确列出的条件。只对已入榜 v3 行保存结构化快照。
 * 不依赖图谱推断“达标”；不复制姓名、学号、自评佐证、简历、实际学历或毕业年份。
 */
public record RequirementAudit(String revision, long jobId, Check education, Check graduation,
                               Check major, List<Skill> required) {
    private static final ObjectReader READER = JsonUtils.mapper().readerFor(RequirementAudit.class)
            .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

    public enum Status { MET, UNLISTED, VERIFY, CONFLICT }

    public enum Tier { DOCUMENTED, REVIEW, CONFLICT }

    public record Check(String requirement, Status status) {
        public Check {
            if (requirement == null || requirement.isBlank() || status == null) {
                throw new IllegalArgumentException("缺少核对依据");
            }
        }
    }

    /** null 是未填，不是 0 级；不使用图谱相邻技能代替明确等级。 */
    public record Skill(long id, String name, int target, Integer level, BigDecimal weight) {
        public Skill {
            if (name == null || name.isBlank() || !valid(target)
                    || (level != null && !valid(level)) || weight == null
                    || weight.compareTo(BigDecimal.ONE) < 0 || weight.compareTo(BigDecimal.valueOf(3)) > 0) {
                throw new IllegalArgumentException("技能依据无效");
            }
        }

        public boolean met() {
            return level != null && level >= target;
        }
    }

    public RequirementAudit {
        if (!"Q1".equals(revision) || education == null || graduation == null || major == null
                || major.status() == Status.CONFLICT) {
            throw new IllegalArgumentException("无法核对条件版本");
        }
        required = List.copyOf(required);
        var ids = new HashSet<Long>();
        if (required.stream().anyMatch(s -> !ids.add(s.id()))) {
            throw new IllegalArgumentException("重复的必需技能");
        }
    }

    public static RequirementAudit capture(StudentProfile profile, JobRequirement req) {
        var student = profile.student();
        var job = req.job();
        var minimum = job.educationRequirement();
        Check education = minimum == null ? new Check("未列明", Status.VERIFY)
                : minimum == EducationRequirement.ANY ? new Check("不限", Status.UNLISTED)
                : new Check(minimum.label() + "及以上", student.educationLevel() == null ? Status.VERIFY
                        : student.educationLevel().meets(minimum) ? Status.MET : Status.CONFLICT);
        Check graduation = graduation(student.graduationYear(), job.graduationYearMin(), job.graduationYearMax());
        var majors = req.majors().stream().filter(m -> m.requirementType() == RequirementType.REQUIRED)
                .sorted(Comparator.comparingLong(JobMajor::majorId)).toList();
        Check major = majors.isEmpty() ? new Check("未列必需专业", Status.UNLISTED) : new Check(
                majors.stream().map(JobMajor::majorName).collect(Collectors.joining("、")),
                majors.stream().anyMatch(m -> Objects.equals(student.majorId(), m.majorId()))
                        ? Status.MET : Status.VERIFY);
        List<Skill> skills = req.requiredSkills().stream()
                .sorted(Comparator.comparing(JobSkill::weight).reversed().thenComparingLong(JobSkill::skillId))
                .map(s -> {
                    int level = profile.levelOf(s.skillId());
                    return new Skill(s.skillId(), s.skillName(), s.minLevel(), valid(level) ? level : null, s.weight());
                }).toList();
        return new RequirementAudit("Q1", job.id(), education, graduation, major, skills);
    }

    /** 若旧字典有无效技能，不影响 v3 计算或触发推荐回退。本轮关闭可选重排。 */
    public static Optional<RequirementAudit> tryCapture(StudentProfile profile, JobRequirement req) {
        try {
            return Optional.of(capture(profile, req));
        } catch (IllegalArgumentException invalidRequirement) {
            return Optional.empty();
        }
    }

    private static boolean valid(int level) {
        return level >= 1 && level <= 5;
    }

    private static Check graduation(Integer year, Integer min, Integer max) {
        if (min == null && max == null) {
            return new Check("未列年份范围", Status.UNLISTED);
        }
        if (min != null && max != null && min > max) {
            return new Check("岗位年份范围异常", Status.VERIFY);
        }
        String period = min == null ? max + " 年及以前" : max == null ? min + " 年及以后"
                : min.equals(max) ? min + " 年" : min + " 至 " + max + " 年";
        if (year == null) {
            return new Check(period, Status.VERIFY);
        }
        boolean outside = (min != null && year < min) || (max != null && year > max);
        return new Check(period, outside ? Status.CONFLICT : Status.MET);
    }

    public long metCount() {
        return required.stream().filter(Skill::met).count();
    }

    public long unknownCount() {
        return required.stream().filter(s -> s.level() == null).count();
    }

    public Tier tier() {
        if (education.status() == Status.CONFLICT || graduation.status() == Status.CONFLICT) {
            return Tier.CONFLICT;
        }
        if (education.status() == Status.VERIFY || graduation.status() == Status.VERIFY
                || major.status() == Status.VERIFY || required.isEmpty()
                || !required.stream().allMatch(Skill::met)) {
            return Tier.REVIEW;
        }
        return Tier.DOCUMENTED;
    }

    /** 稳定分层，保留调用方给出的原始 v3 排名，不改输入或删除候选。 */
    public static <T> List<T> prioritize(List<T> ranked, Function<T, RequirementAudit> lookup) {
        return ranked.stream().sorted(Comparator.comparing(row -> lookup.apply(row).tier())).toList();
    }

    /** The shared mapper accepts numeric strings and enum ordinals. Q1 evidence must not. */
    private static boolean validShape(JsonNode node) {
        if (!node.isObject() || !"Q1".equals(node.path("revision").textValue())
                || !node.path("jobId").isIntegralNumber() || !node.path("required").isArray()) return false;
        for (String key : List.of("education", "graduation", "major")) {
            var check = node.path(key);
            if (!check.path("requirement").isTextual() || !check.path("status").isTextual()) return false;
            // valueOf only accepts exact enum names, not "0" or padded values.
            Status.valueOf(check.get("status").textValue());
        }
        for (var skill : node.get("required")) {
            var level = skill.path("level");
            if (!skill.path("id").isIntegralNumber() || !skill.path("name").isTextual()
                    || !skill.path("target").isIntegralNumber() || !skill.path("weight").isNumber()
                    || !(level.isNull() || level.isIntegralNumber())) return false;
        }
        return true;
    }

    /** 历史记录缺失、未知版本、损坏或串岗时不进行条件重排，不回查当前画像拼接历史。 */
    public static Optional<RequirementAudit> read(MatchDetail detail) {
        if (detail != null && detail.verifiedRequirements() != null) {
            var checked = detail.verifiedRequirements();
            return checked.jobId() == detail.jobId() ? Optional.of(checked) : Optional.empty();
        }
        if (detail == null || detail.insights() == null || !"3.0".equals(detail.insights().effectiveVersion())) {
            return Optional.empty();
        }
        return readStored(detail.jobId(), detail.explanationJson());
    }

    /** 从同一条已授权 match_results 记录的投影中校验 Q1，不拼装不完整的 MatchDetail。 */
    public static Optional<RequirementAudit> readStored(long jobId, String explanation) {
        if (explanation == null) return Optional.empty();
        try {
            var enhance = JsonUtils.parseTree(explanation).path("enhance");
            var node = enhance.path("requirements");
            if (!"3.0".equals(enhance.path("effectiveVersion").textValue()) || !validShape(node)) {
                return Optional.empty();
            }
            RequirementAudit audit = READER.readValue(node);
            return audit.jobId() == jobId ? Optional.of(audit) : Optional.empty();
        } catch (java.io.IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
