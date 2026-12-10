package com.dgut.skillmatch;

import javafx.application.Application;

/**
 * 非模块化启动入口(P8-B P1-2,fat jar 的 Main-Class)。
 *
 * <p>JavaFX 21 的模块化 jar 不能直接 shade 合并,故采用非模块化方式:
 * 本类不继承 {@link Application},作为 Main-Class 先于 JavaFX 类加载,
 * 由它指定应用类调用 {@link Application#launch}——这是 JavaFX 11+ 打
 * fat jar 的标准做法(ServicesResourceTransformer 合并服务文件,
 * manifest 指向本类,classpath 方式启动图形栈)。
 *
 * <p>日常开发仍走 {@code mvn javafx:run}/{@code run.sh};fat jar 仅为
 * 免 Maven 环境的演示/分发口径(README「打包与离线运行」)。
 */
public final class Launcher {
    private Launcher() {
    }

    public static void main(String[] args) {
        Application.launch(SkillMatchApp.class, args);
    }
}