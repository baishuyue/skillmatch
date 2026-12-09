package com.dgut.skillmatch.ui;

import javafx.fxml.FXMLLoader;
import javafx.scene.Node;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;

/**
 * FXML 加载器:控制器统一走 (AppContext, SessionManager) 构造器
 * 由 controllerFactory 创建,依赖注入不需要在 FXML 里写 fx:id 传参。
 */
public final class ViewLoader {

    /** 加载结果:根节点 + 控制器。 */
    public record Loaded(Node root, Object controller) {
    }

    private ViewLoader() {
    }

    public static Loaded load(String fxmlName, AppContext ctx, SessionManager sessions) {
        URL url = ViewLoader.class.getResource("/fxml/" + fxmlName);
        if (url == null) {
            throw new IllegalStateException("缺少 FXML 资源: " + fxmlName);
        }
        FXMLLoader loader = new FXMLLoader(url);
        loader.setControllerFactory(type -> {
            try {
                return type.getConstructor(AppContext.class, SessionManager.class)
                        .newInstance(ctx, sessions);
            } catch (NoSuchMethodException | InstantiationException
                     | IllegalAccessException e) {
                throw new IllegalStateException("无法创建控制器 " + type.getName(), e);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException("控制器构造失败: " + type.getName(),
                        e.getCause());
            }
        });
        try {
            Node root = loader.load();
            return new Loaded(root, loader.getController());
        } catch (IOException e) {
            throw new IllegalStateException("加载 FXML 失败: " + fxmlName, e);
        }
    }
}