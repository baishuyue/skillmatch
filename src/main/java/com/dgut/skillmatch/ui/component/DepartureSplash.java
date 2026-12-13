package com.dgut.skillmatch.ui.component;

import javafx.animation.AnimationTimer;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.transform.Affine;
import javafx.scene.transform.Rotate;

import java.util.Arrays;
import java.util.Comparator;

/**
 * 以折纸飞机为主题的 3D 启动页。用 JavaFX 3D 变换、透视投影和深度排序在
 * Canvas 上绘制四个折面，不依赖 SCENE3D 或独显，软件渲染亦能保持相同的轮廓。
 */
public final class DepartureSplash extends StackPane {
    private final Label status = new Label();
    private final Label title = new Label("SkillMatch");
    private final ProgressBar progress = new ProgressBar();
    private final VBox panel = new VBox(10);
    private final Plane plane = new Plane();
    private final boolean reducedMotion = Boolean.getBoolean("skillmatch.reducedMotion")
            || "true".equalsIgnoreCase(System.getenv("SKILLMATCH_REDUCED_MOTION"));

    public DepartureSplash() {
        getStyleClass().add("departure");
        title.getStyleClass().add("splash-title");
        status.getStyleClass().add("splash-status");
        status.setWrapText(true);
        status.setMaxWidth(540);
        progress.getStyleClass().add("flight-progress");
        progress.setMaxWidth(320);
        panel.setAlignment(Pos.BOTTOM_LEFT);
        panel.setMinHeight(Region.USE_PREF_SIZE);
        panel.getStyleClass().add("departure-panel");
        ScrollPane scroll = new ScrollPane(panel);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        scroll.getStyleClass().add("departure-scroll");
        scroll.setFocusTraversable(false);
        plane.setMouseTransparent(true);
        plane.setManaged(false);
        getChildren().addAll(plane, scroll);
        // Never let a hidden splash continue ticking after a scene change.
        sceneProperty().addListener((obs, old, scene) -> {
            if (scene == null) {
                stop();
            }
        });
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        plane.relocate(getWidth() * .70 - plane.getWidth() / 2, getHeight() * .34 - plane.getHeight() / 2);
    }

    public void begin() {
        title.setText("SkillMatch");
        setStatus("正在加载配置并连接数据库…");
        panel.getChildren().setAll(title, status);
        if (!reducedMotion) {
            panel.getChildren().add(progress);
            plane.play();
        }
    }

    public void setStatus(String value) {
        status.setText(value);
    }

    public void failed(String message, Runnable retry, Runnable quit) {
        stop();
        title.setText("启动未完成");
        setStatus(message + "\n请检查 MySQL 是否已启动，以及数据库连接配置是否正确。");
        Button again = new Button("重新连接");
        again.setId("retryStartup");
        again.setDefaultButton(true);
        again.getStyleClass().add("flight-action");
        again.setOnAction(e -> retry.run());
        Button close = new Button("退出");
        close.getStyleClass().add("flight-quit");
        close.setOnAction(e -> quit.run());
        panel.getChildren().setAll(title, status, new HBox(10, again, close));
    }

    public void stop() {
        plane.timer.stop();
        panel.getChildren().remove(progress);
    }

    private static final class Plane extends Canvas {
        // 折纸模型：机头、左翼、左折、机腹、右折、右翼，绕机头折成四个三角面。
        private static final double[] VERTICES = {
                82, -3, 0, -55, -11, -57, -35, 0, -6,
                -34, 24, 0, -35, 0, 6, -55, -11, 57
        };
        private static final Color[] COLORS = {
                Color.web("#fff8d6"), Color.web("#d48769"), Color.web("#ffc796"), Color.WHITE
        };
        private final double[] xyz = new double[VERTICES.length];
        private final Integer[] faces = {1, 2, 3, 4};
        private final AnimationTimer timer = new AnimationTimer() {
            private long first;
            private long last;
            @Override public void handle(long now) {
                if (first == 0) {
                    first = now;
                }
                if (now - last >= 30_000_000) {
                    draw((now - first) / 1e9);
                    last = now;
                }
            }
        };

        private Plane() {
            super(320, 230);
            draw(0);
        }

        private void play() {
            timer.start();
        }

        private void draw(double seconds) {
            GraphicsContext g = getGraphicsContext2D();
            g.clearRect(0, 0, getWidth(), getHeight());
            double cx = 160 + 38 * Math.sin(seconds * .7);
            double cy = 115 + 19 * Math.cos(seconds * 1.65);
            Affine pose = new Affine();
            pose.appendRotation(-12 + 6 * Math.sin(seconds * 1.65), 0, 0, 0, Rotate.Z_AXIS);
            pose.appendRotation(-26 + 14 * Math.cos(seconds), 0, 0, 0, Rotate.Y_AXIS);
            pose.appendRotation(-23 + 27 * Math.sin(seconds * 1.4), 0, 0, 0, Rotate.X_AXIS);
            pose.transform3DPoints(VERTICES, 0, xyz, 0, 6);
            for (int i = 0; i < xyz.length; i += 3) {
                double perspective = 330 / (370 + xyz[i + 2] + 32 * Math.sin(seconds));
                xyz[i] = cx + xyz[i] * perspective;
                xyz[i + 1] = cy + xyz[i + 1] * perspective;
            }
            Arrays.sort(faces, Comparator.comparingDouble(i -> -(xyz[3 * i + 2] + xyz[3 * i + 5])));
            for (int i : faces) {
                int k = 3 * i;
                g.setFill(COLORS[i - 1]);
                g.beginPath();
                g.moveTo(xyz[0], xyz[1]);
                g.lineTo(xyz[k], xyz[k + 1]);
                g.lineTo(xyz[k + 3], xyz[k + 4]);
                g.closePath();
                g.fill();
                g.setStroke(Color.web("#ffebbd", .8));
                g.setLineWidth(.8);
                g.stroke();
            }
        }
    }
}
