package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.model.LearningResource;
import com.dgut.skillmatch.service.IndividualPreparation.Step;
import com.dgut.skillmatch.service.JobComparisonService.UnavailableJobsException;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;

import static com.dgut.skillmatch.ui.JobComparisonTray.action;

/** A read-only drawer inside the originating job; it never opens a browser or creates a learning path. */
final class PracticeResourcePanel extends VBox {
    private final Step step;
    private final BooleanSupplier current;
    private final Callable<Optional<List<LearningResource>>> fetch;
    private final Runnable refreshComparison;
    private final VBox body = new VBox(5);
    private final Button toggle;
    private int request;
    private boolean open;

    PracticeResourcePanel(Step step, String jobName, BooleanSupplier current,
            Callable<Optional<List<LearningResource>>> fetch, Runnable refreshComparison) {
        super(4);
        this.step = step;
        this.current = current;
        this.fetch = fetch;
        this.refreshComparison = refreshComparison;
        this.toggle = action("resources-" + step.jobId(), "查看练习资料", "btn-ghost");
        toggle.setAccessibleText(jobName + "：" + step.practice().skillName() + "练习资料");
        toggle.setOnAction(e -> {
            if (!current.getAsBoolean()) return;
            open = !open;
            ++request;
            body.setVisible(open);
            toggle.setText(open ? "收起练习资料" : "查看练习资料");
            if (open) load();
            else {
                body.getChildren().clear();
                toggle.requestFocus();
            }
        });
        body.setVisible(false);
        body.managedProperty().bind(body.visibleProperty());
        setMinWidth(0);
        getChildren().addAll(toggle, body);
    }

    private boolean live(int token) {
        return open && token == request && current.getAsBoolean();
    }

    private void load() {
        if (!open || !current.getAsBoolean()) return;
        int token = ++request;
        body.getChildren().setAll(line("正在核对当前岗位与练习资料…"));
        UI.db(fetch, result -> {
            if (!live(token)) return;
            if (result.isEmpty()) {
                stale();
                return;
            }
            var rows = result.get().stream().filter(r -> r != null && r.skillId() == step.practice().skillId()
                    && r.title() != null && !r.title().isBlank()).toList();
            body.getChildren().clear();
            if (rows.isEmpty()) {
                body.getChildren().add(line("还没有收录这项技能的资料。仍可按上面的练习与验收要求自己动手。"));
                return;
            }
            body.getChildren().add(line("站内资料目录 · " + step.practice().skillName()
                    + "。供查找和练习，不是招聘方指定课程；查看不会更改自评。"));
            for (var row : rows) {
                String meta = (row.type() == null ? "" : " · " + row.type().label())
                        + (row.difficulty() == null ? "" : " · " + row.difficulty().label())
                        + (row.estimatedHours() == null || row.estimatedHours() <= 0 ? "" : " · 目录预计 " + row.estimatedHours() + " 小时");
                body.getChildren().add(line(row.title() + meta));
                if (usableAddress(row.url())) {
                    var field = new TextField(row.url().strip());
                    field.setEditable(false);
                    field.setAccessibleText(row.title() + "，可复制的网址");
                    field.getStyleClass().add("resource-address");
                    body.getChildren().add(field);
                } else {
                    body.getChildren().add(line("未收录可用网址，可按标题查找。"));
                }
            }
        }, error -> {
            if (!live(token)) return;
            if (error instanceof AuthorizationException || error instanceof AuthenticationException) {
                refreshComparison.run();
            } else if (error instanceof UnavailableJobsException) {
                stale();
            } else {
                var retry = action("resource-retry-" + step.jobId(), "重新读取资料", "btn-ghost");
                retry.setOnAction(e -> { if (live(token)) load(); });
                body.getChildren().setAll(line("资料暂时没能读到，不能判断是否已收录。"), retry);
            }
        });
    }

    private void stale() {
        var refresh = action("refresh-gap-" + step.jobId(), "刷新岗位对比", "btn-ghost");
        refresh.setOnAction(e -> { if (open && current.getAsBoolean()) refreshComparison.run(); });
        body.getChildren().setAll(line("岗位、自评或优先练习已变化，请刷新后按最新差距准备。"), refresh);
    }

    // Addresses are selectable text, never auto-opened, fetched, guessed or persisted.
    private static boolean usableAddress(String raw) {
        if (raw == null || raw.isBlank()) return false;
        try {
            var uri = URI.create(raw.strip());
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null;
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static Label line(String value) {
        var label = new Label(value);
        label.getStyleClass().add("compare-note");
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMinHeight(USE_PREF_SIZE);
        return label;
    }
}
