package com.dgut.skillmatch.ltr;

import java.util.Arrays;

/**
 * 定长特征向量(35 维,设计 §12.2):数值型、不可变、可点积。
 * 构造时校验维度并清洗非有限值(防御性:任何 NaN/Inf 归 0,模型承诺输入有限)。
 */
public final class FeatureVector {
    private final double[] values;

    public FeatureVector(double[] values) {
        if (values == null || values.length != FeatureSchema.SIZE) {
            throw new IllegalArgumentException("特征维度必须为 "
                    + FeatureSchema.SIZE + ",实际 " + (values == null ? "null" : values.length));
        }
        this.values = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            this.values[i] = Double.isFinite(values[i]) ? values[i] : 0.0;
        }
    }

    public static FeatureVector of(double... values) {
        return new FeatureVector(values);
    }

    public int size() {
        return values.length;
    }

    public double get(int index) {
        return values[index];
    }

    public double get(String feature) {
        int i = FeatureSchema.indexOf(feature);
        if (i < 0) {
            throw new IllegalArgumentException("未知特征: " + feature);
        }
        return values[i];
    }

    /** 副本(外部修改不污染向量)。 */
    public double[] toArray() {
        return Arrays.copyOf(values, values.length);
    }

    /** 点积 w·x;权重维度不符时 IllegalArgumentException。 */
    public double dot(double[] weights) {
        if (weights == null || weights.length != values.length) {
            throw new IllegalArgumentException("权重维度与特征维度不一致");
        }
        double sum = 0.0;
        for (int i = 0; i < values.length; i++) {
            sum += weights[i] * values[i];
        }
        return Double.isFinite(sum) ? sum : 0.0;
    }

    /** 逐维差值 a − b(成对训练样本 d = x⁺ − x⁻)。 */
    public static double[] minus(FeatureVector a, FeatureVector b) {
        double[] out = new double[a.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = a.get(i) - b.get(i);
        }
        return out;
    }

    @Override
    public String toString() {
        return "FeatureVector" + Arrays.toString(values);
    }
}
