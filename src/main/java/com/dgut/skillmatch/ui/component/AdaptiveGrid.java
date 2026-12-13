package com.dgut.skillmatch.ui.component;

import javafx.application.Platform;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;

/** 卡片按可用宽度换行，避免在缩放或窄窗口里把标题挤成单字列。 */
public final class AdaptiveGrid extends GridPane {
    private final int capacity;
    private int columns;

    public AdaptiveGrid(int minCardWidth, Region... cards) {
        this.capacity = cards.length;
        setHgap(14);
        setVgap(14);
        setMinWidth(0);
        for (Region card : cards) {
            card.setMaxWidth(Double.MAX_VALUE);
            getChildren().add(card);
        }
        arrange(1);
        widthProperty().addListener((obs, old, value) -> {
            int fit = (int) ((value.doubleValue() + getHgap()) / (minCardWidth + getHgap()));
            if (capacity == 4 && fit == 3) {
                fit = 2;
            }
            arrange(Math.clamp(fit, 1, capacity));
        });
    }

    private void arrange(int count) {
        if (columns == count) {
            return;
        }
        // 当前脉冲计算了旧行数的高度；下一个布局脉冲更新父容器的首选高度。
        if (columns != 0) {
            Platform.runLater(this::requestLayout);
        }
        columns = count;
        getColumnConstraints().clear();
        for (int i = 0; i < columns; i++) {
            ColumnConstraints slot = new ColumnConstraints();
            slot.setPercentWidth(100.0 / columns);
            getColumnConstraints().add(slot);
        }
        for (int i = 0; i < capacity; i++) {
            setConstraints(getChildren().get(i), i % columns, i / columns);
        }
    }
}
