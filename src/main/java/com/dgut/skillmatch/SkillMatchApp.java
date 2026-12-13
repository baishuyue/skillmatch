package com.dgut.skillmatch;

import com.dgut.skillmatch.ui.AppContext;
import com.dgut.skillmatch.ui.Navigator;
import com.dgut.skillmatch.ui.SessionManager;
import com.dgut.skillmatch.ui.UI;
import com.dgut.skillmatch.ui.component.DepartureSplash;
import javafx.application.Application;
import javafx.concurrent.Task;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.text.Font;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** 在创建连接池前就展示窗口；启动页的每一条状态都来自实际的后台任务。 */
public class SkillMatchApp extends Application {
    private final AtomicReference<AppContext> active = new AtomicReference<>();
    private Task<Void> startup;
    private DepartureSplash splash;

    @Override
    public void start(Stage stage) {
        stage.setTitle("SkillMatch · 学生能力画像与人岗智能匹配平台");
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        // 这里与 JavaFX 布局均使用逻辑像素。为系统标题栏和边框留出空间。
        double width = Math.min(1240, screen.getWidth() - 36);
        double height = Math.min(800, screen.getHeight() - 64);
        stage.setMinWidth(Math.min(820, width));
        stage.setMinHeight(Math.min(540, height));
        splash = new DepartureSplash();
        Scene scene = new Scene(splash, width, height);
        applyTheme(scene);
        stage.setScene(scene);
        stage.show();
        connect(stage);
    }

    private void connect(Stage stage) {
        splash.begin();
        startup = new Task<>() {
            @Override
            protected Void call() {
                AppContext context = AppContext.create();
                active.set(context);
                try {
                    if (isCancelled()) {
                        return null;
                    }
                    updateMessage("正在准备岗位和技能数据…");
                    context.schemaInitializer().initialize();
                    updateMessage("正在打开登录页…");
                    return null;
                } catch (RuntimeException | Error e) {
                    closeContext();
                    throw e;
                } finally {
                    // 即使在 AppContext.create() 期间关闭窗口也释放连接池。
                    if (isCancelled()) {
                        closeContext();
                    }
                }
            }
        };
        startup.messageProperty().addListener((obs, old, status) -> splash.setStatus(status));
        startup.setOnSucceeded(event -> {
            splash.stop();
            AppContext context = active.get();
            if (context == null || !stage.isShowing()) {
                return;
            }
            Navigator navigator = new Navigator(context, new SessionManager(), stage);
            context.setNavigator(navigator);
            navigator.showLogin();
        });
        startup.setOnFailed(event -> splash.failed(UI.text(startup.getException()),
                () -> connect(stage), stage::close));
        Thread thread = new Thread(startup, "skillmatch-startup");
        thread.setDaemon(true);
        thread.start();
    }

    private void closeContext() {
        AppContext context = active.getAndSet(null);
        if (context != null) {
            context.shutdown();
        }
    }

    @Override
    public void stop() {
        if (startup != null) {
            startup.cancel();
        }
        if (splash != null) {
            splash.stop();
        }
        closeContext();
    }

    /** JavaFX CSS 不支持浏览器式的字体回退列表。选择实际安装的中文字体。 */
    public static void applyTheme(Scene scene) {
        if (!scene.getStylesheets().contains(cssUrl())) {
            scene.getStylesheets().add(cssUrl());
        }
        List<String> available = Font.getFamilies();
        for (String family : List.of("Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC",
                "Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC")) {
            if (available.contains(family)) {
                scene.getRoot().setStyle("-fx-font-family: '" + family + "';");
                break;
            }
        }
    }

    public static String cssUrl() {
        return SkillMatchApp.class.getResource("/css/app.css").toExternalForm();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
