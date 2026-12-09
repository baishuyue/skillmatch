package com.dgut.skillmatch.llm;

/** AI 助手的四种任务(E.15),对应 F.3 的四套提示词模板。 */
public enum AiTask {
    MATCH_EXPLAIN("匹配解释"),
    RESUME_ADVICE("简历建议"),
    MOCK_INTERVIEW("模拟面试"),
    JOB_QA("求职问答");

    private final String label;

    AiTask(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 按枚举名解析(大小写不敏感),非法输入抛 IllegalArgumentException。 */
    public static AiTask fromName(String name) {
        return AiTask.valueOf(name.trim().toUpperCase());
    }
}