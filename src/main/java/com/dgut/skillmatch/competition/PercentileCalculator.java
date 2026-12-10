package com.dgut.skillmatch.competition;

import java.util.List;

/**
 * 百分位(高级功能设计 §3.4),纯函数、无 I/O:
 *
 * <pre>percentile = count(peerScore < myScore) / (N - 1) × 100,
 * 其中 N 为样本数(含本人),N-1 即同伴数。</pre>
 *
 * <p>N &lt; 10 时标记「样本不足,仅供参考」;页面措辞统一为
 * 「超过 X% 的模拟同伴」,不做「击败某某」式的人身比较。
 */
public final class PercentileCalculator {

    /** 样本下限:低于该值标记样本不足。 */
    public static final int MIN_SAMPLE = 10;

    private PercentileCalculator() {
    }

    /** 百分位结果:0-100 的百分位值 + 样本数 + 样本不足旗标。 */
    public record Percentile(double value, int sampleSize, boolean insufficient) {
    }

    /** 计算本人得分在同伴池中的百分位。 */
    public static Percentile percentile(double myScore, List<Double> peerScores) {
        int peers = peerScores.size();
        if (peers == 0) {
            // 只剩本人:分位无意义,样本不足。
            return new Percentile(0.0, 1, true);
        }
        long below = peerScores.stream().filter(p -> p < myScore).count();
        double value = 100.0 * below / peers;
        value = Math.round(value * 10.0) / 10.0;
        int sampleSize = peers + 1;
        return new Percentile(value, sampleSize, sampleSize < MIN_SAMPLE);
    }
}