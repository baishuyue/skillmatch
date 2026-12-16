package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.recommendation.IntentShortlist.Band;
import com.dgut.skillmatch.recommendation.IntentShortlist.Signal;
import com.dgut.skillmatch.recommendation.IntentShortlist.Snapshot;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.RequirementAudit.Status;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * I1 空榜时的一条只读建议。输入限同次运行的完整原榜；不读取新画像，不重算推荐。
 * 岗位只为当前可核对的事项计数。涉及的岗位数绝不是完成后能进入短名单的岗位数。
 */
public final class ShortlistNext {
    private ShortlistNext() {}

    public record Row(RequirementAudit audit, Snapshot intent) {}

    /** 同样多岗位涉及某项时，优先核对基本条件和不确定信息，最后才考虑练习。 */
    public enum Kind {
        SET_CATEGORY("目标类别"), EDUCATION("学历"), GRADUATION("毕业年份"), MAJOR("专业"),
        CATEGORY("目标类别"), CITY("城市"), SALARY("薪资区间"), EMPLOYMENT("用工类型"),
        WORK_MODE("办公方式"), REQUIREMENTS("岗位任务"), ASSESS("自评"), PRACTICE("练习");

        private final String label;
        Kind(String label) { this.label = label; }
    }

    /** jobIds 是该组中这一步涉及的全部岗位，按原排名排列。非技能建议的 skillId 为 0。 */
    public record Step(Band band, Kind kind, long skillId, List<Long> jobIds, int groupSize, String message) {
        public Step {
            jobIds = List.copyOf(jobIds);
        }
    }

    private record Fact(Kind kind, long skillId) {
        Fact(Kind kind) { this(kind, 0); }
    }

    public static Optional<Step> plan(List<Row> ranked) {
        if (ranked == null || ranked.isEmpty()) return Optional.empty();
        var groups = new EnumMap<Band, List<Row>>(Band.class);
        var ranks = new HashMap<Long, Integer>();
        var skills = new HashMap<Long, Skill>();
        List<Boolean> settings = null;
        for (Row row : ranked) {
            if (row == null || row.audit() == null || row.intent() == null) return Optional.empty();
            var audit = row.audit();
            var intent = row.intent();
            if (audit.jobId() <= 0 || audit.jobId() != intent.jobId()
                    || ranks.put(audit.jobId(), ranks.size()) != null) return Optional.empty();
            // 同一份画像不可能在部分岗位指定过偏好、其他岗位却未指定，或同一技能自评不一。
            var mask = List.of(intent.category(), intent.city(), intent.salary(), intent.employment(),
                    intent.workMode()).stream().map(s -> s == Signal.NOT_SET).toList();
            if (settings != null && !settings.equals(mask)) return Optional.empty();
            settings = mask;
            for (Skill skill : audit.required()) {
                if (skill.id() <= 0) return Optional.empty();
                Skill prior = skills.putIfAbsent(skill.id(), skill);
                if (prior != null && (!prior.name().equals(skill.name())
                        || !java.util.Objects.equals(prior.level(), skill.level()))) return Optional.empty();
            }
            Band band = IntentShortlist.classify(audit, intent);
            if (band == Band.FOCUS) return Optional.empty();
            groups.computeIfAbsent(band, ignored -> new ArrayList<>()).add(row);
        }

        Band band = groups.containsKey(Band.REVIEW) ? Band.REVIEW
                : groups.containsKey(Band.OTHER) ? Band.OTHER : Band.CONFLICT;
        var candidates = groups.get(band);
        // 同方向岗位只有偏好差异时，不能让大量无关岗位挤掉这个更具体的核对机会。
        boolean sameDirection = band == Band.OTHER
                && candidates.stream().anyMatch(r -> r.intent().category() == Signal.MATCH);
        var affected = new HashMap<Fact, List<Long>>();
        for (Row row : candidates) {
            if (sameDirection && row.intent().category() != Signal.MATCH) continue;
            for (Fact fact : firstChecks(band, row)) {
                affected.computeIfAbsent(fact, ignored -> new ArrayList<>()).add(row.audit().jobId());
            }
        }
        return affected.keySet().stream().min(Comparator
                .comparingInt((Fact fact) -> affected.get(fact).size()).reversed()
                .thenComparing(Fact::kind)
                .thenComparingInt(fact -> ranks.get(affected.get(fact).getFirst()))
                .thenComparingLong(Fact::skillId))
                .map(fact -> step(band, fact, affected.get(fact), candidates.size(), skills, sameDirection));
    }

    /** 每个岗位只提取最早未决的一层。同层可有多个待核对项，不用名称合并技能。 */
    private static List<Fact> firstChecks(Band band, Row row) {
        var audit = row.audit();
        var intent = row.intent();
        var checks = new ArrayList<Fact>();
        if (band == Band.REVIEW && intent.category() == Signal.NOT_SET) {
            return List.of(new Fact(Kind.SET_CATEGORY));
        }
        if (band != Band.OTHER) {
            Status pending = band == Band.CONFLICT ? Status.CONFLICT : Status.VERIFY;
            if (audit.education().status() == pending) checks.add(new Fact(Kind.EDUCATION));
            if (audit.graduation().status() == pending) checks.add(new Fact(Kind.GRADUATION));
            if (audit.major().status() == pending) checks.add(new Fact(Kind.MAJOR));
            if (!checks.isEmpty()) return checks;
        }
        Signal pending = band == Band.OTHER ? Signal.DIFFERENT : Signal.UNKNOWN;
        if (intent.category() == pending) checks.add(new Fact(Kind.CATEGORY));
        if (intent.city() == pending) checks.add(new Fact(Kind.CITY));
        if (intent.salary() == pending) checks.add(new Fact(Kind.SALARY));
        if (intent.employment() == pending) checks.add(new Fact(Kind.EMPLOYMENT));
        if (intent.workMode() == pending) checks.add(new Fact(Kind.WORK_MODE));
        if (!checks.isEmpty()) return checks;
        if (audit.required().isEmpty()) return List.of(new Fact(Kind.REQUIREMENTS));
        boolean missing = audit.unknownCount() > 0;
        for (Skill skill : audit.required()) {
            if (missing && skill.level() == null) checks.add(new Fact(Kind.ASSESS, skill.id()));
            if (!missing && !skill.met()) checks.add(new Fact(Kind.PRACTICE, skill.id()));
        }
        return checks;
    }

    private static Step step(Band band, Fact fact, List<Long> ids, int size,
                             Map<Long, Skill> skills, boolean sameDirection) {
        String group = switch (band) {
            case REVIEW -> "还需核对";
            case OTHER -> "偏好不同";
            case CONFLICT -> "条件冲突";
            case FOCUS -> throw new IllegalArgumentException("短名单非空");
        };
        String reason = "「" + group + "」组 " + ids.size() + " / " + size + " 岗";
        if (sameDirection) reason += "方向一致，但";
        Kind kind = fact.kind();
        Skill skill = skills.get(fact.skillId());
        String text = switch (kind) {
            case SET_CATEGORY -> "缺少方向依据。先到「求职偏好」选择想做的工作，再重新生成。";
            case EDUCATION, GRADUATION, MAJOR -> kind.label + (band == Band.CONFLICT
                    ? "与当时的档案不符。对照原文查条件和例外；若确实不符，优先看岗位库里的其他机会。"
                    : "还不能确认。对照招聘原文和基本信息逐项核实，没写清的先保留待核对。");
            case CATEGORY, CITY, SALARY, EMPLOYMENT, WORK_MODE -> kind.label + (band == Band.OTHER
                    ? "与当时的偏好不同。先核对岗位原文；若这项不能让步，保留偏好，另找机会。"
                    : "信息不足。对照招聘原文和求职偏好，不能确认时不要假定符合。");
            case REQUIREMENTS -> "未列必需技能。先从招聘原文找一项日常任务和最低要求，不要据此判断没有门槛。";
            case ASSESS -> "要求「" + skill.name() + "」，生成时未填自评。回想最近一次用它做什么、哪些步骤独立完成。"
                    + "按事实自评后重新生成，不确定可留空。";
            case PRACTICE -> {
                var example = SkillTaskGuide.of(skill.name(), skill.level() + 1);
                yield "的必需技能「" + skill.name() + "」自评低于目标。下一步练习建议：" + example.work()
                        + "自查：" + example.proof();
            }
        };
        return new Step(band, kind, fact.skillId(), ids, size, reason + text);
    }
}
