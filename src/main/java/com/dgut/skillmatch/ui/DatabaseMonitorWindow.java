package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.database.DatabaseInspector.Snapshot;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.DatabaseMonitorService;
import com.dgut.skillmatch.service.Session;
import javafx.animation.PauseTransition;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

/** 一个主界面只拥有一个巡检窗口。首次核验前不建窗，换账号或进入学生工作区即清屏。 */
final class DatabaseMonitorWindow {
    private final Stage owner;
    private final SessionManager sessions;
    private final DatabaseMonitorService service;
    private final ReadOnlyBooleanWrapper busy = new ReadOnlyBooleanWrapper();
    private final PauseTransition expiry = new PauseTransition(Duration.minutes(2));
    private Stage stage;
    private DatabaseMonitorView view;
    private long generation;

    DatabaseMonitorWindow(Stage owner, SessionManager sessions, DatabaseMonitorService service) {
        this.owner = owner;
        this.sessions = sessions;
        this.service = service;
        owner.showingProperty().addListener((obs, before, showing) -> {
            if (!showing) close();
        });
        expiry.setOnFinished(event -> {
            if (view != null) view.clear("快照已过期，请刷新后继续查看。");
        });
    }

    ReadOnlyBooleanProperty busyProperty() {
        return busy.getReadOnlyProperty();
    }

    void open() {
        if (busy.get()) return;
        Session session = sessions.session();
        Long target = sessions.targetStudentId();
        if (!owner.isShowing() || session == null || session.role() != Role.ADMIN || target != null) {
            close();
            return;
        }
        if (stage != null) {
            stage.setIconified(false);
            stage.toFront();
            view.clear("正在重新核验管理员身份并读取数据库…");
        }
        expiry.stop();
        busy.set(true);
        long request = ++generation;
        UI.db(() -> service.inspect(session, target), result -> {
            if (!accept(request, session)) return;
            present(result);
        }, error -> {
            if (!accept(request, session)) return;
            if (error instanceof AuthenticationException || error instanceof AuthorizationException) close();
            if (view == null) UI.warn("无法查看数据库", UI.text(error));
            else view.clear(UI.text(error));
        });
    }

    private boolean accept(long request, Session session) {
        if (generation != request) return false;
        busy.set(false);
        if (!owner.isShowing() || sessions.session() != session || sessions.targetStudentId() != null) {
            close();
            return false;
        }
        return true;
    }

    private void present(Snapshot result) {
        if (stage == null) {
            stage = new Stage();
            stage.initOwner(owner);
            stage.setTitle("SkillMatch · 数据库监控");
            view = new DatabaseMonitorView(this::open, this::close, busyProperty());
            Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
            double width = Math.min(1040, bounds.getWidth() - 40);
            double height = Math.min(700, bounds.getHeight() - 80);
            stage.setMinWidth(Math.min(760, width));
            stage.setMinHeight(Math.min(450, height));
            Scene scene = new Scene(view, width, height);
            SkillMatchApp.applyTheme(scene);
            scene.getStylesheets().add(getClass().getResource("/css/database-monitor.css").toExternalForm());
            scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F5), this::open);
            scene.getAccelerators().put(new KeyCodeCombination(KeyCode.ESCAPE), this::close);
            stage.setScene(scene);
            stage.setOnHidden(event -> close());
        }
        view.show(result);
        if (!stage.isShowing()) stage.show();
        expiry.playFromStart();
    }

    void close() {
        generation++;
        busy.set(false);
        expiry.stop();
        if (stage != null) {
            stage.setOnHidden(null);
            view.clear("");
            stage.close();
            view = null;
            stage = null;
        }
    }
}
