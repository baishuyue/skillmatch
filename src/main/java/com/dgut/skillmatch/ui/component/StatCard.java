package com.dgut.skillmatch.ui.component;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * 数据卡(设计系统 §5.1):图标块 + 数值 + 标签 + 可选说明。
 *
 * <pre>
 * ┌──────────────────────────┐
 * │ [icon]  推荐运行次数        │
 * │ 2                         │
 * │ 较昨日 +1                  │
 * └──────────────────────────┘
 * </pre>
 *
 * <p>用于 KPI 行、岗位详情竞争指标、看板顶部指标等;
 * 数值异步加载回填用 {@link #setValue(String)}。
 */
public class StatCard extends VBox {
    private final Label valueLabel;
    private final Label descLabel;

    /**
     * @param iconGlyph 图标字形(见 {@link Icon} 常量)
     * @param iconVar   图标语义变体(primary/accent/success/warning/danger)
     * @param value     大号数值文本(初始可为占位「—」,后用 setValue 回填)
     * @param label     指标名称
     */
    public StatCard(String iconGlyph, String iconVar, String value,
                    String label) {
        this(iconGlyph, iconVar, value, label, null);
    }

    /**
     * @param desc 说明文字(12px muted;null 则不占位)
     */
    public StatCard(String iconGlyph, String iconVar, String value,
                    String label, String desc) {
        getStyleClass().add("stat-card");
        setFillWidth(true);

        Icon icon = new Icon(iconGlyph, iconVar);
        Label nameLabel = new Label(label);
        nameLabel.getStyleClass().add("stat-label");
        nameLabel.setWrapText(true);
        HBox head = new HBox(10, icon, nameLabel);
        head.getStyleClass().add("stat-head");
        head.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(nameLabel, Priority.ALWAYS);

        valueLabel = new Label(value);
        valueLabel.getStyleClass().add("stat-value");

        descLabel = new Label(desc);
        descLabel.getStyleClass().add("stat-desc");
        descLabel.setWrapText(true);
        descLabel.setVisible(desc != null);
        descLabel.setManaged(desc != null);

        getChildren().addAll(head, valueLabel, descLabel);
        VBox.setVgrow(valueLabel, Priority.NEVER);
    }

    /** 异步加载完成后回填数值文本。 */
    public void setValue(String value) {
        valueLabel.setText(value);
    }

    /** 回填说明文字(原本无说明时自动占位显示)。 */
    public void setDesc(String desc) {
        descLabel.setText(desc);
        descLabel.setVisible(desc != null);
        descLabel.setManaged(desc != null);
    }

    /** 数值用强调色/危险色(默认主蓝)。 */
    public void valueAccent() {
        valueLabel.getStyleClass().add("stat-value-accent");
    }

    public void valueDanger() {
        valueLabel.getStyleClass().add("stat-value-danger");
    }
}