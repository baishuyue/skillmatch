package com.dgut.skillmatch.ui.component;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * 空状态(设计系统 §5.3):圆环图形 + 标题 + 说明 + 可选动作按钮。
 *
 * <pre>
 *      ◯
 *  还没有推荐结果
 *  点击「生成推荐」开始
 *  [生成推荐]
 * </pre>
 *
 * <p>虚线边框卡片;替代裸「暂无数据」文字,保证空页面可读可引导。
 */
public class EmptyState extends VBox {

    /**
     * @param title 标题(16px bold)
     * @param desc  说明(muted 换行;null 不占位)
     */
    public EmptyState(String title, String desc) {
        this(title, desc, null);
    }

    /**
     * @param action 动作按钮(null 不占位;只放主操作)
     */
    public EmptyState(String title, String desc, Button action) {
        getStyleClass().add("empty-state");
        setAlignment(Pos.CENTER);

        Region ring = new Region();
        ring.getStyleClass().add("glyph-ring");
        Label mark = new Label(Icon.RING);
        mark.getStyleClass().add("glyph-mark");
        StackPane glyph = new StackPane(ring, mark);
        glyph.setMinSize(54, 54);
        glyph.setPrefSize(54, 54);
        glyph.setMaxSize(54, 54);

        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("empty-title");
        Label descLabel = new Label(desc);
        descLabel.getStyleClass().add("empty-desc");
        descLabel.setVisible(desc != null);
        descLabel.setManaged(desc != null);

        getChildren().addAll(glyph, titleLabel, descLabel);
        if (action != null) {
            getChildren().add(action);
            VBox.setMargin(action, new javafx.geometry.Insets(6, 0, 0, 0));
        }
    }
}