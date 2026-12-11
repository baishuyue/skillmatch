package com.dgut.skillmatch.ltr;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 离线评估(设计 §11.1):Pairwise Accuracy / AUC / P@K / MRR / nDCG@5 / ECE。
 * 全部为纯函数,输入是合成数据或人工标注,评估口径与报告一致。
 */
public final class ModelEvaluator {

    private ModelEvaluator() {
    }

    /** pairwise accuracy:测试对中 w·d &gt; 0 的占比(标签 y_i &gt; y_k 的对)。 */
    public static double pairwiseAccuracy(LtrModel model, List<double[]> diffs) {
        return PairwiseLogisticRegression.pairwiseAccuracy(model.weights(), diffs);
    }

    /** AUC(Mann-Whitney,并列记 0.5):正例 = 相关度 ≥ 2。 */
    public static double auc(List<Double> scores, List<Integer> labels) {
        int positives = 0;
        int negatives = 0;
        for (int label : labels) {
            if (label >= 2) {
                positives++;
            } else {
                negatives++;
            }
        }
        if (positives == 0 || negatives == 0) {
            return 0.5;
        }
        double sumRanks = 0.0;
        for (int i = 0; i < scores.size(); i++) {
            if (labels.get(i) < 2) {
                continue;
            }
            double rank = 1.0;
            for (int j = 0; j < scores.size(); j++) {
                if (i == j) {
                    continue;
                }
                double diff = scores.get(j) - scores.get(i);
                if (diff < 0 || (diff == 0 && j < i)) {
                    rank += 1.0;
                } else if (diff == 0) {
                    rank += 0.5;
                }
            }
            sumRanks += rank;
        }
        return (sumRanks - positives * (positives + 1) / 2.0) / (positives * (double) negatives);
    }

    /** 期望校准误差 ECE(默认 10 箱):|平均概率 − 实际相关率| 的加权和。 */
    public static double ece(LtrModel model, List<Double> rawScores, List<Integer> labels) {
        int bins = 10;
        int n = rawScores.size();
        if (n == 0) {
            return 0.0;
        }
        double[] probSum = new double[bins];
        double[] positiveSum = new double[bins];
        int[] count = new int[bins];
        for (int i = 0; i < n; i++) {
            double p = model.probability(rawScores.get(i));
            int bin = Math.min(bins - 1, (int) (p * bins));
            probSum[bin] += p;
            positiveSum[bin] += labels.get(i) >= 2 ? 1 : 0;
            count[bin]++;
        }
        double ece = 0.0;
        for (int b = 0; b < bins; b++) {
            if (count[b] == 0) {
                continue;
            }
            ece += (count[b] / (double) n)
                    * Math.abs(probSum[b] / count[b] - positiveSum[b] / count[b]);
        }
        return ece;
    }

    /** 单学生排序指标(P@3 / P@5 / MRR / nDCG@5);相关度标签为 0-3。 */
    public record RankingMetrics(double pAt3, double pAt5, double mrr, double ndcgAt5) {
    }

    /** 对一名学生的候选集按模型分排序并计算指标。 */
    public static RankingMetrics ranking(List<SyntheticDataGenerator.Example> examples,
                                         LtrModel model) {
        List<SyntheticDataGenerator.Example> ranked = new ArrayList<>(examples);
        ranked.sort(Comparator.comparingDouble(
                (SyntheticDataGenerator.Example e) -> -model.score(e.features())));
        return rankingOfLabels(ranked.stream().map(SyntheticDataGenerator.Example::label).toList());
    }

    /** 已排序标签序列(2/3 视为相关)。 */
    public static RankingMetrics rankingOfLabels(List<Integer> labels) {
        double p3 = precisionAt(labels, 3);
        double p5 = precisionAt(labels, 5);
        double rr = 0.0;
        for (int i = 0; i < labels.size(); i++) {
            if (labels.get(i) >= 2) {
                rr = 1.0 / (i + 1);
                break;
            }
        }
        return new RankingMetrics(p3, p5, rr, ndcgAt(labels, 5));
    }

    /** P@K:前 K 位中相关度 ≥2 的比例。 */
    public static double precisionAt(List<Integer> labels, int k) {
        int n = Math.min(k, labels.size());
        if (n == 0) {
            return 0.0;
        }
        int hits = 0;
        for (int i = 0; i < n; i++) {
            if (labels.get(i) >= 2) {
                hits++;
            }
        }
        return hits / (double) n;
    }

    /** nDCG@K(增益 2^rel − 1,对数折损)。 */
    public static double ndcgAt(List<Integer> labels, int k) {
        int n = Math.min(k, labels.size());
        double dcg = 0.0;
        for (int i = 0; i < n; i++) {
            dcg += (Math.pow(2, labels.get(i)) - 1) / log2(i + 2);
        }
        List<Integer> ideal = new ArrayList<>(labels);
        ideal.sort(Comparator.reverseOrder());
        double idcg = 0.0;
        for (int i = 0; i < Math.min(k, ideal.size()); i++) {
            idcg += (Math.pow(2, ideal.get(i)) - 1) / log2(i + 2);
        }
        return idcg == 0.0 ? 0.0 : dcg / idcg;
    }

    private static double log2(double value) {
        return Math.log(value) / Math.log(2.0);
    }
}
