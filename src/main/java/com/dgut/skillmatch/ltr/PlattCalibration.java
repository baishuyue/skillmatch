package com.dgut.skillmatch.ltr;

import java.util.List;

/**
 * Platt scaling(设计 §6.3.4):P(relevant | u,j) = σ(A·s + B)。
 * 在验证集上用梯度下降拟合 A、B,使分数可解释为概率。
 *
 * <p>约束 A ≥ 1e-3:保证校准对 s 单调递增,排序不会被校准翻转(A 为负会反转排序)。
 */
public final class PlattCalibration {

    static final double MIN_A = 1e-3;
    static final int ITERATIONS = 800;
    static final double LEARNING_RATE = 0.05;

    private final double a;
    private final double b;

    public PlattCalibration(double a, double b) {
        this.a = Math.max(MIN_A, a);
        this.b = b;
    }

    /**
     * 在验证集上拟合 A、B。
     * @param scores 模型原始分 w·x
     * @param labels 相关标签(≥2 视为正例)
     */
    public static PlattCalibration fit(List<Double> scores, List<Integer> labels) {
        if (scores.isEmpty() || scores.size() != labels.size()) {
            return new PlattCalibration(1.0, 0.0);
        }
        int n = scores.size();
        double[] s = new double[n];
        double[] y = new double[n];
        double mean = 0.0;
        for (int i = 0; i < n; i++) {
            s[i] = scores.get(i);
            y[i] = labels.get(i) >= 2 ? 1.0 : 0.0;
            mean += s[i];
        }
        mean /= n;
        double var = 0.0;
        for (int i = 0; i < n; i++) {
            var += (s[i] - mean) * (s[i] - mean);
        }
        var /= n;
        // 初始值:标准 Platt 启发式(A 与分数尺度成反比,B 使均值处概率≈先验)
        double a = var > 1e-9 ? 1.0 / Math.sqrt(var) : 1.0;
        double b = -a * mean;
        for (int iter = 0; iter < ITERATIONS; iter++) {
            double gradA = 0.0;
            double gradB = 0.0;
            for (int i = 0; i < n; i++) {
                double p = PairwiseLogisticRegression.sigmoid(a * s[i] + b);
                gradA += (p - y[i]) * s[i];
                gradB += (p - y[i]);
            }
            a -= LEARNING_RATE * gradA / n;
            b -= LEARNING_RATE * gradB / n;
        }
        return new PlattCalibration(a, b);
    }

    /** 校准概率 P(relevant)。 */
    public double probability(double score) {
        return PairwiseLogisticRegression.sigmoid(a * score + b);
    }

    public double a() {
        return a;
    }

    public double b() {
        return b;
    }
}
