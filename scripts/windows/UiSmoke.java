package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.ui.component.DepartureSplash;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.InputEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Isolated JavaFX rendering test. Not an application entry point: never creates AppContext. */
public final class UiSmoke {
    private static Stage stage;
    private static Path out;
    private static final StringBuilder results = new StringBuilder();
    private static final SessionManager sessions = new SessionManager();

    private static void record(String line) {
        System.out.println(line);
        results.append(line).append('\n');
    }

    private static void check(boolean ok, String step) {
        if (!ok) throw new AssertionError(step);
    }

    private static <T> T fx(Callable<T> work) throws Exception {
        var task = new FutureTask<>(work);
        Platform.runLater(task);
        return task.get(20, TimeUnit.SECONDS);
    }

    public static void main(String[] args) throws Exception {
        int code = 1;
        try {
            out = Files.createTempDirectory(Path.of("."), "ui-check-");
            record("Folder: " + out.getFileName());
            record("java=" + Runtime.version() + " os=" + System.getProperty("os.name")
                    + " arch=" + System.getProperty("os.arch"));
            record("Synthetic UI only; no user account, database, LLM or recommendation test.");
            check(Runtime.version().feature() == 21, "Java 21 is required.");
            Platform.startup(() -> Platform.setImplicitExit(false));
            fx(() -> {
                stage = new Stage();
                var bounds = Screen.getPrimary().getVisualBounds();
                var splash = new DepartureSplash();
                splash.begin();
                splash.setStatus("界面自检中 · 本次不连接数据库，请勿输入信息");
                var scene = new Scene(splash, Math.min(960, bounds.getWidth() - 36),
                        Math.min(640, bounds.getHeight() - 72));
                scene.addEventFilter(InputEvent.ANY, InputEvent::consume);
                SkillMatchApp.applyTheme(scene);
                stage.setTitle("SkillMatch · 界面自动检查（不连接数据库，无需输入）");
                stage.setScene(scene);
                stage.show();
                record("viewport=" + scene.getWidth() + "x" + scene.getHeight()
                        + " scale=" + stage.getOutputScaleX() + "x" + stage.getOutputScaleY());
                return null;
            });
            capture("01-startup", ".splash-title");
            fx(() -> {
                // Set only the empty credentials path. No external input can trigger a login.
                var login = (Parent) ViewLoader.load("login.fxml", null, sessions).root();
                stage.getScene().setRoot(login);
                SkillMatchApp.applyTheme(stage.getScene());
                return null;
            });
            capture("02-login", "#usernameField");
            validateEmptyForm("#loginButton");
            capture("03-login-required", "#errorLabel");
            fx(() -> {
                var loader = new FXMLLoader(UiSmoke.class.getResource("/fxml/register.fxml"));
                loader.setControllerFactory(type -> {
                    check(type == RegisterController.class, "unexpected FXML controller");
                    return new RegisterController(null, sessions, List::of);
                });
                Parent root = loader.load();
                stage.getScene().setRoot(root);
                SkillMatchApp.applyTheme(stage.getScene());
                return null;
            });
            validateEmptyForm("#registerButton");
            capture("04-register-required", "#errorLabel");
            fx(() -> {
                var scroll = (ScrollPane) find("#formScroll");
                scroll.setVvalue(scroll.getVmax());
                return null;
            });
            capture("05-register-end", "#registerButton");
            record("PASS: splash, login, registration, empty-form validation, submit button reachable");
            code = 0;
        } catch (Throwable t) {
            while (t.getCause() != null) t = t.getCause();
            // Only test assertion text may appear in the report; avoid file paths or process details.
            record("FAIL: " + (t instanceof AssertionError ? t.getMessage() : t.getClass().getSimpleName()));
        } finally {
            if (out != null) {
                try { Files.writeString(out.resolve("report.txt"), results); }
                catch (Exception e) { System.err.println("Cannot write report.txt"); code = 1; }
            }
            System.exit(code);
        }
    }

    private static Node find(String selector) {
        Node n = stage.getScene().lookup(selector);
        check(n != null, "missing " + selector);
        return n;
    }

    private static void validateEmptyForm(String button) throws Exception {
        fx(() -> {
            check(((TextField) find("#usernameField")).getText().isEmpty(), "unexpected user input");
            ((Button) find(button)).fire();
            var error = (Label) find("#errorLabel");
            check(error.isVisible() && error.isManaged() && "请输入用户名".equals(error.getText()),
                    "empty username validation " + button);
            return null;
        });
    }

    private static void capture(String name, String selector) throws Exception {
        Thread.sleep(550); // Keep stages visible, allow native layouts and background dictionary callback.
        WritableImage img = fx(() -> {
            check(stage.isShowing(), "window closed before completion");
            Scene scene = stage.getScene();
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            Node n = find(selector);
            Bounds rect = n.localToScene(n.getLayoutBounds());
            check(n.isVisible() && rect.getWidth() > 0 && rect.getHeight() > 0
                    && rect.getMinX() >= -1 && rect.getMaxX() <= scene.getWidth() + 1
                    && rect.getMinY() >= -1 && rect.getMaxY() <= scene.getHeight() + 1,
                    selector + " outside the scene");
            if (selector.equals("#registerButton")) {
                Node view = find("#formScroll .viewport");
                Bounds viewport = view.localToScene(view.getLayoutBounds());
                check(viewport.getMaxY() + 1 >= rect.getMaxY() && viewport.getMinY() - 1 <= rect.getMinY()
                        && viewport.getMaxX() + 1 >= rect.getMaxX() && viewport.getMinX() - 1 <= rect.getMinX(),
                        "registration button clipped after scrolling");
            }
            return scene.snapshot(null); // Application scene only, never the desktop.
        });
        int w = (int) img.getWidth(), h = (int) img.getHeight();
        var data = new int[w * h];
        img.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), data, 0, w);
        var rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        rgb.setRGB(0, 0, w, h, data, 0, w);
        check(ImageIO.write(rgb, "png", out.resolve(name + ".png").toFile()), "PNG writer");
        record(name + " " + w + "x" + h);
    }
}
