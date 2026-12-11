package com.dgut.skillmatch.ui.component;

import com.dgut.skillmatch.model.MatchLevel;
import javafx.scene.control.Label;

/**
 * 语义徽标(设计系统 §5.4):胶囊底色 + 深色文字,12px bold。
 *
 * <p>匹配等级四色沿用既有 {@code match-badge match-{high|good|medium|low}}
 * class 名(截图口径与旧页面共享);其余语义用 {@code badge-{success|
 * warning|danger|neutral}}。对比度实测见 DESIGN.md §2.1(4.85–6.37:1)。
 */
public class Badge extends Label {

    private Badge(String text, String... classes) {
        super(text);
        for (String clazz : classes) {
            if (clazz != null) {
                getStyleClass().add(clazz);
            }
        }
    }

    /** 匹配等级徽标(高/良好/中等/待提升)。等级为 null 时不显示文字。 */
    public static Badge match(MatchLevel level) {
        if (level == null) {
            return new Badge("—", "match-badge");
        }
        return new Badge(level.label(), "match-badge",
                "match-" + level.cssClass());
    }

    /** 成功(深绿字/浅绿底)。 */
    public static Badge success(String text) {
        return new Badge(text, "badge", "badge-success");
    }

    /** 警告(深棕字/浅黄底)。 */
    public static Badge warning(String text) {
        return new Badge(text, "badge", "badge-warning");
    }

    /** 危险(深红字/浅红底)。 */
    public static Badge danger(String text) {
        return new Badge(text, "badge", "badge-danger");
    }

    /** 中性(深灰蓝字/浅灰蓝底)。 */
    public static Badge neutral(String text) {
        return new Badge(text, "badge", "badge-neutral");
    }
}