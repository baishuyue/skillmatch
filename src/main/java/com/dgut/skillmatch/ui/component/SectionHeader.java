package com.dgut.skillmatch.ui.component;

import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * 区块头(设计系统 §5.2):标题 + 副标题 + 右侧操作区,两端对齐。
 *
 * <pre>
 * 最近推荐                                  [查看全部]
 * 算法版本 v2.0 · 候选 10
 * </pre>
 *
 * <p>替代卡片标题裸 Label:标题区语义化、副标题自动 muted 换行、
 * 操作区(pane)右对齐;需要时用 {@link #actionArea()} 继续填充按钮。
 */
public class SectionHeader extends HBox {

    private final Pane actionArea = new HBox(10);

    /** 标题(无副标题、无操作区)。 */
    public SectionHeader(String title) {
        this(title, null);
    }

    /**
     * @param title    区块标题
     * @param subtitle 副标题(muted;null 不占位)
     * @param actions  右侧操作节点(可空)
     */
    public SectionHeader(String title, String subtitle, Node... actions) {
        getStyleClass().add("section-header");

        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("section-title");
        Label subtitleLabel = new Label(subtitle);
        subtitleLabel.getStyleClass().add("section-subtitle");
        subtitleLabel.setVisible(subtitle != null);
        subtitleLabel.setManaged(subtitle != null);
        VBox titleBox = new VBox(2, titleLabel, subtitleLabel);
        HBox.setHgrow(titleBox, Priority.ALWAYS);

        actionArea.getStyleClass().add("toolbar");
        if (actions != null) {
            actionArea.getChildren().addAll(actions);
        }
        getChildren().addAll(titleBox, actionArea);
    }

    /** 右侧操作区(继续追加按钮用)。 */
    public Pane actionArea() {
        return actionArea;
    }
}