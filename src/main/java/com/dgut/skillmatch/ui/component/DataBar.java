package com.dgut.skillmatch.ui.component;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import java.math.BigDecimal;

/**
 * 数据条(设计系统 §5.5):标签 + 轨道 + 数值文本一行。
 *
 * <pre>
 * 技能匹配   [##########--------]   39.9 / 45
 * </pre>
 *
 * <p>轨道宽度自适应布局;填充宽度由 {@link #layoutChildren()} 按比例
 * 直接定位(不依赖监听器),窗口缩放时即时收敛。
 * 填色 class 复用 {@code bar-fill-blue/green/orange/teal/purple}。
 */
public class DataBar extends HBox {

    private static final String DEFAULT_FILL = "bar-fill-blue";

    /** 比例条:文本「value / max」(max ≤ 0 时显示「—」且空条)。 */
    public static DataBar of(String label, double value, double max,
                             String fillClass) {
        String text = max <= 0 ? "—" : trim(value) + " / " + trim(max);
        double ratio = max <= 0 ? 0 : clamp01(value / max);
        return new DataBar(label, text, ratio, fillClass);
    }

    /** 百分比条:文本「NN%」(值会被夹取 0-100)。 */
    public static DataBar percent(String label, double percent, String fillClass) {
        double clamped = Math.max(0, Math.min(100, percent));
        String text = Math.round(clamped) + "%";
        return new DataBar(label, text, clamped / 100, fillClass);
    }

    /** 满分 100 的分数条:文本「NN.N / 100」(0-100 夹取)。 */
    public static DataBar score(String label, double score, String fillClass) {
        double clamped = Math.max(0, Math.min(100, score));
        return new DataBar(label, trim(clamped) + " / 100", clamped / 100,
                fillClass);
    }

    /**
     * @param label     标签(定宽左对齐)
     * @param valueText 数值文本(定宽右对齐)
     * @param ratio     填充比例(0-1,自动夹取)
     * @param fillClass 填色 class(bar-fill-*;null 默认主蓝)
     */
    private DataBar(String label, String valueText, double ratio,
                    String fillClass) {
        getStyleClass().add("data-bar");

        Label nameLabel = new Label(label);
        nameLabel.getStyleClass().add("data-label");
        Label valueLabel = new Label(valueText);
        valueLabel.getStyleClass().add("data-value");

        Track track = new Track(clamp01(ratio),
                fillClass == null ? DEFAULT_FILL : fillClass);

        getChildren().addAll(nameLabel, track, valueLabel);
        HBox.setHgrow(track, Priority.ALWAYS);
        setAlignment(Pos.CENTER_LEFT);
    }

    /** 轨道 + 填充 Region:layoutChildren 里按比例摆填充,不装监听器。 */
    private static final class Track extends Region {
        private final Region fill = new Region();
        private final double ratio;

        private Track(double ratio, String fillClass) {
            this.ratio = clamp01(ratio);
            getStyleClass().add("data-track");
            fill.getStyleClass().add("data-fill");
            fill.getStyleClass().add(fillClass);
            getChildren().add(fill);
        }

        @Override
        protected void layoutChildren() {
            double w = getWidth() * ratio;
            double h = getHeight();
            fill.resizeRelocate(0, 0, Math.max(0, w), h);
        }
    }

    private static double clamp01(double value) {
        return Math.max(0, Math.min(1, value));
    }

    /** 去尾零:39.9 → 39.9;19.0 → 19。 */
    private static String trim(double value) {
        return BigDecimal.valueOf(Math.max(0, value))
                .stripTrailingZeros().toPlainString();
    }
}