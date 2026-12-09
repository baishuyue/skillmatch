package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;

import java.util.List;

/**
 * 岗位要求快照(匹配引擎输入)。categoryName 用于经历相关性判断。
 */
public record JobRequirement(Job job, String categoryName,
                             List<JobSkill> skills, List<JobMajor> majors) {
    public JobRequirement {
        skills = List.copyOf(skills);
        majors = List.copyOf(majors);
    }

    public List<JobSkill> requiredSkills() {
        return skills.stream()
                .filter(s -> s.importance() == com.dgut.skillmatch.model.RequirementType.REQUIRED)
                .toList();
    }

    public List<JobSkill> preferredSkills() {
        return skills.stream()
                .filter(s -> s.importance() == com.dgut.skillmatch.model.RequirementType.PREFERRED)
                .toList();
    }
}