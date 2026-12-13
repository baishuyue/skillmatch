package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.dgut.skillmatch.recommendation.MatchEngine.safe;

/**
 * 单次推荐的证据快照。只处理岗位相关的字段，不从公司名、学生名或其他个人信息猜技能。
 * 一项技能重复出现不会重复向个人化向量加权，项目/实习的相关性按段数统计。
 */
record ProfileEvidence(List<Set<Long>> projects, List<Internship> internships) {
    record Internship(Experience experience, Set<Long> titleSkills, Set<Long> descriptionSkills) {
        boolean related(JobRequirement job) {
            String title = safe(experience.position());
            String category = safe(job.categoryName());
            if (!category.isBlank() && title.contains(MatchEngine.categoryKeyword(category))) {
                return true;
            }
            return job.skills().stream().anyMatch(s -> titleSkills.contains(s.skillId())
                    || s.importance() == RequirementType.REQUIRED && descriptionSkills.contains(s.skillId()));
        }
    }

    static ProfileEvidence extract(StudentProfile profile, SkillMentionIndex index) {
        return new ProfileEvidence(
                profile.projects().stream().map(p -> index.scan(p.techStack())).toList(),
                profile.experiences().stream().map(e ->
                        new Internship(e, index.scan(e.position()), index.scan(e.description()))).toList());
    }

    Set<Long> projectSkills() {
        Set<Long> result = new LinkedHashSet<>();
        projects.forEach(result::addAll);
        return result;
    }

    Set<Long> internshipSkills() {
        Set<Long> result = new LinkedHashSet<>();
        internships.forEach(i -> result.addAll(i.descriptionSkills()));
        return result;
    }

    String describe(JobRequirement job) {
        String projectsText = namedSkills(job, projectSkills());
        String internshipText = namedSkills(job, internshipSkills());
        if (projectsText.isEmpty() && internshipText.isEmpty()) {
            return "";
        }
        return (projectsText.isEmpty() ? "" : " 项目技术栈提及：" + projectsText + "。")
                + (internshipText.isEmpty() ? "" : " 实习描述提及：" + internshipText + "。")
                + "文本提及只作关联线索，不代替技能等级。";
    }

    private static String namedSkills(JobRequirement job, Set<Long> mentions) {
        return job.skills().stream().filter(s -> mentions.contains(s.skillId()))
                .map(JobSkill::skillName).distinct().limit(5).collect(Collectors.joining("、"));
    }

    MatchEngine.ExperienceEvidence forJob(JobRequirement job) {
        long relatedProjects = projects.stream()
                .filter(p -> job.skills().stream().map(JobSkill::skillId).anyMatch(p::contains))
                .count();
        List<String> relatedInternships = internships.stream()
                .filter(i -> i.related(job))
                .map(i -> safe(i.experience().company()) + " " + safe(i.experience().position()))
                .toList();
        return new MatchEngine.ExperienceEvidence(relatedProjects, relatedInternships);
    }
}
