package com.dgut.skillmatch.ui.component;

import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;

/**
 * 图标块(设计系统 §5.6):几何字形居中于语义色软底块,
 * 不引入图标库依赖、不使用 emoji。
 *
 * <p>字形取「几何符号」字符(●▲■◆★等),在微软雅黑 / Noto Sans 下
 * 均为文本渲染,无 emoji 化风险;变体与色板语义一一对应:
 * primary/accent/success/warning/danger(颜色见 app.css 与 DESIGN.md)。
 */
public class Icon extends StackPane {

    /** 常用字形常量:圆点 / 三角 / 方块 / 菱形 / 星 / 环。 */
    public static final String DOT = "●";
    public static final String TRIANGLE = "▲";
    public static final String SQUARE = "■";
    public static final String DIAMOND = "◆";
    public static final String STAR = "★";
    public static final String RING = "◎";

    /** 语义变体名(与 app.css .icon-{variant} 系列一致)。 */
    public static final String PRIMARY = "primary";
    public static final String ACCENT = "accent";
    public static final String SUCCESS = "success";
    public static final String WARNING = "warning";
    public static final String DANGER = "danger";

    /**
     * @param glyph   几何字形(如 {@link #DOT})
     * @param variant 语义变体(primary/accent/success/warning/danger),
     *                 null 表示 primary
     */
    public Icon(String glyph, String variant) {
        getStyleClass().add("icon");
        getStyleClass().add("icon-" + (variant == null ? PRIMARY : variant));
        Label mark = new Label(glyph);
        mark.getStyleClass().add("icon-glyph");
        getChildren().add(mark);
    }
}