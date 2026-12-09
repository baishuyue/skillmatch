package com.dgut.skillmatch.ui;

import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

/** 卡片容器:标题 + 内容,统一 9.1 白底圆角卡片样式。 */
public class Card extends VBox {
    public Card(String title, Node... content) {
        getStyleClass().add("card");
        setSpacing(10);
        Label label = new Label(title);
        label.getStyleClass().add("card-title");
        getChildren().add(label);
        getChildren().addAll(content);
    }

    public Card(Node... content) {
        getStyleClass().add("card");
        setSpacing(10);
        getChildren().addAll(content);
    }
}