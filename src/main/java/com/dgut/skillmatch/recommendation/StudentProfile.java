package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;

import java.util.List;
import java.util.Optional;

/**
 * 学生画像快照(匹配引擎输入,与 ProfileHasher 的哈希口径一致)。
 * major 允许为空(未设置专业的学生按专业不匹配计分)。
 */
public record StudentProfile(Student student, Major major,
                              List<StudentSkill> skills, List<Project> projects,
                              List<Experience> experiences, List<Certificate> certificates,
                              CareerPreference preference) {
    public StudentProfile {
        skills = List.copyOf(skills);
        projects = List.copyOf(projects);
        experiences = List.copyOf(experiences);
        certificates = List.copyOf(certificates);
    }

    /** 学生该技能的等级;0 表示未掌握该技能。 */
    public int levelOf(long skillId) {
        return skills.stream()
                .filter(s -> s.skillId() == skillId)
                .mapToInt(StudentSkill::level)
                .findFirst()
                .orElse(0);
    }

    public Optional<StudentSkill> skillOf(long skillId) {
        return skills.stream().filter(s -> s.skillId() == skillId).findFirst();
    }
}