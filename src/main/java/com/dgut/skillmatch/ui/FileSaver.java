package com.dgut.skillmatch.ui;

import javafx.scene.Node;
import javafx.stage.FileChooser;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 文件保存助手(F-06/F-03):FileChooser 必须在 FX 线程弹窗,
 * 取数与写文件在 UI.db 后台任务里做。两步走:
 * pickSaveFile(FX 线程)→ writeText(后台线程)。
 */
public final class FileSaver {
    private FileSaver() {
    }

    /** 弹出保存对话框(FX 线程调用):返回目标文件;用户取消 → null。 */
    public static File pickSaveFile(Node owner, String defaultFileName,
                                     String filterDescription) {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName(defaultFileName);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                filterDescription, extensionOf(defaultFileName)));
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("所有文件", "*.*"));
        return chooser.showSaveDialog(owner == null ? null : owner.getScene().getWindow());
    }

    /** UTF-8 写出文本(CSV 内容自带 BOM 时 BOM 一并落盘)。 */
    public static void writeText(File file, String content) throws IOException {
        Files.writeString(file.toPath(), content, StandardCharsets.UTF_8);
    }

    /** 文件名后缀 → 过滤器(无后缀按所有文件)。 */
    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            return "*" + name.substring(dot);
        }
        return "*.*";
    }
}