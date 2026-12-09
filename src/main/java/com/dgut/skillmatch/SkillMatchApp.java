package com.dgut.skillmatch;

import com.dgut.skillmatch.ui.AppContext;
import com.dgut.skillmatch.ui.Navigator;
import com.dgut.skillmatch.ui.SessionManager;
import com.dgut.skillmatch.ui.UI;
import javafx.application.Application;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * 应用入口(9.1):
 * init() 在启动线程装配依赖并建连接池 →
 * start() 显示启动画面,后台线程执行建库/种子数据(幂等)→
 * 成功进入登录页;失败展示可读错误与退出按钮(11.4 故障处置)。
 */
public class SkillMatchApp extends Application {
    private AppContext ctx;

    private RuntimeException initError;

    @Override
    public void init() {
        try {
            ctx = AppContext.create();
        } catch (RuntimeException e) {
            // 初始化失败(如配置缺失):留到 start() 展示可读错误,不静默崩溃
            initError = e;
        }
    }

    @Override
    public void start(Stage stage) {
        stage.setTitle("SkillMatch 学生能力画像与人岗智能匹配平台");
        stage.setMinWidth(960);
        stage.setMinHeight(640);

        if (initError != null) {
            showFatal(stage, "应用初始化失败", "配置加载异常:" + UI.text(initError));
            return;
        }

        VBox splash = new VBox(14);
        splash.getStyleClass().add("splash");
        splash.setAlignment(Pos.CENTER);
        Label title = new Label("SkillMatch");
        title.getStyleClass().add("brand");
        Label status = new Label("正在连接数据库并准备数据…");
        status.getStyleClass().add("muted");
        ProgressBar bar = new ProgressBar(ProgressBar.INDETERMINATE_PROGRESS);
        bar.setPrefWidth(220);
        splash.getChildren().addAll(title, status, bar);

        Scene scene = new Scene(new StackPane(splash), 520, 380);
        scene.getStylesheets().add(cssUrl());
        stage.setScene(scene);
        stage.show();

        Task<Void> init = new Task<>() {
            @Override
            protected Void call() {
                ctx.schemaInitializer().initialize();
                return null;
            }
        };
        init.setOnSucceeded(event -> {
            SessionManager sessions = new SessionManager();
            Navigator navigator = new Navigator(ctx, sessions, stage);
            ctx.setNavigator(navigator);
            navigator.showLogin();
        });
        init.setOnFailed(event -> showFatal(stage, "数据库连接失败",
                UI.text(init.getException())
                        + "\n\n请确认本机 MySQL(127.0.0.1:3307)已启动,"
                        + "以及 .env 中的连接配置是否正确。"));
        Thread thread = new Thread(init, "schema-init");
        thread.setDaemon(true);
        thread.start();
    }

    /** 致命错误画面(ST-08 启动时):标题 + 原因 + 指引 + 退出按钮。 */
    private void showFatal(Stage stage, String title, String message) {
        Label failTitle = new Label(title);
        failTitle.getStyleClass().add("h1");
        Label failText = new Label(message);
        failText.getStyleClass().add("muted");
        failText.setWrapText(true);
        Button close = new Button("退出");
        close.getStyleClass().add("btn-primary");
        close.setOnAction(e -> stage.close());
        VBox box = new VBox(14, failTitle, failText, close);
        box.getStyleClass().add("splash");
        box.setAlignment(Pos.CENTER);
        box.setPrefWidth(420);
        Scene scene = new Scene(new StackPane(box), 520, 380);
        scene.getStylesheets().add(cssUrl());
        stage.setScene(scene);
        stage.show();
    }

    @Override
    public void stop() {
        if (ctx != null) {
            ctx.shutdown();
        }
    }

    public static String cssUrl() {
        return SkillMatchApp.class.getResource("/css/app.css").toExternalForm();
    }

    public static void main(String[] args) {
        launch(args);
    }
}