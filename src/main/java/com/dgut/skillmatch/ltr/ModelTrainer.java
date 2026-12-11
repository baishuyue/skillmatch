package com.dgut.skillmatch.ltr;

import com.dgut.skillmatch.util.JsonUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 离线训练入口(设计 §9.1 / §12.3):
 * 合成数据 → 特征 → Pairwise LR → 验证/校准 → 测试评估 → 模型 JSON。
 *
 * <p>运行:{@code java -cp target/classes com.dgut.skillmatch.ltr.ModelTrainer}
 * 默认把模型写到 {@code src/main/resources/model/ltr-model.json}(随源码入库)。
 * 评估数字同时打印到 stdout,由 v4 门禁测试与评估报告引用。
 */
public final class ModelTrainer {

    /** 模型默认输出位置(surefire/CLI 工作目录 = 仓库根)。 */
    public static final Path DEFAULT_MODEL_PATH =
            Path.of("src", "main", "resources", "model", "ltr-model.json");

    /** 每名学生最多采样的训练/验证对(控制规模,保持学生均衡)。 */
    static final int MAX_PAIRS_PER_STUDENT = 60;

    private ModelTrainer() {
    }

    /** 训练结果:模型 + 测试集指标(全部实测,不做推算)。 */
    public record TrainingResult(LtrModel model, double validPairwise, double testPairwise,
                                 double auc, double ece,
                                 double avgPrecisionAt3, double avgMrr, double avgNdcgAt5) {
    }

    public static TrainingResult train(SyntheticDataGenerator.Dataset dataset) {
        return train(dataset, LocalDateTime.now().withNano(0).toString());
    }

    public static TrainingResult train(SyntheticDataGenerator.Dataset dataset, String trainedAt) {
        List<double[]> trainPairs = pairsOf(dataset.train());
        List<double[]> validPairs = pairsOf(dataset.valid());
        if (trainPairs.isEmpty()) {
            throw new IllegalStateException("合成训练集没有可用的成对样本");
        }
        PairwiseLogisticRegression lr =
                PairwiseLogisticRegression.train(trainPairs, validPairs);
        double validAccuracy = PairwiseLogisticRegression.pairwiseAccuracy(
                lr.weights(), validPairs);

        // 校准:验证集原始分与相关标签(≥2 为正例)
        List<Double> validScores = new ArrayList<>();
        List<Integer> validLabels = new ArrayList<>();
        for (List<SyntheticDataGenerator.Example> student : dataset.valid()) {
            for (SyntheticDataGenerator.Example example : student) {
                validScores.add(lr.score(example.features()));
                validLabels.add(example.label());
            }
        }
        PlattCalibration calibration = PlattCalibration.fit(validScores, validLabels);

        List<double[]> testPairs = pairsOf(dataset.test());
        double testAccuracy = PairwiseLogisticRegression.pairwiseAccuracy(
                lr.weights(), testPairs);

        List<Double> testScores = new ArrayList<>();
        List<Integer> testLabels = new ArrayList<>();
        List<ModelEvaluator.RankingMetrics> rankings = new ArrayList<>();
        for (List<SyntheticDataGenerator.Example> student : dataset.test()) {
            for (SyntheticDataGenerator.Example example : student) {
                testScores.add(lr.score(example.features()));
                testLabels.add(example.label());
            }
            if (!student.isEmpty()) {
                rankings.add(ModelEvaluator.ranking(student,
                        new LtrModel("4.0", FeatureSchema.VERSION, FeatureSchema.NAMES,
                                lr.weights(), lr.bias(), calibration.a(), calibration.b(),
                                trainedAt, Map.of())));
            }
        }
        double auc = ModelEvaluator.auc(testScores, testLabels);
        double ece = ModelEvaluator.ece(
                new LtrModel("4.0", FeatureSchema.VERSION, FeatureSchema.NAMES,
                        lr.weights(), lr.bias(), calibration.a(), calibration.b(),
                        trainedAt, Map.of()),
                testScores, testLabels);
        double p3 = rankings.stream().mapToDouble(ModelEvaluator.RankingMetrics::pAt3)
                .average().orElse(0.0);
        double mrr = rankings.stream().mapToDouble(ModelEvaluator.RankingMetrics::mrr)
                .average().orElse(0.0);
        double ndcg = rankings.stream().mapToDouble(ModelEvaluator.RankingMetrics::ndcgAt5)
                .average().orElse(0.0);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("validPairwiseAccuracy", round4(validAccuracy));
        metrics.put("pairwiseAccuracy", round4(testAccuracy));
        metrics.put("auc", round4(auc));
        metrics.put("ece", round4(ece));
        metrics.put("precisionAt3", round4(p3));
        metrics.put("mrr", round4(mrr));
        metrics.put("ndcgAt5", round4(ndcg));
        metrics.put("trainPairs", trainPairs.size());
        metrics.put("validPairs", validPairs.size());
        metrics.put("testPairs", testPairs.size());
        metrics.put("dataNote", "合成数据(课程级),非真实招聘数据");

        LtrModel model = new LtrModel("4.0", FeatureSchema.VERSION, FeatureSchema.NAMES,
                lr.weights(), lr.bias(), calibration.a(), calibration.b(),
                trainedAt, metrics);
        return new TrainingResult(model, validAccuracy, testAccuracy, auc, ece, p3, mrr, ndcg);
    }

    /** 成对样本 d = x_better − x_worse(每名学生按标签分组采样,上限 60 对)。 */
    static List<double[]> pairsOf(List<List<SyntheticDataGenerator.Example>> students) {
        List<double[]> pairs = new ArrayList<>();
        Random random = new Random(20261211L);
        for (List<SyntheticDataGenerator.Example> student : students) {
            List<int[]> candidates = new ArrayList<>();
            for (int i = 0; i < student.size(); i++) {
                for (int k = 0; k < student.size(); k++) {
                    if (student.get(i).label() > student.get(k).label()) {
                        candidates.add(new int[]{i, k});
                    }
                }
            }
            if (candidates.size() > MAX_PAIRS_PER_STUDENT) {
                for (int i = candidates.size() - 1; i > 0; i--) {
                    int j = random.nextInt(i + 1);
                    int[] tmp = candidates.get(i);
                    candidates.set(i, candidates.get(j));
                    candidates.set(j, tmp);
                }
                candidates = candidates.subList(0, MAX_PAIRS_PER_STUDENT);
            }
            for (int[] pair : candidates) {
                pairs.add(FeatureVector.minus(
                        student.get(pair[0]).features(), student.get(pair[1]).features()));
            }
        }
        return pairs;
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    /** 训练并写出模型文件,打印实测指标。 */
    public static void main(String[] args) throws IOException {
        SyntheticDataGenerator.Dataset dataset = SyntheticDataGenerator.generate();
        TrainingResult result = train(dataset);
        Path target = args.length > 0 ? Path.of(args[0]) : DEFAULT_MODEL_PATH;
        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(target, result.model().toJson(), StandardCharsets.UTF_8);
        System.out.println("==== v4.0 Pairwise LR 训练完成(合成数据,课程级) ====");
        System.out.println("训练对 / 验证对 / 测试对: "
                + result.model().metrics().get("trainPairs") + " / "
                + result.model().metrics().get("validPairs") + " / "
                + result.model().metrics().get("testPairs"));
        System.out.println("验证集 pairwise accuracy: " + result.validPairwise());
        System.out.println("测试集 pairwise accuracy: " + result.testPairwise());
        System.out.println("测试集 AUC: " + result.auc() + " / ECE: " + result.ece());
        System.out.println("测试集 P@3: " + result.avgPrecisionAt3()
                + " / MRR: " + result.avgMrr() + " / nDCG@5: " + result.avgNdcgAt5());
        System.out.println("模型已写出: " + target.toAbsolutePath());
        // 便于评估报告引用特征重要性(Top 10 |w|)
        List<Map.Entry<String, Double>> importance = new ArrayList<>();
        double[] abs = result.model().absoluteWeights();
        for (int i = 0; i < abs.length; i++) {
            importance.add(Map.entry(FeatureSchema.NAMES.get(i), abs[i]));
        }
        importance.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        System.out.println("特征重要性 Top 10: "
                + JsonUtils.toJson(importance.subList(0, Math.min(10, importance.size()))));
    }
}
