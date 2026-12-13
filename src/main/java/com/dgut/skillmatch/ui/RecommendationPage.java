package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.InterestStatus;
import com.dgut.skillmatch.model.InterestType;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.recommendation.AlgorithmVersion;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.repository.JobInterestDao.InterestItem;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService.ProfileView;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 智能推荐页(E.12):画像与推荐摘要卡(完整度%/求职方向/最近生成时间)
 * + 生成按钮与最近一次推荐结果表 + 页底「我的收藏与申请意向」清单
 * (GAP-01/AC-17:取消收藏/撤回意向(确认)/恢复意向,仅学生本人可见)。
 * 学生本人生成;老师(已授权)/管理员在学生工作区代生成(服务层口径)。
 */
public class RecommendationPage extends Page {
    private final Label completenessValue = new Label();
    private final Label directionValue = new Label();
    private final Label latestTimeValue = new Label();
    private final Label summaryHint = new Label(
            "完整度随画像资料补充而提升;求职方向与最近生成时间"
                    + "取自求职偏好与推荐历史。");

    private final Button generateButton = new Button("生成推荐");
    private final ComboBox<String> versionBox = new ComboBox<>();
    private final Label introLabel = new Label(
            "基于技能画像、求职偏好与岗位要求生成 Top-N 匹配;"
                    + "结果可在「推荐历史」中回看。");
    private final Label runBanner = new Label();
    private final TableView<Ranked> table = new TableView<>();
    private final Label emptyLabel =
            new Label("还没有推荐结果,点击「生成推荐」开始。");

    private final TableView<InterestItem> interestTable = new TableView<>();
    private final Label interestHint = new Label(
            "收藏与申请意向为本人专属:取消收藏、撤回意向(需确认)、"
                    + "恢复意向(沿用原备注)即时生效。");

    private long currentRunId;

    public RecommendationPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        completenessValue.getStyleClass().add("kpi-value");
        Label completenessLabel = new Label("画像完整度");
        completenessLabel.getStyleClass().add("kpi-label");
        VBox completenessCard = new VBox(completenessValue, completenessLabel);
        completenessCard.getStyleClass().addAll("kpi-card", "kpi-profile");

        directionValue.getStyleClass().add("kpi-value");
        Label directionLabel = new Label("求职方向");
        directionLabel.getStyleClass().add("kpi-label");
        VBox directionCardBox = new VBox(directionValue, directionLabel);
        directionCardBox.getStyleClass().addAll("kpi-card", "kpi-goal");

        latestTimeValue.getStyleClass().add("kpi-value");
        Label latestTimeLabel = new Label("最近生成时间");
        latestTimeLabel.getStyleClass().add("kpi-label");
        VBox latestTimeCard = new VBox(latestTimeValue, latestTimeLabel);
        latestTimeCard.getStyleClass().addAll("kpi-card", "kpi-date");

        summaryHint.getStyleClass().add("muted");
        summaryHint.setWrapText(true);
        for (VBox card : new VBox[]{completenessCard, directionCardBox, latestTimeCard}) {
            card.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(card, javafx.scene.layout.Priority.ALWAYS);
        }
        latestTimeValue.setWrapText(true);
        latestTimeCard.setMinWidth(176);
        HBox kpiRow = new HBox(14, completenessCard, directionCardBox,
                latestTimeCard);
        Card summaryCard = new Card("画像与推荐摘要", kpiRow, summaryHint);
        getChildren().add(summaryCard);

        generateButton.getStyleClass().add("btn-primary");
        generateButton.setOnAction(event -> generate());
        introLabel.getStyleClass().add("muted");
        introLabel.setWrapText(true);
        versionBox.getItems().addAll(AlgorithmVersion.supportedVersions());
        versionBox.getSelectionModel().select(ctx.config().algorithmVersion());
        versionBox.setPrefWidth(120);
        Label versionLabel = new Label("算法版本");
        versionLabel.getStyleClass().add("form-label");
        HBox actionRow = new HBox(10, generateButton, versionLabel, versionBox);
        if (sessions.role() == Role.STUDENT) {
            actionRow.getChildren().add(EvidencePreview.button(ctx, sessions));
        }
        actionRow.getStyleClass().add("toolbar");
        VBox actionBar = new VBox(10);
        actionBar.getChildren().addAll(actionRow, introLabel);

        TableColumn<Ranked, Integer> rankCol =
                Tables.centered(Tables.column("排名", 60, Ranked::rank));
        TableColumn<Ranked, String> titleCol =
                Tables.column("岗位", 190, r -> r.detail().jobTitle());
        TableColumn<Ranked, String> companyCol =
                Tables.column("用人单位", 150, r -> r.detail().companyName());
        TableColumn<Ranked, String> scoreCol =
                Tables.centered(Tables.column("总分", 80,
                        r -> MatchLevel.formatScore(
                                r.detail().totalScore().doubleValue())));
        TableColumn<Ranked, String> confidenceCol =
                Tables.centered(Tables.column("画像完整度", 110,
                        r -> MatchLevel.formatScore(
                                r.detail().confidence().doubleValue() * 100) + "%"));
        TableColumn<Ranked, String> levelCol =
                Tables.badgeColumn("匹配等级", 110, r -> r.detail().matchLevel());
        table.getColumns().addAll(rankCol, titleCol, companyCol, scoreCol,
                confidenceCol, levelCol);
        Tables.setup(table, "暂无推荐结果");
        table.setMinHeight(240);
        table.setPrefHeight(300);
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Ranked selected = table.getSelectionModel().getSelectedItem();
                if (selected != null && currentRunId > 0) {
                    nav.matchDetail(currentRunId, selected.detail().jobId());
                }
            }
        });

        runBanner.getStyleClass().add("muted");
        emptyLabel.getStyleClass().add("muted");
        Card card = new Card("生成与查看推荐", actionBar, runBanner);
        if (sessions.comparison() != null) {
            JobComparisonTray tray = new JobComparisonTray(ctx, sessions, table, row -> row.detail().jobId());
            tray.visibleProperty().bind(Bindings.createBooleanBinding(
                    () -> table.isVisible() && !table.getItems().isEmpty(),
                    table.visibleProperty(), table.itemsProperty()));
            tray.managedProperty().bind(tray.visibleProperty());
            card.getChildren().add(tray);
        }
        card.getChildren().addAll(table, emptyLabel);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(card);

        if (sessions.role() == Role.STUDENT) {
            TableColumn<InterestItem, String> jobTitleCol = Tables.column("岗位",
                    180, InterestItem::jobTitle);
            TableColumn<InterestItem, String> interestCompanyCol =
                    Tables.column("用人单位", 130, InterestItem::company);
            TableColumn<InterestItem, String> cityCol = Tables.column("城市", 90,
                    item -> UI.orDash(item.city()));
            TableColumn<InterestItem, String> typeCol = Tables.centered(
                    Tables.column("类型", 80, item -> item.type().label()));
            TableColumn<InterestItem, String> statusCol = Tables.centered(
                    Tables.column("状态", 80, item -> item.status().label()));
            TableColumn<InterestItem, String> noteCol = Tables.column("备注", 170,
                    item -> UI.orDash(item.note()));
            TableColumn<InterestItem, String> createdCol =
                    Tables.column("创建时间", 150, item -> UI.dateTime(item.createdAt()));
            TableColumn<InterestItem, String> actionCol = Tables.column("操作", 100,
                    RecommendationPage::actionText);
            actionCol.setCellFactory(column ->
                    new TableCell<InterestItem, String>() {
                        private final Button actionButton = new Button();

                        {
                            actionButton.getStyleClass().add("link-button");
                        }

                        @Override
                        protected void updateItem(String value, boolean empty) {
                            super.updateItem(value, empty);
                            if (empty || value == null) {
                                setGraphic(null);
                                return;
                            }
                            InterestItem item = getTableRow().getItem();
                            actionButton.setText(value);
                            actionButton.setOnAction(event -> handleAction(item));
                            setGraphic(actionButton);
                        }
                    });
            interestTable.getColumns().addAll(jobTitleCol, interestCompanyCol,
                    cityCol, typeCol, statusCol, noteCol, createdCol, actionCol);
            Tables.setup(interestTable, "暂无收藏与申请意向");
            interestHint.getStyleClass().add("muted");
            interestHint.setWrapText(true);
            Card interestCard = new Card("我的收藏与申请意向",
                    interestTable, interestHint);
            VBox.setVgrow(interestCard, javafx.scene.layout.Priority.ALWAYS);
            getChildren().add(interestCard);
        }
    }

    @Override
    public void refresh() {
        UI.db(() -> {
            Session session = sessions.session();
            long id = nav.workingStudentId();
            ProfileView view = ctx.studentService().getProfileView(session, id);
            Student student = view.student();
            Major major = student.majorId() == null ? null
                    : ctx.majorDao().findById(student.majorId()).orElse(null);
            StudentProfile profile = new StudentProfile(student, major,
                    ctx.studentSkillDao().listByStudent(id),
                    view.projects(), view.experiences(), view.certificates(),
                    view.preference().orElse(null));
            double completeness = MatchEngine.profileCompleteness(profile);
            CareerPreference preference = view.preference().orElse(null);
            Long categoryId = preference == null ? null
                    : preference.preferredCategoryId();
            String direction = "未设置";
            if (categoryId != null) {
                direction = ctx.jobCategoryDao().findById(categoryId)
                        .map(JobCategory::name).orElse("未设置");
            }
            List<RecommendationRun> runs =
                    ctx.recommendationService().listRuns(session, id);
            LocalDateTime latestTime = runs.isEmpty() ? null
                    : runs.get(0).createdAt();
            GenerationResult latest =
                    ctx.recommendationService().latestRun(session, id);
            List<InterestItem> interests = session.role() == Role.STUDENT
                    ? ctx.interestService().listInterests(session, id)
                    : List.of();
            return new Loaded(completeness, direction, latestTime, latest,
                    interests);
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        completenessValue.setText(MatchLevel.formatScore(
                loaded.completeness() * 100) + "%");
        directionValue.setText(loaded.direction());
        latestTimeValue.setText(loaded.latestTime() == null
                ? "暂无" : UI.date(loaded.latestTime().toLocalDate()));
        fillTable(loaded.latest());
        interestTable.setItems(FXCollections.observableArrayList(
                loaded.interests()));
    }

    private void fillTable(GenerationResult latest) {
        if (latest == null) {
            currentRunId = 0;
            runBanner.setVisible(false);
            runBanner.setManaged(false);
            table.setVisible(false);
            table.setManaged(false);
            emptyLabel.setVisible(true);
            emptyLabel.setManaged(true);
            return;
        }
        currentRunId = latest.runId();
        runBanner.setVisible(true);
        runBanner.setManaged(true);
        runBanner.setText("算法版本 v" + latest.algorithmVersion()
                + " · 候选 " + latest.candidateCount() + " 个岗位"
                + " · 入榜 Top " + latest.topN());
        table.setVisible(true);
        table.setManaged(true);
        emptyLabel.setVisible(false);
        emptyLabel.setManaged(false);
        List<Ranked> rows = new ArrayList<>();
        List<MatchDetail> all = latest.results();
        for (int i = 0; i < all.size(); i++) {
            rows.add(new Ranked(i + 1, all.get(i)));
        }
        table.setItems(FXCollections.observableArrayList(rows));
    }

    private void generate() {
        generateButton.setDisable(true);
        String version = versionBox.getValue();
        UI.db(() -> {
            Session session = sessions.session();
            long id = nav.workingStudentId();
            return ctx.recommendationService().generate(session, id, version);
        }, result -> {
            generateButton.setDisable(false);
            UI.info("生成完成", "算法 v" + result.algorithmVersion()
                    + " 已生成 Top-" + result.topN() + " 推荐,"
                    + "共评估 " + result.candidateCount() + " 个岗位。");
            refresh();
        }, e -> {
            generateButton.setDisable(false);
            UI.error("生成失败", e);
        });
    }

    // ------------------------------------------------------------ 收藏/意向操作(仅本人)

    private void handleAction(InterestItem item) {
        Session session = sessions.session();
        long job = item.jobId();
        if (item.type() == InterestType.FAVORITE) {
            UI.db(() -> {
                ctx.interestService().removeFavorite(session, job);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
            return;
        }
        if (item.status() == InterestStatus.ACTIVE) {
            boolean confirmed = UI.confirm("撤回申请意向",
                    "确认撤回对「" + item.jobTitle() + "」的申请意向?"
                            + "撤回后可在本表恢复(沿用原备注)。");
            if (!confirmed) {
                return;
            }
            UI.db(() -> {
                ctx.interestService().withdrawIntention(session, job);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
        } else {
            String note = item.note();
            UI.db(() -> {
                ctx.interestService().submitIntention(session, job, note);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
        }
    }

    /** 操作列按钮文案:无可用操作(已关闭)返回 null(不渲染按钮)。 */
    private static String actionText(InterestItem item) {
        if (item.type() == InterestType.FAVORITE) {
            return item.status() == InterestStatus.ACTIVE ? "取消收藏" : null;
        }
        if (item.type() == InterestType.INTENTION) {
            if (item.status() == InterestStatus.ACTIVE) {
                return "撤回意向";
            }
            return item.status() == InterestStatus.WITHDRAWN ? "恢复意向" : null;
        }
        return null;
    }

    // ------------------------------------------------------------ 数据

    private record Ranked(int rank, MatchDetail detail) {
    }

    private record Loaded(double completeness, String direction,
                          LocalDateTime latestTime, GenerationResult latest,
                          List<InterestItem> interests) {
    }
}