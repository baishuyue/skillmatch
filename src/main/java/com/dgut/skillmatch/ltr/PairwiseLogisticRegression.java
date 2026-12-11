package com.dgut.skillmatch.ltr;

import java.util.List;
import java.util.Random;

/**
 * Pairwise Logistic Regression(设计 §6.3):纯 Java、可解释的线性学习排序。
 *
 * <pre>
 * P(j_i &gt; j_k | u) = σ(w · d),  d = x_i − x_k
 * L = −log σ(w·d) + λ/2·||w||²
 * ∂L/∂w = −(1 − σ(w·d))·d + λ·w
 * </pre>
 *
 * 训练用固定种子洗牌的 SGD(学习率 0.01、L2 0.001、最多 100 epoch),
 * 验证集 pairwise accuracy 连续 5 个 epoch 不提升即早停(设计 §6.3.2)。
 */
public final class PairwiseLogisticRegression {

    static final int DEFAULT_EPOCHS = 100;
    static final double DEFAULT_LEARNING_RATE = 0.01;
    static final double DEFAULT_L2 = 0.001;
    static final int EARLY_STOP_PATIENCE = 5;
    static final long SEED = 20261211L;

    private final double[] weights;
    private final double bias;

    private PairwiseLogisticRegression(double[] weights, double bias) {
        this.weights = weights;
        this.bias = bias;
    }

    /** 训练入口:样本为 d = x_better − x_worse(标签恒为 better 胜)。 */
    public static PairwiseLogisticRegression train(List<double[]> trainDiffs,
                                                   List<double[]> validDiffs) {
        return train(trainDiffs, validDiffs, DEFAULT_EPOCHS,
                DEFAULT_LEARNING_RATE, DEFAULT_L2);
    }

    public static PairwiseLogisticRegression train(List<double[]> trainDiffs,
                                                   List<double[]> validDiffs,
                                                   int epochs, double learningRate, double l2) {
        if (trainDiffs.isEmpty()) {
            throw new IllegalArgumentException("训练样本为空");
        }
        int dim = trainDiffs.get(0).length;
        double[] w = new double[dim];
        Random random = new Random(SEED);
        double bestAccuracy = validDiffs.isEmpty() ? Double.NaN : pairwiseAccuracy(w, validDiffs);
        double[] best = w.clone();
        int stale = 0;
        for (int epoch = 0; epoch < epochs; epoch++) {
            shuffle(trainDiffs, random);
            for (double[] d : trainDiffs) {
                double p = sigmoid(dot(w, d));
                double err = 1.0 - p;             // −∂L/∂(w·d)
                for (int i = 0; i < dim; i++) {
                    w[i] += learningRate * (err * d[i] - l2 * w[i]);
                }
            }
            if (!validDiffs.isEmpty()) {
                double accuracy = pairwiseAccuracy(w, validDiffs);
                if (accuracy > bestAccuracy + 1e-9) {
                    bestAccuracy = accuracy;
                    best = w.clone();
                    stale = 0;
                } else if (++stale >= EARLY_STOP_PATIENCE) {
                    break;
                }
            }
        }
        return new PairwiseLogisticRegression(validDiffs.isEmpty() ? w : best, 0.0);
    }

    /** 推理分 s = w·x + b(成对训练不估计截距,b = 0;设计 §6.3.3)。 */
    public double score(FeatureVector x) {
        return dot(weights, x.toArray()) + bias;
    }

    public double score(double[] x) {
        return dot(weights, x) + bias;
    }

    /** pairwise accuracy:w·d &gt; 0 的样本占比(并列记 0.5)。 */
    public static double pairwiseAccuracy(double[] w, List<double[]> diffs) {
        if (diffs.isEmpty()) {
            return 0.0;
        }
        double correct = 0.0;
        for (double[] d : diffs) {
            double s = dot(w, d);
            correct += s > 0 ? 1.0 : s == 0 ? 0.5 : 0.0;
        }
        return correct / diffs.size();
    }

    /** 数值稳定 sigmoid(两端截断,防 exp 溢出)。 */
    public static double sigmoid(double z) {
        if (z >= 0) {
            double e = Math.exp(-z);
            return 1.0 / (1.0 + e);
        }
        double e = Math.exp(z);
        return e / (1.0 + e);
    }

    public double[] weights() {
        return weights.clone();
    }

    public double bias() {
        return bias;
    }

    private static double dot(double[] a, double[] b) {
        double sum = 0.0;
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    private static void shuffle(List<double[]> list, Random random) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            double[] tmp = list.get(i);
            list.set(i, list.get(j));
            list.set(j, tmp);
        }
    }
}
