package com.dgut.skillmatch.recommendation;

/** 全局推荐策略与实际综合分引擎是不同概念；历史始终保留实际生效的引擎。 */
public enum RecommendationPolicy {
    E1("E1", AlgorithmVersion.V3_0, "技能证据区间 + 图谱综合排序"),
    GRAPH("3.0", AlgorithmVersion.V3_0, "图谱综合排序"),
    DIVERSITY("2.1", AlgorithmVersion.V2_1, "多样性排序"),
    BASE("2.0", AlgorithmVersion.V2_0, "基础匹配"),
    LEARNED("4.0", AlgorithmVersion.V4_0, "学习排序（依赖模型）");

    private final String code;
    private final AlgorithmVersion engine;
    private final String label;

    RecommendationPolicy(String code, AlgorithmVersion engine, String label) {
        this.code = code;
        this.engine = engine;
        this.label = label;
    }

    public String code() { return code; }
    public AlgorithmVersion engine() { return engine; }

    @Override public String toString() { return code + " · " + label; }

    public static RecommendationPolicy fromCode(String value) {
        for (var policy : values()) {
            if (policy.code.equals(value)) return policy;
        }
        throw new IllegalArgumentException("推荐设置无效，请联系管理员");
    }
}
