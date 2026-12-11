package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.util.JsonUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * explanation JSON 的 enhance 键追加器(v2.1 / v3.0 共用一份,P9 §3.1 #6)。
 *
 * <p>引擎产出的老键(summary / skill / preference / ... )原样保留,
 * enhance 由服务层在落库前一次性追加 —— 保证 v2.0 输出逐位不变
 * (v2.0 不追加任何键),各版本的 enhance 结构由 {@link com.dgut.skillmatch.model.MatchInsights}
 * 反向解析成类型对象给 UI。
 */
public final class MatchExplanation {

    private MatchExplanation() {
    }

    /**
     * 在既有 explanation JSON 上追加 enhance 键。
     *
     * @param explanationJson 引擎产出的 explanation JSON(v2.0 文本键)
     * @param enhance         增强信息(effectiveVersion/mmr/counterfactual/graph/...)
     * @return 追加后的 JSON 文本;enhance 为空或 null 时原样返回(v2.0 不动)
     */
    public static String withEnhance(String explanationJson, Map<String, Object> enhance) {
        if (enhance == null || enhance.isEmpty()) {
            return explanationJson;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        if (explanationJson != null && !explanationJson.isBlank()) {
            map.putAll(JsonUtils.readMap(explanationJson));
        }
        map.put("enhance", enhance);
        return JsonUtils.toJson(map);
    }
}