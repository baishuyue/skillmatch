package com.dgut.skillmatch.resume;

import java.util.List;
import java.util.Set;

/**
 * 简历解析结果(高级功能设计 §2.2/§2.4):段落结构、项目/实习段落、
 * 句子列表(表达分析)、正文长度(格式分)、分点标记与抽取出的技能。
 * 纯数据记录,由 {@link ResumeParser} 产出、{@link ResumeScorer} 消费。
 */
public record ResumeDocument(
        Set<ResumeSection> sections,
        List<String> projectParagraphs,
        List<String> internshipParagraphs,
        List<String> sentences,
        int textLength,
        boolean hasBullets,
        Set<Long> extractedSkillIds,
        List<String> extractedSkillNames) {

    public ResumeDocument {
        sections = Set.copyOf(sections);
        projectParagraphs = List.copyOf(projectParagraphs);
        internshipParagraphs = List.copyOf(internshipParagraphs);
        sentences = List.copyOf(sentences);
        extractedSkillIds = Set.copyOf(extractedSkillIds);
        extractedSkillNames = List.copyOf(extractedSkillNames);
    }
}