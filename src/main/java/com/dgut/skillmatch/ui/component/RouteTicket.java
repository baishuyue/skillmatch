package com.dgut.skillmatch.ui.component;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;

/** 可聚焦、可触发的快捷入口，票根和裁切线随票宽伸缩，不缩放文字。 */
public final class RouteTicket extends StackPane {
    private static final Color INK = Color.web("#193459");
    private final Color stock;
    private final Canvas paper = new Canvas();

    public static Button link(String route, String title, String desc, Runnable action) {
        Button button = new Button();
        RouteTicket art = new RouteTicket(route, title, desc);
        button.getStyleClass().add("route-ticket");
        button.setGraphic(art);
        button.setPrefWidth(200);
        button.setMinWidth(0);
        art.prefWidthProperty().bind(button.widthProperty());
        button.setAccessibleText(title + "：" + desc);
        button.setOnAction(event -> action.run());
        return button;
    }

    private RouteTicket(String route, String title, String desc) {
        stock = Color.web(switch (route) {
            case "profile" -> "#c6e7ff";
            case "jobs" -> "#b8eee3";
            case "recommendation" -> "#ffda77";
            default -> "#ffcbbb";
        });
        String code = switch (route) {
            case "profile" -> "PROFILE";
            case "jobs" -> "JOB  LIST";
            case "recommendation" -> "MATCH";
            default -> "STUDY";
        };
        setMinWidth(0);
        setMinHeight(108);
        setPrefHeight(108);
        setMaxHeight(108);
        paper.setManaged(false);
        setMouseTransparent(true);
        Label heading = new Label(title);
        heading.getStyleClass().add("ticket-title");
        HBox top = new HBox(9, new RouteIcon(route), heading);
        top.setAlignment(Pos.CENTER_LEFT);
        Label caption = new Label(desc);
        caption.getStyleClass().add("ticket-caption");
        Label serial = new Label(code + "   /   单程");
        serial.getStyleClass().add("ticket-serial");
        VBox words = new VBox(6, serial, top, caption);
        words.setMinWidth(0);
        words.setAlignment(Pos.CENTER_LEFT);
        StackPane.setMargin(words, new Insets(0, 38, 0, 14));
        getChildren().addAll(paper, words);
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        double w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || (w == paper.getWidth() && h == paper.getHeight())) return;
        paper.setWidth(w);
        paper.setHeight(h);
        GraphicsContext g = paper.getGraphicsContext2D();
        double stub = w - 30;
        g.setFill(stock);
        g.setStroke(INK);
        g.setLineWidth(1.5);
        g.beginPath();
        g.moveTo(1, 1);
        g.lineTo(stub - 6, 1);
        g.bezierCurveTo(stub - 6, 9, stub + 6, 9, stub + 6, 1);
        g.lineTo(w - 1, 1);
        g.lineTo(w - 1, h - 1);
        g.lineTo(stub + 6, h - 1);
        g.bezierCurveTo(stub + 6, h - 9, stub - 6, h - 9, stub - 6, h - 1);
        g.lineTo(1, h - 1);
        g.closePath();
        g.fill();
        g.stroke();
        g.setFill(INK);
        for (int y = 11; y < h - 10; y += 6) g.fillRect(stub, y, 1, 3);
        int y = 14;
        for (int height : new int[]{2, 1, 4, 1, 2, 1, 3, 4, 2, 1, 3, 1, 1, 5, 1, 2, 4, 2, 2, 1}) {
            g.fillRect(stub + 8, y, 14, height);
            y += 2 + height;
        }
        g.fillPolygon(new double[]{stub - 23, stub - 12, stub - 23}, new double[]{15, 21, 27}, 3);
    }
}
