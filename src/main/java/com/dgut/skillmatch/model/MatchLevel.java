package com.dgut.skillmatch.model;

import java.math.BigDecimal;

/**
 * 匹配等级(附录 A.7):HIGH ≥85 / GOOD 70-84.9 / MEDIUM 55-69.9 / LOW <55。
 */
public enum MatchLevel {
    HIGH("高匹配"), GOOD("良好匹配"), MEDIUM("中等匹配"), LOW("待提升");

    private final String label;

    MatchLevel(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static MatchLevel fromScore(double totalScore) {
        if (totalScore >= 85) {
            return HIGH;
        }
        if (totalScore >= 70) {
            return GOOD;
        }
        if (totalScore >= 55) {
            return MEDIUM;
        }
        return LOW;
    }

    public String cssClass() {
        return name().toLowerCase();
    }

    /** 保留 1 位小数的分数文本(UI 与解释模板共用口径)。 */
    public static String formatScore(double score) {
        return BigDecimal.valueOf(score).setScale(1, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }
}