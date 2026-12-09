package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.SkillMatchException;
import javafx.concurrent.Task;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;

import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * UI 层通用助手(9.5):
 * - db():DB/服务调用放后台守护线程,成功回 FX 线程,失败弹错误框
 *   —— 所有数据库访问都不阻塞界面;
 * - 弹窗与确认框(危险操作二次确认统一走 confirm);
 * - 异常 → 用户可读文案(D.12):业务异常显示原信息,其余统一系统提示。
 */
public final class UI {
    private UI() {
    }

    // ------------------------------------------------------------ 异步执行

    /** 后台线程执行,成功回调(FX 线程),失败弹「操作失败」错误框。 */
    public static <T> void db(Callable<T> work, Consumer<T> onSuccess) {
        db(work, onSuccess, e -> error("操作失败", e));
    }

    /** 后台线程执行,成功/失败分别回调(均在 FX 线程)。 */
    public static <T> void db(Callable<T> work, Consumer<T> onSuccess,
                              Consumer<Throwable> onError) {
        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
        task.setOnSucceeded(event -> onSuccess.accept(task.getValue()));
        task.setOnFailed(event -> onError.accept(task.getException()));
        Thread thread = new Thread(task, "skillmatch-db");
        thread.setDaemon(true);
        thread.start();
    }

    // ------------------------------------------------------------ 弹窗

    public static void info(String message) {
        info("提示", message);
    }

    public static void info(String title, String message) {
        alert(Alert.AlertType.INFORMATION, title, message);
    }

    public static void warn(String title, String message) {
        alert(Alert.AlertType.WARNING, title, message);
    }

    public static void error(String title, Throwable e) {
        alert(Alert.AlertType.ERROR, title, text(e));
    }

    /** 危险操作二次确认(删除/禁用/归档等)。 */
    public static boolean confirm(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, message,
                ButtonType.OK, ButtonType.CANCEL);
        alert.setHeaderText(title);
        return alert.showAndWait().filter(b -> b == ButtonType.OK).isPresent();
    }

    private static void alert(Alert.AlertType type, String title, String message) {
        Alert alert = new Alert(type, message == null ? "" : message,
                ButtonType.OK);
        alert.setHeaderText(title);
        alert.showAndWait();
    }

    // ------------------------------------------------------------ 文案

    /** 异常 → 用户可读文案:SkillMatchException 的 message 面向用户;其余统一兜底。 */
    public static String text(Throwable e) {
        if (e instanceof SkillMatchException se
                && se.getMessage() != null && !se.getMessage().isBlank()) {
            return se.getMessage();
        }
        return "系统繁忙,请稍后重试;若持续出现请联系管理员(SYS-001)";
    }

    // ------------------------------------------------------------ 格式化

    /** 空值显示。 */
    public static String orDash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    /** LocalDate → yyyy-MM-dd;null → —。 */
    public static String date(java.time.LocalDate date) {
        return date == null ? "—" : date.toString();
    }

    /** LocalDateTime → yyyy-MM-dd HH:mm;null → —。 */
    public static String dateTime(java.time.LocalDateTime time) {
        return time == null ? "—" : time.toString().replace('T', ' ').substring(0, 16);
    }

    /** 进度条文本。 */
    public static String percent(int numerator, int denominator) {
        if (denominator <= 0) {
            return "0%";
        }
        return Math.round(numerator * 100.0 / denominator) + "%";
    }

    /** Optional 快捷判空。 */
    public static <T> Optional<T> absent() {
        return Optional.empty();
    }
}