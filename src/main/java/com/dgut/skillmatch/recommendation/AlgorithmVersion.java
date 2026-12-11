package com.dgut.skillmatch.recommendation;

import java.util.List;

/**
 * 可选算法版本(P9 决策口径):
 * <ul>
 *   <li><b>2.0</b> —— 现有 {@link MatchEngine} 路径,逐位不变的安全基线;</li>
 *   <li><b>2.1</b> —— v2.0 五维口径 + 缺口惩罚 + MMR 重排 + 反事实解释
 *       (MatchEngine.computeV21 + MmrReranker + CounterfactualAnalyzer);</li>
 *   <li><b>3.0</b> —— 图谱引擎(GraphMatchEngine:PPR 图谱亲和度 + 缺口惩罚 +
 *       软硬约束 + 图谱学习路径 + 反事实),图谱不可用时回退 v2.0;</li>
 *   <li><b>4.0</b> —— 学习排序(LtrMatchEngine:35 维特征 + 多路召回 + Pairwise LR +
 *       Platt 校准 + MMR 重排 + 特征归因/反事实),模型缺失/无效时回退 v3.0、
 *       图谱也不可用时回退 v2.0。</li>
 * </ul>
 *
 * <p>版本号字符串与 recommendation_runs.algorithm_version 列的取值一致。
 */
public enum AlgorithmVersion {
    V2_0("2.0"),
    V2_1("2.1"),
    V3_0("3.0"),
    V4_0("4.0");

    private final String code;

    AlgorithmVersion(String code) {
        this.code = code;
    }

    /** 落库口径(recommendation_runs.algorithm_version)。 */
    public String code() {
        return code;
    }

    /** 全部可选版本号(UI「算法版本对比」切换器用),按枚举序(即演进序)返回。 */
    public static List<String> supportedVersions() {
        return List.of(V2_0.code, V2_1.code, V3_0.code, V4_0.code);
    }

    /**
     * 版本号 → 枚举。未知版本 →
     * IllegalArgumentException,提示可选值(单次运行指定版本入参的守门)。
     */
    public static AlgorithmVersion fromCode(String code) {
        for (AlgorithmVersion v : values()) {
            if (v.code.equalsIgnoreCase(code == null ? "" : code.trim())) {
                return v;
            }
        }
        throw new IllegalArgumentException(
                "不支持的算法版本: " + code + "(可选: " + String.join("/", supportedVersions()) + ")");
    }
}