package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.StudentProfile;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static com.dgut.skillmatch.model.RequirementType.*;

/** D1 synthetic contract, frozen independently of model output. See docs/decision-contract.md. */
final class DecisionCorpus {
    private DecisionCorpus() {}

    enum Domain {
        INTERNET("互联网", "Java", "SQL"),
        ROBOTICS("机器人", "ROS 2", "嵌入式开发"),
        MANUFACTURING("制造业", "PLC", "Excel");

        final String sector, main, secondary;
        Domain(String sector, String main, String secondary) {
            this.sector = sector;
            this.main = main;
            this.secondary = secondary;
        }

        long category() {
            return 100L + ordinal();
        }
    }

    enum Profile { FULL, SPARSE, COLD, NO_INTENT }

    // Each cell fixes expected direction band, Q1 tier, advice type and required skill ID (0 = none).
    enum Answer {
        FOCUS("FOCUS", "DOCUMENTED", "PORTFOLIO", 1),
        OTHER("OTHER", "DOCUMENTED", "PORTFOLIO", 1),
        CHECK_INTENT("REVIEW", "DOCUMENTED", "PORTFOLIO", 1),
        OTHER_UNKNOWN("OTHER", "REVIEW", "VERIFY_SKILL", 1),
        CONFLICT("CONFLICT", "CONFLICT", "VERIFY_CONFLICT", 0),
        CONDITION("REVIEW", "REVIEW", "VERIFY_CONDITION", 0),
        NO_TASK("REVIEW", "REVIEW", "VERIFY_REQUIREMENTS", 0),
        UNKNOWN_A("REVIEW", "REVIEW", "VERIFY_SKILL", 1),
        UNKNOWN_B("REVIEW", "REVIEW", "VERIFY_SKILL", 2),
        UNKNOWN_C("REVIEW", "REVIEW", "VERIFY_SKILL", 3),
        UNKNOWN_D("REVIEW", "REVIEW", "VERIFY_SKILL", 4),
        PRACTICE_A("REVIEW", "REVIEW", "PRACTICE", 1),
        PRACTICE_B("REVIEW", "REVIEW", "PRACTICE", 2),
        PRACTICE_C("REVIEW", "REVIEW", "PRACTICE", 3);

        final String band, tier, action;
        final long skill;
        Answer(String band, String tier, String action, long skill) {
            this.band = band;
            this.tier = tier;
            this.action = action;
            this.skill = skill;
        }
    }

    // Explicit expected decisions in paired slates, NOT relevance labels and NOT an employer rubric.
    enum Listing {
        //                  FULL                 SPARSE                COLD                  NO_INTENT
        OTHER_ROLE        (Answer.OTHER,         Answer.OTHER,         Answer.OTHER_UNKNOWN, Answer.CHECK_INTENT),
        CONFLICT_AND_OTHER(Answer.CONFLICT,      Answer.CONFLICT,      Answer.CONFLICT,      Answer.CONFLICT),
        NO_CITY           (Answer.CHECK_INTENT,  Answer.CHECK_INTENT,  Answer.UNKNOWN_A,     Answer.CHECK_INTENT),
        EXACT             (Answer.FOCUS,         Answer.FOCUS,         Answer.UNKNOWN_A,     Answer.CHECK_INTENT),
        OTHER_CITY        (Answer.OTHER,         Answer.OTHER,         Answer.OTHER_UNKNOWN, Answer.CHECK_INTENT),
        UNDERPAY          (Answer.OTHER,         Answer.OTHER,         Answer.OTHER_UNKNOWN, Answer.CHECK_INTENT),
        HYBRID            (Answer.OTHER,         Answer.OTHER,         Answer.OTHER_UNKNOWN, Answer.CHECK_INTENT),
        FULL_TIME         (Answer.OTHER,         Answer.OTHER,         Answer.OTHER_UNKNOWN, Answer.CHECK_INTENT),
        PARTIAL_PAY       (Answer.CHECK_INTENT,  Answer.CHECK_INTENT,  Answer.UNKNOWN_A,     Answer.CHECK_INTENT),
        YEAR_MISMATCH     (Answer.CONFLICT,      Answer.CONFLICT,      Answer.CONFLICT,      Answer.CONFLICT),
        TOUCH_AND_OPTIONAL(Answer.FOCUS,         Answer.FOCUS,         Answer.UNKNOWN_A,     Answer.CHECK_INTENT),
        NEAR_MAJOR        (Answer.CONDITION,     Answer.CONDITION,     Answer.CONDITION,     Answer.CONDITION),
        REVERSED_YEARS    (Answer.CONDITION,     Answer.CONDITION,     Answer.CONDITION,     Answer.CONDITION),
        MISSING_EDUCATION (Answer.CONDITION,     Answer.CONDITION,     Answer.CONDITION,     Answer.CONDITION),
        TEXT_ONLY         (Answer.NO_TASK,       Answer.NO_TASK,       Answer.NO_TASK,       Answer.NO_TASK),
        PREFERRED_ONLY    (Answer.NO_TASK,       Answer.NO_TASK,       Answer.NO_TASK,       Answer.NO_TASK),
        TWO_REQUIRED      (Answer.FOCUS,         Answer.UNKNOWN_B,     Answer.UNKNOWN_A,     Answer.CHECK_INTENT),
        HIGHER_TARGET     (Answer.PRACTICE_A,    Answer.PRACTICE_A,    Answer.UNKNOWN_A,     Answer.PRACTICE_A),
        UNKNOWN_AND_GAP   (Answer.UNKNOWN_D,     Answer.UNKNOWN_D,     Answer.UNKNOWN_A,     Answer.UNKNOWN_D),
        WEIGHTED_GAPS     (Answer.PRACTICE_B,    Answer.UNKNOWN_B,     Answer.UNKNOWN_B,     Answer.PRACTICE_B),
        OPAQUE_SKILL      (Answer.PRACTICE_C,    Answer.UNKNOWN_C,     Answer.UNKNOWN_C,     Answer.PRACTICE_C);

        final List<Answer> answers;
        Listing(Answer full, Answer sparse, Answer cold, Answer noIntent) {
            answers = List.of(full, sparse, cold, noIntent);
        }

        private JobRequirement job(Domain domain) {
            long id = 1000 * domain.category() + ordinal();
            var job = new Job(id, "合成岗位 " + ordinal(),
                    this == OTHER_ROLE ? domain.category() + 10 : domain.category(), "模拟单位",
                    switch (this) {
                        case NO_CITY -> null;
                        case OTHER_CITY, CONFLICT_AND_OTHER -> "广州";
                        default -> " 深圳 ";
                    },
                    6000, switch (this) {
                        case PARTIAL_PAY -> null;
                        case UNDERPAY -> 7999;
                        case TOUCH_AND_OPTIONAL -> 8000;
                        default -> 9000;
                    },
                    switch (this) {
                        case MISSING_EDUCATION -> null;
                        case CONFLICT_AND_OTHER -> EducationRequirement.MASTER;
                        default -> EducationRequirement.BACHELOR;
                    },
                    this == REVERSED_YEARS ? 2029 : 2026, this == YEAR_MISMATCH ? 2026 : 2027,
                    "合成示例", this == TEXT_ONLY ? domain.main + " 等相关技能优先，要求待确认" : "",
                    switch (this) {
                        case FULL_TIME -> EmploymentType.FULL_TIME;
                        case TOUCH_AND_OPTIONAL -> EmploymentType.BOTH;
                        default -> EmploymentType.INTERNSHIP;
                    },
                    this == HYBRID ? WorkMode.HYBRID : WorkMode.REMOTE, JobStatus.PUBLISHED, "SEED", null);
            var a = new JobSkill(id, 1, domain.main, REQUIRED, 3, BigDecimal.valueOf(2));
            var hard = new JobSkill(id, 1, domain.main, REQUIRED, 4, BigDecimal.valueOf(2));
            var skills = switch (this) {
                case TEXT_ONLY -> List.<JobSkill>of();
                case PREFERRED_ONLY -> List.of(new JobSkill(id, 1, domain.main, PREFERRED, 3, BigDecimal.ONE));
                case TOUCH_AND_OPTIONAL -> List.of(a, new JobSkill(id, 4, "辅助工具", PREFERRED, 5, BigDecimal.valueOf(3)));
                case TWO_REQUIRED -> List.of(new JobSkill(id, 2, domain.secondary, REQUIRED, 3, BigDecimal.valueOf(2)), a);
                case HIGHER_TARGET -> List.of(hard);
                case UNKNOWN_AND_GAP -> List.of(hard, new JobSkill(id, 4, "辅助工具", REQUIRED, 3, BigDecimal.ONE));
                case WEIGHTED_GAPS -> List.of(hard, new JobSkill(id, 2, domain.secondary, REQUIRED, 4, BigDecimal.valueOf(3)));
                case OPAQUE_SKILL -> List.of(new JobSkill(id, 3, "专用工具·" + domain.main, REQUIRED, 4, BigDecimal.ONE));
                default -> List.of(a);
            };
            var near = new JobMajor(id, 77, "相近专业", "工科", REQUIRED);
            var majors = this == NEAR_MAJOR ? List.of(near)
                    : List.of(near, new JobMajor(id, 88, "示例专业", "工科", REQUIRED));
            return new JobRequirement(job, this == OTHER_ROLE ? "其他领域" : domain.sector, skills, majors);
        }
    }

    record Row(Domain domain, Profile profile, Listing listing, StudentProfile student, JobRequirement job,
               Answer expected) {
        String key() { return domain + "/" + profile + "/" + listing; }
    }

    static List<Row> slate(Domain domain, Profile profile) {
        long id = domain.category() * 10 + profile.ordinal();
        var person = new Student(id, id, "", "", 88L, null, EducationLevel.BACHELOR, 2027, null, false);
        int count = switch (profile) {
            case COLD -> 0;
            case SPARSE -> 1;
            default -> 3;
        };
        var skills = IntStream.rangeClosed(1, count).mapToObj(i -> new StudentSkill(id, i, 3, "")).toList();
        var preferences = profile == Profile.NO_INTENT ? null : new CareerPreference(id, domain.category(),
                "深圳", 8000, 12000, EmploymentType.INTERNSHIP, RemotePreference.REMOTE, null);
        var student = new StudentProfile(person, new Major(88L, "示例专业", "工科"),
                skills, List.of(), List.of(), List.of(), preferences);
        return Arrays.stream(Listing.values()).map(l -> new Row(domain, profile, l, student, l.job(domain),
                l.answers.get(profile.ordinal()))).toList();
    }
}
