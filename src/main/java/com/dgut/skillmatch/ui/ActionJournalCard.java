package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.ActionGuidance.Kind;
import com.dgut.skillmatch.service.ActionJournalService;
import com.dgut.skillmatch.service.ActionJournalService.Entry;
import com.dgut.skillmatch.service.ActionJournalService.Proof;
import com.dgut.skillmatch.service.ActionJournalService.Summary;
import com.dgut.skillmatch.service.ActionJournalService.View;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.JdbcTimes;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** 学生本人主动记录；与可授权的推荐报告分开加载，数据库未迁移不影响报告。 */
final class ActionJournalCard extends Card {
    private final Page page;
    private final Session session;
    private final ActionJournalService service;
    private int request;

    ActionJournalCard(Page page) {
        this.page = page;
        this.session = page.sessions.session();
        this.service = new ActionJournalService(page.ctx.accessService(), page.ctx.tx());
        setId("action-journal");
        setMinWidth(0);
        managedProperty().bind(visibleProperty());
        reset();
    }

    private boolean active() {
        return session != null && session.role() == Role.STUDENT && page.sessions.session() == session
                && page.viewingOwn() && page.nav.isCurrent(page);
    }

    void reset() {
        ++request;
        setVisible(false);
        setDisable(false);
        getChildren().clear();
    }

    private <T> void load(Callable<T> task, Consumer<T> success, Runnable retry) {
        if (!active()) return;
        int token = ++request;
        setDisable(true);
        UI.db(task, result -> {
            if (token != request || !active()) return;
            setDisable(false);
            success.accept(result);
        }, error -> {
            if (token != request || !active()) return;
            reset();
            if (retry != null) {
                getChildren().addAll(line("个人记录暂不可用，请重新读取后再核对。", "muted"),
                        button("journal-reload", "重新读取", retry));
                setVisible(true);
            }
        });
    }

    void detail(long runId, long jobId) {
        reset();
        load(() -> service.view(session, runId, jobId), view -> render(runId, jobId, view),
                () -> detail(runId, jobId));
    }

    private void render(long runId, long jobId, View view) {
        getChildren().clear();
        setVisible(true);
        if (view.focus() == null && view.entry() == null) {
            reset();
            return;
        }
        if (!view.available()) {
            var note = line("当前数据库未启用个人 7 天记录。仍可查看原推荐和核对依据。", "muted");
            note.setId("journal-disabled");
            getChildren().add(note);
            return;
        }
        var focus = view.focus();
        Entry e = view.entry();
        Runnable reload = () -> detail(runId, jobId);
        Button clear = button("journal-clear", "删除记录", () -> {
            if (active() && UI.confirm("删除这条个人记录？", "开始时间与勾选项将永久删除，不影响原推荐和技能自评。")) {
                load(() -> {
                    service.clear(session, runId, jobId, e.id(), e.revision());
                    return true;
                }, ignored -> reload.run(), reload);
            }
        });
        if (e != null && !e.matches(focus)) {
            getChildren().addAll(line("首项建议已变化，原记录不再关联新任务。", "muted"), clear);
            return;
        }
        getChildren().addAll(line("我的 7 天记录  ·  " + focus.skillName() + "  /  "
                        + focus.kind().label(), "card-title"),
                line("只跟进本次首项建议。切换技能不会换目标。仅保存关联信息、时间和勾选状态，不上传作品。"
                        + "本人自报，未经核验，不改变自评或匹配分。", "muted"));
        if (e == null) {
            getChildren().addAll(line("点击后开始计时，7 天为 168 小时。下次从首页「我的 7 天记录」回来。", "ai-summary"),
                    button("journal-start", "开始个人记录", () -> load(() -> service.start(session, runId, jobId),
                            saved -> render(runId, jobId, new View(true, focus, saved)), reload)));
            return;
        }
        var status = line(summary(e), "ai-summary");
        status.setId("journal-status");
        boolean practice = e.kind() == Kind.PRACTICE;
        var work = check("journal-work", practice ? "已保留练习输入和实际结果" : "已留存脱敏的作品片段和结果", e.proof().work());
        var steps = check("journal-steps", practice ? "已写下我完成的关键步骤" : "已注明我独立完成的部分", e.proof().steps());
        var checked = check("journal-checked", "已对照首项的核对示例复查结果", e.proof().checked());
        var save = button("journal-save", "保存自报", () -> {
            var proof = new Proof(work.isSelected(), steps.isSelected(), checked.isSelected());
            load(() -> service.save(session, runId, jobId, e.id(), e.revision(), proof),
                    saved -> render(runId, jobId, new View(true, focus, saved)), reload);
        });
        save.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> e.proof().equals(new Proof(work.isSelected(), steps.isSelected(), checked.isSelected())),
                work.selectedProperty(), steps.selectedProperty(), checked.selectedProperty()));
        var actions = new FlowPane(10, 6, save, clear);
        if (e.proof().ready()) {
            Button skills = button("journal-reflect", "回看技能自评", () -> {
                if (active()) page.nav.skills();
            });
            skills.disableProperty().bind(save.disableProperty().not());
            actions.getChildren().add(skills);
        }
        var criterion = line("核对 " + focus.skillName() + "  ·  " + focus.check(), "ai-summary");
        criterion.setId("journal-criterion");
        getChildren().addAll(status, criterion, work, steps, checked,
                line("仅保存后生效。取消任意一项再保存，会清除齐备时间。", "muted"), actions);
    }

    /** 首页入口始终按本人记录分页，不依赖最近一次推荐仍包含该岗位。 */
    void history() {
        reset();
        load(() -> service.history(session, Long.MAX_VALUE), rows -> {
            if (rows.isEmpty()) return;
            var list = new VBox(8);
            list.setVisible(false);
            list.managedProperty().bind(list.visibleProperty());
            Button show = new Button("我的 7 天记录");
            show.setId("journal-history");
            show.getStyleClass().add("btn-ghost");
            show.setOnAction(event -> {
                if (!active()) return;
                if (!list.isVisible()) showRows(list, rows, true);
                list.setVisible(!list.isVisible());
                show.setText(list.isVisible() ? "收起记录" : "我的 7 天记录");
            });
            getChildren().addAll(show, list);
            setVisible(true);
        }, null);
    }

    private void showRows(VBox list, List<Summary> rows, boolean newest) {
        list.getChildren().clear();
        for (var row : rows.stream().limit(5).toList()) {
            list.getChildren().addAll(line(row.title() + "  ·  " + row.entry().kind().label() + "  ·  " + summary(row.entry()), "ai-summary"),
                    button(null, "回看原推荐", () -> {
                        if (active()) page.nav.matchDetail(row.runId(), row.jobId());
                    }));
        }
        if (rows.size() > 5) {
            list.getChildren().add(button("journal-older", "较早的记录", () ->
                    load(() -> service.history(session, rows.get(4).entry().id()),
                            older -> showRows(list, older, false), this::history)));
        }
        if (!newest) list.getChildren().add(button(null, "回到最新", () ->
                load(() -> service.history(session, Long.MAX_VALUE),
                        latest -> showRows(list, latest, true), this::history)));
    }

    private static String summary(Entry e) {
        String status = switch (e.state()) {
            case OPEN -> "7 天内可继续补充";
            case OVERDUE -> "已过 7 天，仍可补记";
            case WITHIN_WEEK -> "7 天内自报齐备";
            case AFTER_WEEK -> "7 天后补记齐备";
        };
        return "已保存 " + e.proof().count() + "/3  ·  " + status
                + "\n" + (e.readyUtc() == null ? "" : "齐备 " + time(e.readyUtc()) + "  ·  ")
                + "复查 " + time(e.dueUtc()) + "（北京时间）";
    }

    private static String time(LocalDateTime utc) {
        return UI.dateTime(utc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(JdbcTimes.BUSINESS_OFFSET).toLocalDateTime());
    }

    private static Label line(String text, String style) {
        var label = new Label(text);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMinHeight(USE_PREF_SIZE);
        label.getStyleClass().add(style);
        return label;
    }

    private static Button button(String id, String text, Runnable action) {
        var b = new Button(text);
        b.setId(id);
        b.getStyleClass().add("btn-ghost");
        b.setOnAction(event -> action.run());
        return b;
    }

    private static CheckBox check(String id, String text, boolean selected) {
        var box = new CheckBox(text);
        box.setId(id);
        box.setSelected(selected);
        box.setWrapText(true);
        box.setMinHeight(USE_PREF_SIZE);
        return box;
    }
}
