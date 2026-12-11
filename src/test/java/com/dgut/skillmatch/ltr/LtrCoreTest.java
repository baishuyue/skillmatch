package com.dgut.skillmatch.ltr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * v4.0 核心不变量的必要测试(不依赖数据库):
 * 35 维 schema 固定、特征向量维度/非有限值防御、入库模型可加载且校验、校准单调。
 */
class LtrCoreTest {

    @Test
    @DisplayName("特征 schema:35 维、名称唯一、顺序即下标")
    void schemaIsFixedAndUnique() {
        assertEquals(35, FeatureSchema.SIZE, "设计 §4.2 固定 35 维");
        assertEquals(FeatureSchema.SIZE, new HashSet<>(FeatureSchema.NAMES).size(),
                "特征名不得重复");
        assertEquals(0, FeatureSchema.indexOf("required_coverage"));
        assertEquals(34, FeatureSchema.indexOf("student_experience_count"));
        assertEquals(-1, FeatureSchema.indexOf("no_such_feature"));
    }

    @Test
    @DisplayName("特征向量:维度不符拒绝;NaN/Inf 清洗为 0;按名取值")
    void vectorRejectsWrongDimensionAndSanitizes() {
        double[] tooShort = new double[FeatureSchema.SIZE - 1];
        assertThrows(IllegalArgumentException.class, () -> FeatureVector.of(tooShort),
                "维度不足必须拒绝");

        double[] values = new double[FeatureSchema.SIZE];
        values[0] = Double.NaN;
        values[1] = Double.POSITIVE_INFINITY;
        values[2] = 0.5;
        FeatureVector v = FeatureVector.of(values);
        assertEquals(0.0, v.get(0), "NaN → 0");
        assertEquals(0.0, v.get(1), "Inf → 0");
        assertEquals(0.5, v.get("weighted_coverage"), "按名取值");
        assertEquals(35, v.size());
    }

    @Test
    @DisplayName("入库模型:classpath 可加载,35 维权重、特征名逐位一致、A>0")
    void publishedModelLoads() {
        LtrModel model = LtrModel.Repository.load();
        assertNotNull(model, "classpath:/model/ltr-model.json 应可加载");
        assertEquals("4.0", model.featureVersion());
        assertEquals(FeatureSchema.NAMES, model.featureNames(), "训练/推理特征名逐位一致");
        assertEquals(FeatureSchema.SIZE, model.weights().length);
        for (double w : model.weights()) {
            assertTrue(Double.isFinite(w), "权重必须有限");
        }
        assertTrue(model.calibrationA() > 0, "Platt A>0 才能保持排序单调");

        double low = model.probability(-1.0);
        double high = model.probability(1.0);
        assertTrue(high > low, "校准后概率应随原始分单调递增");
        assertTrue(low >= 0 && low <= 1 && high >= 0 && high <= 1);
    }

    @Test
    @DisplayName("模型校验:特征名错位/维度不符的 JSON 必须拒绝(触发回退)")
    void invalidModelJsonRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> LtrModel.fromJson("{\"featureNames\":[],\"weights\":[]}"),
                "维度不符必须拒绝");
        LtrModel good = LtrModel.Repository.load();
        assertNotNull(good);
        String tampered = good.toJson().replaceFirst("\"required_coverage\"", "\"wrong_name\"");
        assertThrows(IllegalArgumentException.class, () -> LtrModel.fromJson(tampered),
                "特征名错位必须拒绝");
    }
}
