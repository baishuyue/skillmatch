package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.model.ApplicationEvent;
import com.dgut.skillmatch.model.ApplicationStage;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.service.ApplicationTrackerService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.IndividualPreparation;
import com.dgut.skillmatch.service.JobComparisonService.Comparison;
import com.dgut.skillmatch.ui.component.Badge;
import com.dgut.skillmatch.ui.component.EmptyState;
import com.dgut.skillmatch.ui.component.Toast;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.event.ActionEvent;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

/** 学生求职手账。进度由本人更新，跟进日期只在应用内提示。 */
public final class ApplicationTrackerPage extends Page {
    private static final int PAGE_SIZE = 6;
    private final TextField search = new TextField();
    private final ComboBox<String> filter = new ComboBox<>();
    private final Label overview = label("读取求职记录…", "card-title");
    private final ToggleGroup stages = new ToggleGroup();
    private final EnumMap<ApplicationStage, Label> counts = new EnumMap<>(ApplicationStage.class);
    private final VBox cards = new VBox(12);
    private final Button reload = button("刷新", "btn-ghost", this::refresh);
    private List<ApplicationEvent> items = List.of();
    private Job initialJob;
    private PracticeEntry initialPractice;
    private int loadRevision;

    /** Only a destination pointer; never seed a personal note with suggested work or results. */
    record PracticeEntry(List<Long> ids, IndividualPreparation.Step step, String title, String company) {
        PracticeEntry { ids = List.copyOf(ids); }
        boolean stillEligible(Comparison fresh) {
            return step.practice() != null && IndividualPreparation.fallback(fresh).contains(step)
                    && fresh.jobs().stream().anyMatch(j -> j.jobId() == step.jobId()
                        && title.equals(j.title()) && company.equals(j.company()));
        }
    }
    private int page;
    private boolean saving;

    public ApplicationTrackerPage(AppContext ctx, SessionManager sessions, Job job) {
        this(ctx, sessions, job, null);
    }

    ApplicationTrackerPage(AppContext ctx, SessionManager sessions, Job job, PracticeEntry practice) {
        super(ctx, sessions);
        initialJob = job;
        initialPractice = practice;
    }

    @Override
    protected void build() {
        search.setId("application-query");
        search.setPrefWidth(210);
        search.setPromptText("搜索岗位、用人单位或城市");
        search.textProperty().addListener((obs, old, value) -> reset());
        filter.setId("application-filter");
        filter.getItems().addAll("全部进度", "今天及逾期", "进行中", "已结束");
        filter.getSelectionModel().selectFirst();
        filter.setOnAction(event -> reset());
        Button add = button("去岗位库选岗", "btn-primary", nav::jobs);
        FlowPane controls = row(search, filter, reload, add);
        controls.getStyleClass().add("toolbar");
        Card header = new Card(overview, stageRail(), controls,
                label("点击阶段筛选，再次点击取消。记录仅本人可见，不会代投简历或对外发送消息。", "muted"));
        getChildren().addAll(header, cards);
        setMinHeight(USE_PREF_SIZE);
    }

    @Override
    java.util.function.Consumer<Page> bookmark() {
        int stageIndex = stages.getToggles().indexOf(stages.getSelectedToggle());
        int selection = filter.getSelectionModel().getSelectedIndex();
        String query = search.getText();
        int position = page;
        return target -> {
            ApplicationTrackerPage tracker = (ApplicationTrackerPage) target;
            // 返回手账只恢复列表状态，不重放从岗位详情触发的“新增记录”操作。
            tracker.initialJob = null;
            tracker.initialPractice = null;
            tracker.search.setText(query);
            tracker.filter.getSelectionModel().select(selection);
            if (stageIndex >= 0) tracker.stages.selectToggle(tracker.stages.getToggles().get(stageIndex));
            tracker.page = position;
        };
    }

    @Override
    public void refresh() {
        // 外层 ScrollPane 在下一次布局时才可能挂载内容；快速返回的查询不要丢在挂载前。
        if (getScene() == null) {
            sceneProperty().addListener(new ChangeListener<>() {
                @Override
                public void changed(ObservableValue<? extends Scene> source, Scene old, Scene now) {
                    if (now != null) {
                        source.removeListener(this);
                        refresh();
                    }
                }
            });
            return;
        }
        Session session = sessions.session();
        reload.setDisable(true);
        cards.setDisable(true);
        PracticeEntry entry = initialPractice;
        int request = ++loadRevision;
        UI.db(() -> {
            if (entry != null && !entry.stillEligible(ctx.jobComparisonService().compare(session, entry.ids())))
                return null;
            return ctx.applicationTracker().board(session);
        }, rows -> {
            if (request != loadRevision || !active(session) || (entry != null && !nav.isCurrent(this))) {
                return;
            }
            if (entry != null && (rows == null || sessions.comparison() == null
                    || !entry.ids().equals(sessions.comparison().ids()) || rows.stream().anyMatch(e ->
                        e.jobId() == entry.step().jobId() && (e.jobStatus() != JobStatus.PUBLISHED
                            || !entry.title().equals(e.title()) || !entry.company().equals(e.company()))))) {
                practiceUnavailable();
                return;
            }
            items = rows;
            reload.setDisable(false);
            cards.setDisable(false);
            render();
            if (entry != null) {
                initialPractice = null;
                var current = items.stream().filter(e -> e.jobId() == entry.step().jobId()).findFirst().orElse(null);
                edit(entry.step().jobId(), entry.title(), entry.company(), current, entry.step().practice().skillName());
            } else if (initialJob != null) {
                Job job = initialJob;
                initialJob = null;
                ApplicationEvent current = items.stream().filter(e -> e.jobId() == job.id())
                        .findFirst().orElse(null);
                edit(job.id(), job.title(), job.companyName(), current);
            }
        }, error -> {
            if (request == loadRevision && active(session)) {
                if (entry != null) {
                    if (nav.isCurrent(this)) practiceUnavailable();
                    return;
                }
                reload.setDisable(false);
                overview.setText("读取失败，请刷新重试");
                UI.error("暂时无法读取求职进度", error);
            }
        });
    }

    private void practiceUnavailable() {
        items = List.of();
        cards.getChildren().clear();
        overview.setText("暂时无法核对这个岗位和练习。请返回岗位对比后重试，未创建记录。");
        reload.setDisable(false);
        cards.setDisable(false);
    }

    private boolean active(Session session) {
        return sessions.session() == session && getScene() != null;
    }

    private HBox stageRail() {
        HBox rail = new HBox();
        rail.getStyleClass().add("stage-rail");
        for (ApplicationStage stage : ApplicationStage.values()) {
            Label count = new Label("0");
            count.getStyleClass().add("stage-count");
            counts.put(stage, count);
            ToggleButton stop = new ToggleButton(stage.label(), count);
            stop.setContentDisplay(ContentDisplay.TOP);
            stop.setId("stage-" + stage.name());
            stop.setToggleGroup(stages);
            stop.setUserData(stage);
            stop.getStyleClass().add("stage-stop");
            stop.setPrefWidth(108);
            stop.setMinWidth(0);
            stop.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(stop, Priority.ALWAYS);
            rail.getChildren().add(stop);
        }
        stages.selectedToggleProperty().addListener((obs, old, next) -> reset());
        return rail;
    }

    private void reset() {
        page = 0;
        render();
    }

    private void render() {
        LocalDate today = ApplicationTrackerService.today();
        long due = items.stream().filter(e -> e.due(today)).count();
        long open = items.stream().filter(e -> !e.stage().finished()).count();
        overview.setText("待跟进 " + due + "    ·    进行中 " + open + "    ·    全部岗位 " + items.size());
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        List<ApplicationEvent> matched = items.stream()
                .filter(e -> switch (filter.getSelectionModel().getSelectedIndex()) {
                    case 1 -> e.due(today);
                    case 2 -> !e.stage().finished();
                    case 3 -> e.stage().finished();
                    default -> true;
                })
                .filter(e -> (e.title() + " " + e.company() + " " + UI.orDash(e.city()))
                        .toLowerCase(Locale.ROOT).contains(query))
                .toList();
        // 站点数按搜索词和进度汇总，选中一站后仍能直接切到其他阶段。
        EnumMap<ApplicationStage, Integer> totals = new EnumMap<>(ApplicationStage.class);
        matched.forEach(e -> totals.merge(e.stage(), 1, Integer::sum));
        counts.forEach((stage, count) -> count.setText(String.valueOf(totals.getOrDefault(stage, 0))));
        var selected = stages.getSelectedToggle();
        List<ApplicationEvent> shown = selected == null ? matched : matched.stream()
                .filter(e -> e.stage() == selected.getUserData()).toList();
        cards.getChildren().clear();
        if (items.isEmpty()) {
            cards.getChildren().add(new EmptyState("从一个想去的岗位开始",
                    "打开岗位详情，选择「记录求职进度」。"));
        } else if (shown.isEmpty()) {
            cards.getChildren().add(new EmptyState("没有符合条件的记录", "可以更换关键词或切回全部进度。",
                    button("清除筛选", "btn-ghost", () -> {
                        stages.selectToggle(null);
                        search.clear();
                        filter.getSelectionModel().selectFirst();
                    })));
        } else {
            int last = (shown.size() - 1) / PAGE_SIZE;
            page = Math.min(page, last);
            if (last > 0) {
                Button prev = button("上一页", "btn-ghost", () -> { page--; render(); });
                Button next = button("下一页", "btn-ghost", () -> { page++; render(); });
                prev.setDisable(page == 0);
                next.setDisable(page == last);
                cards.getChildren().add(row(prev, label((page + 1) + " / " + (last + 1), "muted"), next));
            }
            shown.stream().skip((long) page * PAGE_SIZE).limit(PAGE_SIZE)
                    .forEach(e -> cards.getChildren().add(card(e, today)));
        }
    }

    private Card card(ApplicationEvent item, LocalDate today) {
        FlowPane tags = row(stageBadge(item.stage()));
        if (item.followUpOn() != null) {
            LocalDate date = item.followUpOn();
            tags.getChildren().add(date.isBefore(today) ? Badge.danger("已逾期 · " + date)
                    : date.equals(today) ? Badge.warning("今天跟进") : Badge.neutral("下次跟进 · " + date));
        }
        if (item.jobStatus() != JobStatus.PUBLISHED) {
            tags.getChildren().add(Badge.neutral("岗位已归档"));
        }
        Card card = new Card(tags, label(item.title(), "card-title"),
                label(item.company() + " · " + UI.orDash(item.city())
                        + "    更新于 " + UI.dateTime(item.createdAt()), "muted"));
        card.setId("application-job-" + item.jobId());
        if (item.note() != null) {
            card.getChildren().add(personalNote(item.note()));
        }
        FlowPane actions = row(
                button("更新进度", "btn-primary",
                        () -> edit(item.jobId(), item.title(), item.company(), item)),
                button("时间线", "btn-ghost", () -> history(item)));
        if (item.jobStatus() == JobStatus.PUBLISHED) {
            actions.getChildren().add(button("岗位详情", "btn-ghost", () -> nav.jobDetail(item.jobId())));
        }
        actions.getChildren().add(button("删除记录", "btn-danger", () -> remove(item)));
        card.getChildren().add(actions);
        return card;
    }

    private void history(ApplicationEvent item) {
        Session session = sessions.session();
        cards.setDisable(true);
        reload.setDisable(true);
        UI.db(() -> ctx.applicationTracker().history(session, item.jobId()), rows -> {
            if (!active(session)) {
                return;
            }
            cards.setDisable(false);
            reload.setDisable(false);
            if (rows.isEmpty()) {
                refresh();
                return;
            }
            Dialog<Void> dialog = dialog("求职时间线");
            VBox lines = new VBox(12);
            for (ApplicationEvent e : rows) {
                String when = e.followUpOn() == null ? "" : "   计划跟进 " + e.followUpOn();
                Card entry = new Card(row(stageBadge(e.stage()),
                        label(UI.dateTime(e.createdAt()) + when, "muted")));
                if (e.note() != null) {
                    entry.getChildren().add(personalNote(e.note()));
                }
                lines.getChildren().add(entry);
            }
            ScrollPane scroll = new ScrollPane(lines);
            scroll.setFitToWidth(true);
            scroll.setPrefViewportHeight(330);
            dialog.getDialogPane().setContent(new VBox(10, label(item.title(), "card-title"),
                    label("阶段与备注均为本人填写，不是用人单位的确认。按时间倒序，最多显示最近 50 次更新。", "muted"), scroll));
            dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
            ((Button) dialog.getDialogPane().lookupButton(ButtonType.CLOSE)).setText("关闭");
            dialog.showAndWait();
        }, error -> {
            if (active(session)) {
                cards.setDisable(false);
                reload.setDisable(false);
                UI.error("暂时无法读取时间线", error);
            }
        });
    }

    private void edit(long jobId, String title, String company, ApplicationEvent current) {
        edit(jobId, title, company, current, null);
    }

    private void edit(long jobId, String title, String company, ApplicationEvent current, String practiceSkill) {
        Session session = sessions.session();
        Dialog<Void> dialog = dialog(current == null ? "记录求职进度" : "更新求职进度");
        DialogPane pane = dialog.getDialogPane();
        ComboBox<ApplicationStage> stage = new ComboBox<>();
        stage.setId("application-stage");
        stage.setAccessibleText("当前阶段");
        stage.setConverter(new StringConverter<>() {
            @Override public String toString(ApplicationStage s) { return s == null ? "" : s.label(); }
            @Override public ApplicationStage fromString(String s) { return null; }
        });
        stage.getItems().addAll(ApplicationStage.values());
        stage.setValue(current == null ? ApplicationStage.PREPARING : current.stage());
        stage.setMaxWidth(Double.MAX_VALUE);
        DatePicker when = new DatePicker(current == null ? null : current.followUpOn());
        when.setId("application-date");
        when.setAccessibleText("下次跟进日期");
        when.setEditable(false);
        when.setPromptText("选填");
        FlowPane dateRow = row(when, button("今天", "btn-ghost", () -> when.setValue(ApplicationTrackerService.today())),
                button("清除", "btn-ghost", () -> when.setValue(null)));
        dateRow.setDisable(stage.getValue().finished());
        stage.valueProperty().addListener((obs, old, value) -> dateRow.setDisable(value.finished()));
        TextArea note = new TextArea(current == null ? "" : current.note());
        note.setId("application-note");
        note.setAccessibleText("个人备注");
        note.setWrapText(true);
        note.setPrefRowCount(3);
        note.setPromptText("例如：周四下午二面，准备两个项目案例。请勿填写敏感信息。");
        CheckBox reflect = new CheckBox("改用练习复盘");
        reflect.setId("application-reflect");
        if (practiceSkill != null) {
            reflect.setText("本次复盘：" + practiceSkill);
            reflect.setSelected(true);
            reflect.setDisable(true);
        }
        TextField practiced = new TextField();
        practiced.setId("practice-action");
        practiced.setAccessibleText("我实际做了什么");
        practiced.setPromptText("如：给岗位查询加缓存，并检查下架后的查询");
        TextField observed = new TextField();
        observed.setId("practice-observation");
        observed.setAccessibleText("我观察到的结果（选填）");
        observed.setPromptText("如：首次查询正常；下架后仍能查到旧岗位");
        VBox practice = new VBox(5, label("我实际做了什么", "form-label"), practiced,
                label("我观察到的结果（选填）", "form-label"), observed,
                label("只记你亲自做过或观察到的事，不填隐私或密钥。保存为新的个人记录，旧记录可在时间线查看。", "muted"));
        practice.visibleProperty().bind(reflect.selectedProperty());
        practice.managedProperty().bind(practice.visibleProperty());
        note.visibleProperty().bind(reflect.selectedProperty().not());
        note.managedProperty().bind(note.visibleProperty());
        reflect.selectedProperty().addListener((obs, old, selected) -> {
            if (dialog.isShowing()) pane.getScene().getWindow().sizeToScene();
        });
        Label error = label("", "muted");
        error.setId("application-error");
        VBox body = new VBox(8, label(title + " · " + company, "card-title"),
                label("仅自己记录，不会发送给用人单位。", "muted"),
                label("当前阶段", "form-label"), stage,
                label("下次跟进（首页提醒，结束时清除）", "form-label"), dateRow,
                label("个人备注 · 最多 " + ApplicationTrackerService.NOTE_LIMIT + " 字", "form-label"),
                reflect, note, practice, error);
        VBox conflict = conflictRecovery(dialog, session, jobId);
        body.getChildren().add(conflict);
        pane.setContent(body);
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        Button cancel = (Button) pane.lookupButton(ButtonType.CANCEL);
        ok.setId("application-save");
        ok.setText("保存记录");
        ok.getStyleClass().add("btn-primary");
        cancel.setText("取消");
        dialog.setOnCloseRequest(event -> {
            if (saving) {
                event.consume();
            }
        });
        ok.addEventFilter(ActionEvent.ACTION, action -> {
            action.consume();
            ApplicationStage selected = stage.getValue();
            LocalDate followUp = selected.finished() ? null : when.getValue();
            if (!active(session)) {
                dialog.close();
                return;
            }
            if (saving || conflict.isVisible()) return; // Never retry a superseded revision.
            String text;
            if (reflect.isSelected()) {
                String actionText = trimReflectionInput(practiced.getText());
                String resultText = trimReflectionInput(observed.getText());
                if (actionText.isEmpty()) {
                    error.setText("先写下你实际做过的一件事。");
                    practiced.requestFocus();
                    return;
                }
                text = "我做了：" + actionText + (resultText.isEmpty()
                        ? "" : "\n我观察到：" + resultText);
            } else {
                text = note.getText();
            }
            String normalized = text == null ? "" : text.strip();
            if (normalized.codePointCount(0, normalized.length()) > ApplicationTrackerService.NOTE_LIMIT) {
                error.setText("这条记录超过 " + ApplicationTrackerService.NOTE_LIMIT + " 个字（含栏目名称），请缩短后再保存。");
                return;
            }
            long expectedId = current == null ? 0 : current.id();
            saving = true;
            if (practiceSkill != null) nav.holdRouteChanges(this, true);
            pane.setDisable(true);
            error.setText("正在保存…");
            UI.db(() -> ctx.applicationTracker().save(session, jobId, expectedId, selected, followUp, text),
                    changed -> {
                        saving = false;
                        if (practiceSkill != null) nav.holdRouteChanges(this, false);
                        dialog.close();
                        if (active(session)) {
                            Toast.show(this, changed ? "已保存求职进度" : "进度没有变化", Toast.SUCCESS);
                            refresh();
                        }
                    }, failure -> {
                        saving = false;
                        if (practiceSkill != null) nav.holdRouteChanges(this, false);
                        if (!active(session)) {
                            dialog.close();
                            return;
                        }
                        pane.setDisable(false);
                        if (failure instanceof BusinessException ex && "BIZ-TRACK-STALE".equals(ex.getErrorCode())) {
                            ok.setDisable(true);
                            error.setText("本次修改未保存：这条记录在编辑期间已变化。草稿仍在，可先复制需要的内容。");
                            conflict.setVisible(true);
                            dialog.getDialogPane().getScene().getWindow().sizeToScene();
                        } else {
                            error.setText(UI.text(failure));
                        }
                    });
        });
        var unsubscribe = sessions.whileContextActive(() -> {
            if (dialog.isShowing()) pane.getScene().getWindow().hide();
        });
        try {
            dialog.showAndWait();
        } finally {
            unsubscribe.run();
        }
    }

    /** Read-only comparison after an optimistic-lock rejection; never rebase or submit the draft. */
    private VBox conflictRecovery(Dialog<Void> dialog, Session session, long jobId) {
        TextArea latest = new TextArea();
        latest.setId("application-conflict-latest");
        latest.setAccessibleText("本次读取的最新记录，仅本人填写");
        latest.setEditable(false);
        latest.setWrapText(true);
        latest.setPrefRowCount(3);
        latest.setVisible(false);
        latest.managedProperty().bind(latest.visibleProperty());
        Button view = new Button("核对最新记录");
        view.setId("application-conflict-read");
        view.setOnAction(event -> {
            if (!active(session)) { dialog.close(); return; }
            view.setDisable(true);
            latest.setText("正在读取…");
            latest.setVisible(true);
            dialog.getDialogPane().getScene().getWindow().sizeToScene();
            UI.db(() -> ctx.applicationTracker().history(session, jobId), rows -> {
                if (!dialog.isShowing()) return;
                if (!active(session)) { dialog.close(); return; }
                view.setDisable(false);
                if (rows.isEmpty()) {
                    latest.setText("未读到该岗位的已保存记录。草稿未保存。");
                } else {
                    var row = rows.getFirst(); // history is newest event first, for this student and job only
                    latest.setText("已保存 · 本人记录 · " + UI.dateTime(row.createdAt())
                            + "\n阶段：" + row.stage().label()
                            + "　跟进：" + (row.followUpOn() == null ? "未设置" : row.followUpOn())
                            + "\n备注：" + (row.note() == null ? "未填写" : row.note()));
                }
            }, error -> {
                if (!dialog.isShowing()) return;
                if (!active(session)) { dialog.close(); return; }
                view.setDisable(false);
                latest.setText("未能读取最新记录。草稿未保存，可重新核对。");
            });
        });
        Button discard = button("放弃草稿并刷新列表", "btn-ghost", () -> {
            dialog.close();
            if (active(session)) refresh();
        });
        discard.setId("application-conflict-refresh");
        VBox panel = new VBox(5, row(view, discard), latest);
        panel.setVisible(false);
        panel.managedProperty().bind(panel.visibleProperty());
        return panel;
    }

    private void remove(ApplicationEvent item) {
        if (!UI.confirm("删除「" + item.title() + "」的求职记录？",
                "将一并删除该岗位的全部历史和备注，无法恢复。收藏和求职意向不受影响。")) {
            return;
        }
        Session session = sessions.session();
        cards.setDisable(true);
        reload.setDisable(true);
        UI.db(() -> {
            ctx.applicationTracker().remove(session, item.jobId(), item.id());
            return true;
        }, ok -> {
            if (active(session)) {
                Toast.show(this, "已删除该岗位的求职记录", Toast.SUCCESS);
                refresh();
            }
        }, error -> {
            if (active(session)) {
                UI.error("删除失败", error);
                refresh();
            }
        });
    }

    private Dialog<Void> dialog(String title) {
        Dialog<Void> dialog = new Dialog<>();
        dialog.initOwner(getScene().getWindow());
        dialog.setTitle(title);
        dialog.getDialogPane().setPrefWidth(480);
        dialog.getDialogPane().getStyleClass().add("dialog");
        dialog.getDialogPane().getStylesheets().addAll(getScene().getStylesheets());
        return dialog;
    }

    /** String.strip() misses pasted no-break spaces; preserve all interior text. */
    private static String trimReflectionInput(String text) {
        int start = 0;
        int end = text.length();
        while (start < end) {
            int cp = text.codePointAt(start);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) break;
            start += Character.charCount(cp);
        }
        while (end > start) {
            int cp = text.codePointBefore(end);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) break;
            end -= Character.charCount(cp);
        }
        return text.substring(start, end);
    }

    private static VBox personalNote(String value) {
        return new VBox(3, label("我的记录 · 本人填写，非用人单位反馈", "muted"),
                label(value, "ai-summary"));
    }

    private static Badge stageBadge(ApplicationStage stage) {
        return switch (stage) {
            case OFFER, ACCEPTED -> Badge.success(stage.label());
            case INTERVIEW -> Badge.warning(stage.label());
            default -> Badge.neutral(stage.label());
        };
    }

    private static FlowPane row(Node... nodes) {
        FlowPane row = new FlowPane(10, 8, nodes);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setMinHeight(Region.USE_PREF_SIZE);
        return row;
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMaxWidth(Double.MAX_VALUE);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    private static Button button(String text, String style, Runnable action) {
        Button button = new Button(text);
        button.getStyleClass().add(style);
        button.setOnAction(event -> action.run());
        return button;
    }
}
