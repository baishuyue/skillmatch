package com.dgut.skillmatch.ltr;

import com.dgut.skillmatch.util.JsonUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v4.0 模型文件(设计 §9.1):
 * <pre>
 * { modelVersion, featureVersion, featureNames[], weights[], bias,
 *   calibration:{A,B}, trainedAt, metrics:{pairwiseAccuracy, auc, ece} }
 * </pre>
 *
 * 加载时严格校验:特征名与 {@link FeatureSchema#NAMES} 逐位一致、权重维度 35、
 * 全部有限值;任何不合规都视为「模型无效」——由服务层回退 v3/v2(设计 §9.4),
 * 绝不用错位的模型打分。
 */
public record LtrModel(String modelVersion, String featureVersion,
                       List<String> featureNames, double[] weights, double bias,
                       double calibrationA, double calibrationB,
                       String trainedAt, Map<String, Object> metrics) {

    public LtrModel {
        featureNames = List.copyOf(featureNames);
        weights = weights.clone();
        metrics = Map.copyOf(metrics);
    }

    /** 原始分 s = w·x + b(校准前,LTR 排序分)。 */
    public double score(FeatureVector x) {
        double sum = bias;
        for (int i = 0; i < weights.length; i++) {
            sum += weights[i] * x.get(i);
        }
        return sum;
    }

    /** 校准概率 P(relevant | u,j)(Platt scaling)。 */
    public double probability(double rawScore) {
        return PairwiseLogisticRegression.sigmoid(calibrationA * rawScore + calibrationB);
    }

    /** 线性模型特征重要性 |w_i|·std(x_i) 的简化口径:仅 |w_i|(训练后归一展示)。 */
    public double[] absoluteWeights() {
        double[] out = new double[weights.length];
        for (int i = 0; i < weights.length; i++) {
            out[i] = Math.abs(weights[i]);
        }
        return out;
    }

    /** 序列化为模型 JSON(训练产物,随源码入库)。 */
    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("modelVersion", modelVersion);
        root.put("featureVersion", featureVersion);
        root.put("featureNames", featureNames);
        List<Double> w = new ArrayList<>(weights.length);
        for (double value : weights) {
            w.add(value);
        }
        root.put("weights", w);
        root.put("bias", bias);
        Map<String, Object> calibration = new LinkedHashMap<>();
        calibration.put("A", calibrationA);
        calibration.put("B", calibrationB);
        root.put("calibration", calibration);
        root.put("trainedAt", trainedAt);
        root.put("metrics", metrics);
        return JsonUtils.toJson(root);
    }

    /**
     * 从 JSON 解析并校验;结构/维度/特征名/数值任一不合规 → IllegalArgumentException
     * (调用方据此判定模型无效并回退)。
     */
    @SuppressWarnings("unchecked")
    public static LtrModel fromJson(String json) {
        Map<String, Object> root = JsonUtils.readMap(json);
        if (root == null) {
            throw new IllegalArgumentException("模型 JSON 为空");
        }
        Object namesRaw = root.get("featureNames");
        if (!(namesRaw instanceof List<?> names) || names.size() != FeatureSchema.SIZE) {
            throw new IllegalArgumentException("模型 featureNames 维度不是 " + FeatureSchema.SIZE);
        }
        List<String> featureNames = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) {
            String name = String.valueOf(names.get(i));
            if (!FeatureSchema.NAMES.get(i).equals(name)) {
                throw new IllegalArgumentException("模型特征名错位:第 " + (i + 1)
                        + " 维应为 " + FeatureSchema.NAMES.get(i) + ",实际 " + name);
            }
            featureNames.add(name);
        }
        Object weightsRaw = root.get("weights");
        if (!(weightsRaw instanceof List<?> weights) || weights.size() != FeatureSchema.SIZE) {
            throw new IllegalArgumentException("模型 weights 维度不是 " + FeatureSchema.SIZE);
        }
        double[] w = new double[FeatureSchema.SIZE];
        for (int i = 0; i < w.length; i++) {
            if (!(weights.get(i) instanceof Number n) || !Double.isFinite(n.doubleValue())) {
                throw new IllegalArgumentException("模型权重第 " + (i + 1) + " 维不是有限数值");
            }
            w[i] = n.doubleValue();
        }
        double bias = number(root.get("bias"), 0.0);
        Map<String, Object> calibration = root.get("calibration") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        double a = number(calibration.get("A"), 1.0);
        double b = number(calibration.get("B"), 0.0);
        if (!Double.isFinite(a) || !Double.isFinite(b) || a <= 0) {
            throw new IllegalArgumentException("模型校准参数无效(A 必须为正)");
        }
        Map<String, Object> metrics = root.get("metrics") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        return new LtrModel(
                String.valueOf(root.getOrDefault("modelVersion", "4.0")),
                String.valueOf(root.getOrDefault("featureVersion", FeatureSchema.VERSION)),
                featureNames, w, bias, a, b,
                String.valueOf(root.getOrDefault("trainedAt", "")),
                (Map<String, Object>) metrics);
    }

    private static double number(Object value, double defaultValue) {
        return value instanceof Number n && Double.isFinite(n.doubleValue())
                ? n.doubleValue() : defaultValue;
    }

    /** 模型仓库:优先系统属性指向的文件,否则 classpath 内置模型;缺失/无效 → null(回退)。 */
    public static final class Repository {
        /** 系统属性:-Dskillmatch.ltr.model=路径。 */
        public static final String MODEL_PROPERTY = "skillmatch.ltr.model";
        /** classpath 内置模型位置。 */
        public static final String CLASSPATH_MODEL = "/model/ltr-model.json";

        private Repository() {
        }

        /** 无配置路径加载(系统属性 → classpath)。 */
        public static LtrModel load() {
            return load(null);
        }

        /** 加载模型(配置路径 → 系统属性 → classpath);任何异常返回 null(服务层回退)。 */
        public static LtrModel load(String configuredPath) {
            try {
                String path = configuredPath != null && !configuredPath.isBlank()
                        ? configuredPath : System.getProperty(MODEL_PROPERTY);
                if (path != null && !path.isBlank()) {
                    Path file = Path.of(path);
                    if (!Files.isRegularFile(file)) {
                        return null;
                    }
                    return fromJson(Files.readString(file, StandardCharsets.UTF_8));
                }
                try (InputStream in = LtrModel.class.getResourceAsStream(CLASSPATH_MODEL)) {
                    if (in == null) {
                        return null;
                    }
                    return fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
    }
}
