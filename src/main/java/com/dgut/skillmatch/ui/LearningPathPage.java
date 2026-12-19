package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.LearningPath;
import com.dgut.skillmatch.model.LearningPathItem;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.PathStatus;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.LearningPathService.PathView;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.ArrayList;
import java.util.List;

/**
 * 学习路径页(E.14):路径列表 / 进行中路径 / 从最近一次推荐生成;
 * 勾选完成(可取消)、完结、归档仅学生本人可操作
 * (老师与管理员只读查看路径与历史,无操作按钮 —— E.14/AC-18)。
 */
public class LearningPathPage extends Page {
    private final ComboBox<JobOption> jobBox = new ComboBox<>();
    private final Button generateButton = new Button("生成学习路径");
    private final Label generateHint = new Label(
            "按最近一次推荐生成。若详情有「下一步练习」，从该必需项开始；可用优势或已填技能补充巩固，步骤数视资料而定。"
                    + "已有进行中路径时需先完结或归档。");
    private final Label emptyActiveLabel = new Label(
            "还没有进行中的学习路径;从匹配详情页「生成学习路径」,"
                    + "或在上方选择目标岗位生成。");
    private final Label pathTitleLabel = new Label();
    private final Label pathMetaLabel = new Label();
    private final ProgressBar pathBar = new ProgressBar();
    private final Label pathProgressLabel = new Label();
    private final VBox stepsBox = new VBox(8);
    private final Button completeButton = new Button("完结路径");
    private final Button archiveButton = new Button("归档路径");
    private final TableView<LearningPath> historyTable = new TableView<>();

    private long activePathId;

    public LearningPathPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        jobBox.setMaxWidth(280);
        jobBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(JobOption option) {
                return option == null ? "" : option.label();
            }

            @Override
            public JobOption fromString(String string) {
                return null;
            }
        });
        generateButton.getStyleClass().add("btn-primary");
        generateButton.setOnAction(event -> generate());
        generateHint.getStyleClass().add("muted");
        generateHint.setWrapText(true);
        HBox generateBox = new HBox(10, jobBox, generateButton);
        generateBox.getStyleClass().add("toolbar");

        pathTitleLabel.getStyleClass().add("card-title");
        pathMetaLabel.getStyleClass().add("muted");
        pathBar.getStyleClass().add("bar-track");
        pathBar.setPrefWidth(360);
        pathProgressLabel.getStyleClass().add("muted");
        emptyActiveLabel.getStyleClass().add("muted");
        emptyActiveLabel.setWrapText(true);

        completeButton.getStyleClass().add("btn-ghost");
        completeButton.setOnAction(event -> complete());
        archiveButton.getStyleClass().add("btn-danger");
        archiveButton.setOnAction(event -> archive());
        HBox pathActions = new HBox(10, completeButton, archiveButton);
        pathActions.getStyleClass().add("toolbar");

        Card generateCard = new Card("生成学习路径", generateBox, generateHint);
        Card activeCard = new Card("进行中的学习路径", pathTitleLabel, pathMetaLabel,
                pathBar, pathProgressLabel, stepsBox, pathActions, emptyActiveLabel);

        TableColumn<LearningPath, String> titleCol = Tables.column("路径标题", 260,
                LearningPath::title);
        TableColumn<LearningPath, String> statusCol = Tables.centered(
                Tables.column("状态", 90, p -> p.status().label()));
        TableColumn<LearningPath, String> createdCol = Tables.column("创建时间", 150,
                p -> UI.dateTime(p.createdAt()));
        historyTable.getColumns().addAll(titleCol, statusCol, createdCol);
        Tables.setup(historyTable, "暂无历史路径");
        historyTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                LearningPath selected = historyTable.getSelectionModel()
                        .getSelectedItem();
                if (selected != null) {
                    showHistory(selected);
                }
            }
        });
        Label historyHint = new Label("双击历史路径查看该路径的完整步骤(只读)。");
        historyHint.getStyleClass().add("muted");
        Card historyCard = new Card("历史路径", historyTable, historyHint);

        VBox.setVgrow(activeCard, javafx.scene.layout.Priority.ALWAYS);
        VBox.setVgrow(historyCard, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(generateCard);
        getChildren().add(activeCard);
        getChildren().add(historyCard);
    }

    @Override
    public void refresh() {
        UI.db(() -> {
            Session session = sessions.session();
            long id = nav.workingStudentId();
            return new Loaded(id,
                    ctx.learningPathService().listPaths(session, id),
                    ctx.learningPathService().activePath(session, id),
                    ctx.recommendationService().latestRun(session, id));
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        boolean selfOperate = sessions.role() == Role.STUDENT && viewingOwn();

        List<JobOption> options = new ArrayList<>();
        GenerationResult latest = loaded.latest();
        if (latest != null && latest.results() != null) {
            for (MatchDetail detail : latest.results()) {
                options.add(new JobOption(detail.jobId(),
                        detail.jobTitle() + " · " + detail.companyName()));
            }
        }
        jobBox.setItems(FXCollections.observableArrayList(options));
        jobBox.setDisable(!selfOperate);
        generateButton.setDisable(!selfOperate || options.isEmpty());
        generateButton.setVisible(selfOperate);
        generateButton.setManaged(selfOperate);
        jobBox.setVisible(selfOperate);
        jobBox.setManaged(selfOperate);
        if (selfOperate && !options.isEmpty()) {
            jobBox.getSelectionModel().selectFirst();
        }

        PathView active = loaded.active();
        if (active == null) {
            activePathId = 0;
            pathTitleLabel.setVisible(false);
            pathTitleLabel.setManaged(false);
            pathMetaLabel.setVisible(false);
            pathMetaLabel.setManaged(false);
            pathBar.setVisible(false);
            pathBar.setManaged(false);
            pathProgressLabel.setVisible(false);
            pathProgressLabel.setManaged(false);
            stepsBox.getChildren().clear();
            pathActionsVisibility(false);
            emptyActiveLabel.setVisible(true);
            emptyActiveLabel.setManaged(true);
            if (latest == null) {
                emptyActiveLabel.setText("还没有推荐结果,先在「智能推荐」生成推荐,"
                        + "再从匹配详情页或此处生成学习路径。");
            } else {
                emptyActiveLabel.setText("还没有进行中的学习路径;从匹配详情页"
                        + "「生成学习路径」,或在上方选择目标岗位生成。");
            }
        } else {
            LearningPath path = active.path();
            activePathId = path.id();
            pathTitleLabel.setVisible(true);
            pathTitleLabel.setManaged(true);
            pathTitleLabel.setText(path.title());
            pathMetaLabel.setVisible(true);
            pathMetaLabel.setManaged(true);
            pathMetaLabel.setText("目标岗位 #" + path.targetJobId()
                    + " · 生成于 " + UI.dateTime(path.createdAt()));
            int total = active.items().size();
            int done = (int) active.items().stream()
                    .filter(LearningPathItem::done).count();
            pathBar.setVisible(true);
            pathBar.setManaged(true);
            pathBar.setProgress(total == 0 ? 0 : done * 1.0 / total);
            pathProgressLabel.setVisible(true);
            pathProgressLabel.setManaged(true);
            pathProgressLabel.setText("已完成 " + done + " / " + total + " 步"
                    + "(已完成步骤可点击勾选取消)");
            stepsBox.getChildren().clear();
            for (LearningPathItem item : active.items()) {
                stepsBox.getChildren().add(stepRow(item, selfOperate));
            }
            pathActionsVisibility(selfOperate && path.status() == PathStatus.ACTIVE);
            emptyActiveLabel.setVisible(false);
            emptyActiveLabel.setManaged(false);
        }

        historyTable.setItems(FXCollections.observableArrayList(loaded.paths()));
    }

    private void pathActionsVisibility(boolean visible) {
        completeButton.setVisible(visible);
        completeButton.setManaged(visible);
        archiveButton.setVisible(visible);
        archiveButton.setManaged(visible);
    }

    /** 步骤行:本人勾选/取消完成;老师与管理员只读显示完成状态。 */
    private HBox stepRow(LearningPathItem item, boolean selfOperate) {
        HBox row = new HBox(10);
        row.getStyleClass().add("path-item");
        if (selfOperate) {
            CheckBox doneBox = new CheckBox(
                    "第 " + item.priority() + " 步 · " + item.skillName());
            doneBox.setSelected(item.done());
            doneBox.setOnAction(event -> toggleDone(item, doneBox));
            row.getChildren().add(doneBox);
        } else {
            Label nameLabel = new Label("第 " + item.priority() + " 步 · "
                    + item.skillName());
            Label stateLabel = new Label(item.done() ? "[已完成]" : "[未完成]");
            stateLabel.getStyleClass().add("muted");
            row.getChildren().add(nameLabel);
            row.getChildren().add(stateLabel);
        }
        Label resourceLabel = new Label(item.resourceTitle() == null
                ? "暂无推荐资源" : "资源:" + item.resourceTitle());
        resourceLabel.getStyleClass().add("muted");
        Label hoursLabel = new Label("预计 "
                + (item.estimatedHours() == null ? 8 : item.estimatedHours())
                + " 小时");
        hoursLabel.getStyleClass().add("muted");
        row.getChildren().add(resourceLabel);
        row.getChildren().add(hoursLabel);
        return row;
    }

    // ------------------------------------------------------------ 操作(仅本人)

    private void toggleDone(LearningPathItem item, CheckBox checkbox) {
        boolean done = checkbox.isSelected();
        checkbox.setDisable(true);
        Session session = sessions.session();
        long itemId = item.id();
        UI.db(() -> {
            ctx.learningPathService().markItemDone(session, itemId, done);
            return true;
        }, ok -> {
            if (!nav.isCurrent(this) || sessions.session() != session) return;
            checkbox.setDisable(false);
            refresh();
        }, e -> {
            if (!nav.isCurrent(this) || sessions.session() != session) return;
            checkbox.setSelected(item.done());
            checkbox.setDisable(false);
            UI.error("勾选失败", e);
            if (nav.isCurrent(this) && sessions.session() == session) refresh();
        });
    }

    private void generate() {
        JobOption option = jobBox.getValue();
        if (option == null) {
            UI.warn("请选择岗位", "请选择要为之生成学习路径的目标岗位");
            return;
        }
        boolean confirmed = UI.confirm("生成学习路径",
                "将基于最近一次推荐中「" + option.label()
                        + "」的技能差距生成学习路径。确定生成吗?");
        if (!confirmed) {
            return;
        }
        generateButton.setDisable(true);
        Session session = sessions.session();
        long job = option.jobId();
        UI.db(() -> {
            ctx.learningPathService().generateFromLatest(session,
                    nav.workingStudentId(), job);
            return true;
        }, ok -> {
            generateButton.setDisable(false);
            UI.info("已生成", "学习路径已生成,可开始按步骤学习。");
            refresh();
        }, e -> {
            generateButton.setDisable(false);
            UI.error("生成失败", e);
        });
    }

    private void complete() {
        boolean confirmed = UI.confirm("完结学习路径",
                "确认把当前学习路径标记为已完成?完结后不可再勾选步骤,"
                        + "归档后可生成新路径。");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long pathId = activePathId;
        UI.db(() -> {
            ctx.learningPathService().completePath(session, pathId);
            return true;
        }, ok -> {
            UI.info("已完结", "学习路径已标记为完成。");
            refresh();
        }, e -> UI.error("操作失败", e));
    }

    private void archive() {
        boolean confirmed = UI.confirm("归档学习路径",
                "归档后该路径不再显示为进行中,可生成新的学习路径。确定归档吗?");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long pathId = activePathId;
        UI.db(() -> {
            ctx.learningPathService().archivePath(session, pathId);
            return true;
        }, ok -> {
            UI.info("已归档", "学习路径已归档,可生成新路径。");
            refresh();
        }, e -> UI.error("操作失败", e));
    }

    // ------------------------------------------------------------ 历史查看(只读)

    private void showHistory(LearningPath path) {
        Session session = sessions.session();
        long pathId = path.id();
        UI.db(() -> ctx.learningPathService().viewPath(session, pathId),
                this::showPathDialog, e -> UI.error("加载失败", e));
    }

    private void showPathDialog(PathView view) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("查看学习路径");
        dialog.setHeaderText(view.path().title());
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.getButtonTypes().add(ButtonType.CLOSE);
        ((Button) pane.lookupButton(ButtonType.CLOSE)).setText("关闭");

        TableView<LearningPathItem> itemTable = new TableView<>();
        TableColumn<LearningPathItem, Integer> priorityCol = Tables.centered(
                Tables.column("顺序", 70, LearningPathItem::priority));
        TableColumn<LearningPathItem, String> skillCol = Tables.column("技能",
                150, LearningPathItem::skillName);
        TableColumn<LearningPathItem, String> resourceCol = Tables.column("推荐资源",
                220, i -> UI.orDash(i.resourceTitle()));
        TableColumn<LearningPathItem, String> hoursCol = Tables.centered(
                Tables.column("预计时长", 90, i -> i.estimatedHours() == null
                        ? "8 小时" : i.estimatedHours() + " 小时"));
        TableColumn<LearningPathItem, String> doneCol = Tables.centered(
                Tables.column("完成状态", 90, i -> i.done() ? "已完成" : "未完成"));
        itemTable.getColumns().addAll(priorityCol, skillCol, resourceCol,
                hoursCol, doneCol);
        Tables.setup(itemTable, "该路径暂无步骤");
        itemTable.setPrefHeight(260);
        itemTable.setPrefWidth(640);
        itemTable.setItems(FXCollections.observableArrayList(view.items()));

        Label meta = new Label("目标岗位 #" + view.path().targetJobId()
                + " · 状态:" + view.path().status().label()
                + " · 生成于 " + UI.dateTime(view.path().createdAt()));
        meta.getStyleClass().add("muted");
        VBox box = new VBox(10, meta, itemTable);
        box.setPadding(new Insets(16, 16, 8, 16));
        pane.setContent(box);
        dialog.showAndWait();
    }

    // ------------------------------------------------------------ 数据

    private record JobOption(long jobId, String label) {
    }

    private record Loaded(long id, List<LearningPath> paths, PathView active,
                          GenerationResult latest) {
    }
}