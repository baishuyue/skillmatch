package com.dgut.skillmatch.llm;

import java.util.List;

/**
 * 提示词上下文(已脱敏):不含姓名、学号、手机号、邮箱,
 * 只含岗位、技能、项目、证书、匹配结果等结构化信息。
 * 供提示词组装(F.3)与本地降级模板(F.6)共用。
 */
public record AdviceContext(String jobTitle, String categoryName, String city,
                            String salaryText, String employmentTypeLabel,
                            String workModeLabel,
                            List<String> requiredSkills, List<String> preferredSkills,
                            List<String> studentSkills, List<String> projects,
                            List<String> internships, List<String> certificates,
                            List<String> strengths, List<String> gaps,
                            String matchSummaryText, String totalScoreText,
                            String matchLevelText, String confidenceText,
                            String educationLevelLabel, String majorName,
                            String question) {
}