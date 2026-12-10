package com.dgut.skillmatch.resume;

/** 简历段落类型(高级功能设计 §2.2 结构识别):六类,结构完整性按命中数/6 计。 */
public enum ResumeSection {
    EDUCATION("教育"),
    PROJECT("项目"),
    INTERNSHIP("实习"),
    SKILLS("技能"),
    CERTIFICATE("证书"),
    SUMMARY("自我评价");

    private final String label;

    ResumeSection(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}