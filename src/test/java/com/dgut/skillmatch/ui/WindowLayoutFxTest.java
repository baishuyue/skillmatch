package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.scene.Scene;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 无需数据库；只在具备桌面环境时显式运行，不弹出窗口。 */
@EnabledIfEnvironmentVariable(named = "SKILLMATCH_FX_TEST", matches = "1")
class WindowLayoutFxTest {
    @Test
    void jobBoardBreakpointDoesNotOscillateWhenPreviewChangesHeight() throws Exception {
        FutureTask<Void> task = new FutureTask<>(() -> {
            // 岗位列表在 960px 切换预览和 336/456px 表格高度。留出的高度介于两者之间。
            Region board = new Region();
            board.prefHeightProperty().bind(Bindings.when(board.widthProperty()
                    .greaterThanOrEqualTo(960)).then(456).otherwise(336));
            VBox page = new VBox(board);
            page.setMinWidth(0);
            var scroll = Navigator.scrollable(page);
            StackPane root = new StackPane(scroll);
            SkillMatchApp.applyTheme(new Scene(root, 966, 400));
            for (int width : new int[]{966, 985, 970, 965, 602, 1220, 966}) {
                root.resize(width, 400);
                Set<Double> sizes = new LinkedHashSet<>();
                for (int pulse = 0; pulse < 20; pulse++) {
                    page.requestLayout();
                    scroll.requestLayout();
                    root.applyCss();
                    root.layout();
                    if (pulse >= 10) sizes.add(board.getWidth());
                }
                System.out.println("width=" + width + " board=" + sizes + " height=" + board.getHeight());
                assertEquals(1, sizes.size(), "静止窗口反复切换布局：" + sizes);
                assertEquals(board.getWidth() >= 960 ? 456 : 336, board.getHeight(), 1);
            }
            return null;
        });
        try {
            Platform.startup(task);
        } catch (IllegalStateException alreadyStarted) {
            Platform.runLater(task);
        }
        task.get(30, TimeUnit.SECONDS);
    }
}
