package com.dgut.skillmatch.ltr;

import java.util.List;

/**
 * v4.0 特征 schema(设计 §4.2):35 维、顺序固定、全部数值归一化到 [0,1]。
 * 模型文件的 featureNames 必须与本列表逐位一致(加载时校验,防"训练/推理"特征错位)。
 */
public final class FeatureSchema {

    /** 特征版本(写入模型文件)。 */
    public static final String VERSION = "4.0";

    /** 35 维特征名,顺序即特征向量下标。 */
    public static final List<String> NAMES = List.of(
            // A. 技能匹配(10)
            "required_coverage", "preferred_coverage", "weighted_coverage",
            "graph_affinity", "graph_coverage", "core_gap_count", "gap_count",
            "skill_gap_ratio", "graph_distance", "skill_match_count",
            // B. 求职意向(5)
            "category_match", "city_match", "salary_overlap", "employment_match", "remote_match",
            // C. 背景匹配(4)
            "major_match", "education_meet", "graduation_match", "major_category_match",
            // D. 经历匹配(5)
            "related_project_count", "related_internship_count", "project_quality",
            "experience_diversity", "certificate_count",
            // E. 成长潜力(4)
            "skill_breadth", "avg_skill_level", "profile_completeness", "preference_completeness",
            // F. 文本与行为(5)
            "text_similarity", "job_popularity", "job_freshness",
            "job_required_count", "job_preferred_count",
            // G. 学生画像规模(2)
            "student_skill_count", "student_experience_count");

    /** 特征维度(= 35)。 */
    public static final int SIZE = NAMES.size();

    private FeatureSchema() {
    }

    /** 特征名 → 下标(未知名返回 -1)。 */
    public static int indexOf(String name) {
        return NAMES.indexOf(name);
    }
}
