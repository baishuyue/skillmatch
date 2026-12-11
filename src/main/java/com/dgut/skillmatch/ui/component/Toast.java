package com.dgut.skillmatch.ui.component;

import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.stage.Popup;
import javafx.util.Duration;

/**
 * 轻提示(设计系统 §5.7):窗口底部居中浮出的非模态提示,
 * 2.6s 自动淡出,不抢焦点、不打断键盘导航。
 *
 * <p>用法:{@code Toast.show(anchorNode, "已收藏岗位", Toast.SUCCESS)}
 * —— anchorNode 任意在显示中的节点(取其窗口)。
 * 仅用于轻量操作反馈(收藏勾选等);重要业务结果仍走 {@code UI.info}
 * 模态提示。深底白字胶囊,success/error 双变体。
 */
public final class Toast {

    public static final String SUCCESS = "toast-success";
    public static final String ERROR = "toast-error";

    private Toast() {
    }

    /**
     * @param anchor 任意已显示节点(用于定位其所属窗口)
     * @param message 提示文字
     * @param variant {@link #SUCCESS} / {@link #ERROR}(其他按 success 处理)
     */
    public static void show(Node anchor, String message, String variant) {
        if (anchor == null || anchor.getScene() == null
                || anchor.getScene().getWindow() == null) {
            return;
        }
        HBox box = new HBox(8);
        box.getStyleClass().add("toast");
        box.getStyleClass().add(ERROR.equals(variant) ? ERROR : SUCCESS);
        Label mark = new Label(ERROR.equals(variant) ? "✕" : "✓");
        mark.getStyleClass().add("toast-mark");
        Label text = new Label(message);
        text.getStyleClass().add("toast-text");
        box.getChildren().addAll(mark, text);
        box.setOpacity(0);

        Popup popup = new Popup();
        popup.setAutoFix(true);
        popup.getContent().add(box);
        popup.show(anchor, 0, 0);

        // 布局完成后按窗口宽度居中(Popup 需要 x/y)。
        box.applyCss();
        box.layout();
        double width = box.getBoundsInLocal().getWidth();
        double x = anchor.getScene().getWindow().getX()
                + (anchor.getScene().getWidth() - width) / 2;
        double y = anchor.getScene().getWindow().getY()
                + anchor.getScene().getHeight() - 72;
        popup.setX(x);
        popup.setY(y);

        FadeTransition in = new FadeTransition(Duration.millis(160), box);
        in.setFromValue(0);
        in.setToValue(1);
        PauseTransition hold = new PauseTransition(Duration.millis(2400));
        FadeTransition out = new FadeTransition(Duration.millis(320), box);
        out.setFromValue(1);
        out.setToValue(0);
        SequentialTransition timeline = new SequentialTransition(in, hold, out);
        timeline.statusProperty().addListener((obs, old, now) -> {
            if (now == javafx.animation.Animation.Status.STOPPED) {
                popup.hide();
            }
        });
        timeline.play();
    }
}