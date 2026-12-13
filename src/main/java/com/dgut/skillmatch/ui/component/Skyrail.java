package com.dgut.skillmatch.ui.component;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;

import java.util.Locale;

/** 青空求职线。插画裁切和漫画分镜随容器重绘，文字、按钮保持原生及可访问。 */
public final class Skyrail extends StackPane {
    private enum Panel { COVER, CHAPTER, PASS }

    private final Canvas art = new Canvas();
    private final Panel panel;
    private final boolean character;

    private Skyrail(Panel panel, boolean character, double height) {
        this.panel = panel;
        this.character = character;
        art.setManaged(false);
        art.setMouseTransparent(true);
        getChildren().add(art);
        setMinWidth(0);
        setMinHeight(height);
        setPrefHeight(height);
        setMaxHeight(height);
        setAlignment(Pos.CENTER_LEFT);
    }

    public static String number(int station) {
        return String.format(Locale.ROOT, "%02d", station);
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        return label;
    }

    public static Skyrail pass() {
        Skyrail rail = new Skyrail(Panel.PASS, false, 78);
        VBox words = new VBox(1, label("青空求职线", "line-name"),
                label("SKYRAIL   /   EXPRESS", "line-code"));
        words.getStyleClass().add("pass-words");
        rail.getChildren().add(words);
        return rail;
    }

    public static Skyrail cover(Label name, Label description, Button explore) {
        Skyrail cover = new Skyrail(Panel.COVER, true, 248);
        name.getStyleClass().add("cover-greeting");
        name.setMinWidth(0);
        description.getStyleClass().add("cover-caption");
        description.setWrapText(true);
        explore.getStyleClass().add("cover-action");
        VBox words = new VBox(10, label("01   /   DEPARTURE", "cover-kicker"), name, description, explore);
        words.getStyleClass().add("cover-words");
        words.setMinWidth(0);
        words.maxWidthProperty().bind(cover.widthProperty().multiply(.415));
        cover.getChildren().add(words);
        Label seal = label("青 空\n始 发", "cover-seal");
        StackPane.setAlignment(seal, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(seal, new Insets(0, 20, 20, 0));
        cover.getChildren().add(seal);
        return cover;
    }

    public static Skyrail chapter(String title, String route, int station) {
        boolean portrait = switch (route) {
            case "profile", "skills", "projects", "experiences", "certificates",
                    "preference", "recommendation", "resume-analysis", "ai" -> true;
            default -> false;
        };
        Skyrail chapter = new Skyrail(Panel.CHAPTER, portrait, 74);
        VBox words = new VBox(1, label("STATION    " + number(station) + "    /    SKYRAIL", "cover-kicker"),
                label(title, "chapter-title"));
        words.getStyleClass().add("chapter-words");
        chapter.getChildren().add(words);
        return chapter;
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        double w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || (w == art.getWidth() && h == art.getHeight())) return;
        art.setWidth(w);
        art.setHeight(h);
        GraphicsContext g = art.getGraphicsContext2D();
        double edge = panel == Panel.COVER ? .39 * w : Math.min(275, .36 * w);
        double x = panel == Panel.PASS ? 0 : edge - h * .19;
        Image image = DepartureArt.illustration(character);
        double scale = Math.max((w - x) / image.getWidth(), h / image.getHeight());
        double sw = (w - x) / scale, sh = h / scale;
        double sx = Math.clamp(image.getWidth() * (character ? .421 : .80) - sw / 2, 0, Math.max(0, image.getWidth() - sw));
        double sy = Math.clamp(image.getHeight() * (character ? .358 : .578) - sh / 2, 0, Math.max(0, image.getHeight() - sh));
        g.drawImage(image, sx, sy, sw, sh, x, 0, w - x, h);
        if (panel == Panel.PASS) {
            g.setFill(new LinearGradient(0, 0, .95, .4, true, CycleMethod.NO_CYCLE,
                    new Stop(0, Color.web("#0b2055", .98)), new Stop(1, Color.web("#0b2055", .22))));
            g.fillRect(0, 0, w, h);
            g.setFill(Color.web("#ffbd41"));
            g.fillRect(0, h - 3, w * .4, 3);
            return;
        }
        double bend = h * .19;
        for (int i = 2; i >= 0; i--) {
            double end = edge + i * (panel == Panel.COVER ? 6 : 4);
            g.setFill(Color.web(switch (i) {
                case 2 -> "#ffbf49";
                case 1 -> "#fff7db";
                default -> "#102c64";
            }));
            g.fillPolygon(new double[]{0, end + bend, end - bend, 0}, new double[]{0, 0, h, h}, 4);
        }
        g.setFill(Color.web("#74b9ff", .17));
        for (int row = 0; row < 9; row++) {
            for (int col = row; col < 14; col++) {
                g.fillOval(edge + bend - 9 - col * 7, row * 7 + 4, 2, 2);
            }
        }
        g.setFill(Color.web("#ff6646"));
        g.fillRect(0, 0, 5, h);
        g.setStroke(Color.web("#162e57"));
        g.setLineWidth(2);
        g.strokeRect(1, 1, w - 2, h - 2);
    }
}
