package com.dgut.skillmatch.ui;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

import java.util.List;

/**
 * 能力雷达图(Canvas 手绘):技能等级 level(1-5)按 level/5 归一化。
 * 顶点数 3-12;数据不足时显示占位提示(9.4)。
 */
public final class RadarChart extends Canvas {
    private static final Color GRID = Color.web("#D5DEE9");
    private static final Color AXIS = Color.web("#C2CEDC");
    private static final Color FILL = Color.web("#2F80ED", 0.22);
    private static final Color STROKE = Color.web("#2F80ED");
    private static final Color TEXT = Color.web("#43505E");

    private final List<String> labels;
    private final List<Double> values;

    public RadarChart(double size, List<String> labels, List<Double> values) {
        super(size, size);
        this.labels = List.copyOf(labels);
        this.values = List.copyOf(values);
        draw(getGraphicsContext2D());
    }

    private void draw(GraphicsContext g) {
        double size = getWidth();
        g.clearRect(0, 0, size, size);
        int n = labels.size();
        if (n < 3 || values.size() != n) {
            g.setFill(TEXT);
            g.setFont(Font.font("Microsoft YaHei", 13));
            g.fillText("技能数据不足,至少需要 3 项技能才能绘制雷达图", 12, size / 2);
            return;
        }
        double cx = size / 2;
        double cy = size / 2 + 2;
        double r = size / 2 - 40;

        // 网格环(25% 一档)与轴线
        for (int level = 1; level <= 4; level++) {
            polygonPath(g, cx, cy, r * level / 4, n);
            g.setStroke(GRID);
            g.setLineWidth(1);
            g.stroke();
        }
        for (int i = 0; i < n; i++) {
            double a = angle(i, n);
            g.setStroke(AXIS);
            g.strokeLine(cx, cy, cx + r * Math.cos(a), cy + r * Math.sin(a));
        }

        // 数据多边形
        g.beginPath();
        for (int i = 0; i <= n; i++) {
            int idx = i % n;
            double v = clamp(values.get(idx));
            double a = angle(idx, n);
            double x = cx + r * v * Math.cos(a);
            double y = cy + r * v * Math.sin(a);
            if (i == 0) {
                g.moveTo(x, y);
            } else {
                g.lineTo(x, y);
            }
        }
        g.closePath();
        g.setFill(FILL);
        g.fill();
        g.setStroke(STROKE);
        g.setLineWidth(2);
        g.stroke();

        // 顶点与标签
        g.setFont(Font.font("Microsoft YaHei", 12));
        for (int i = 0; i < n; i++) {
            double v = clamp(values.get(i));
            double a = angle(i, n);
            double x = cx + r * v * Math.cos(a);
            double y = cy + r * v * Math.sin(a);
            g.setFill(STROKE);
            g.fillOval(x - 3, y - 3, 6, 6);

            String label = labels.get(i);
            double lx = cx + (r + 14) * Math.cos(a);
            double ly = cy + (r + 14) * Math.sin(a);
            double textWidth = textWidth(label);
            double tx = lx - textWidth / 2;
            // 画布边界内微调,避免标签截断
            tx = Math.max(2, Math.min(tx, size - textWidth - 2));
            g.setFill(TEXT);
            g.fillText(label, tx, ly + 5);
        }
    }

    private void polygonPath(GraphicsContext g, double cx, double cy, double radius, int n) {
        g.beginPath();
        for (int i = 0; i <= n; i++) {
            double a = angle(i % n, n);
            double x = cx + radius * Math.cos(a);
            double y = cy + radius * Math.sin(a);
            if (i == 0) {
                g.moveTo(x, y);
            } else {
                g.lineTo(x, y);
            }
        }
        g.closePath();
    }

    private double angle(int index, int n) {
        // 第一个顶点在正上方,顺时针分布
        return -Math.PI / 2 + 2 * Math.PI * index / n;
    }

    private static double clamp(Double value) {
        if (value == null || value.isNaN()) {
            return 0;
        }
        return Math.max(0, Math.min(1, value));
    }

    private static double textWidth(String text) {
        Text node = new Text(text);
        node.setFont(Font.font("Microsoft YaHei", 12));
        node.applyCss();
        return node.getBoundsInLocal().getWidth();
    }
}