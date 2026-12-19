package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.LearningPathItem;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.JobAlertService;
import com.dgut.skillmatch.service.JobAlertService.AlertConditions;
import com.dgut.skillmatch.service.JobAlertService.AlertView;
import com.dgut.skillmatch.service.LearningPathService.PathView;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import com.dgut.skillmatch.ui.component.AdaptiveGrid;
import com.dgut.skillmatch.ui.component.Skyrail;
import com.dgut.skillmatch.ui.component.RouteTicket;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/** 学生首页(E.3):欢迎 + 快捷入口 + 最近一次推荐(Top 5)+ 学习路径进度。 */
public class HomePage extends Page {
    private final Label welcomeTitle = new Label();
    private final Label subtitle =
            new Label("从技能画像到岗位推荐，发现适合你的下一站。");
    private final Label runBanner = new Label();
    private final TableView<Ranked> latestTable = new TableView<>();
    private final Label emptyRunLabel =
            new Label("完善技能画像后，生成第一份岗位推荐。");
    private final Label pathTitle = new Label();
    private final Label pathProgress = new Label();
    private final ProgressBar pathBar = new ProgressBar();
    private final Label emptyPathLabel =
            new Label("在匹配详情页选择目标岗位，生成专属学习路径。");

    // F-04:岗位订阅提醒卡(有启用中的订阅才显示)。
    private final Label alertTitle = new Label("岗位订阅提醒");
    private final VBox alertLines = new VBox(6);
    private Card alertCard;

    private ActionJournalCard journal;
    private long latestRunId;

    public HomePage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        welcomeTitle.setText("你好，" + displayName() + "！");
        welcomeTitle.setTooltip(new Tooltip(welcomeTitle.getText()));
        Button explore = new Button("探索岗位    →");
        explore.setOnAction(event -> nav.jobs());
        getChildren().add(Skyrail.cover(welcomeTitle, subtitle, explore));
        getChildren().add(new AdaptiveGrid(196,
                RouteTicket.link("profile", "完善画像", "更新技能与项目经历", nav::profile),
                RouteTicket.link("jobs", "岗位库", "浏览、收藏心仪岗位", nav::jobs),
                RouteTicket.link("recommendation", "智能推荐", "查看岗位匹配度", nav::recommendation),
                RouteTicket.link("path", "学习路径", "按技能差距规划学习", nav::learningPath)));

        alertTitle.getStyleClass().add("card-title");
        alertCard = new Card(alertTitle, alertLines);
        // 无订阅时整卡隐藏(fillAlerts 里有启用中的订阅才显示)。
        alertCard.setVisible(false);
        alertCard.setManaged(false);
        getChildren().add(alertCard);
        if (sessions.role() == Role.STUDENT) {
            getChildren().add(new ApplicationReminderCard(ctx, sessions));
            if (viewingOwn()) {
                journal = new ActionJournalCard(this);
                getChildren().add(journal);
            }
        }

        TableColumn<Ranked, Integer> rankCol =
                Tables.centered(Tables.column("排名", 60, Ranked::rank));
        TableColumn<Ranked, String> titleCol =
                Tables.column("岗位", 190, r -> r.detail().jobTitle());
        TableColumn<Ranked, String> companyCol =
                Tables.column("用人单位", 140, r -> r.detail().companyName());
        TableColumn<Ranked, String> scoreCol =
                Tables.centered(Tables.column("总分", 80,
                        r -> MatchLevel.formatScore(r.detail().totalScore().doubleValue())));
        TableColumn<Ranked, String> levelCol =
                Tables.badgeColumn("匹配等级", 110, r -> r.detail().matchLevel());
        latestTable.getColumns().addAll(rankCol, titleCol, companyCol, scoreCol, levelCol);
        Tables.setup(latestTable, "暂无推荐结果");
        latestTable.setPrefHeight(268);
        latestTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Ranked selected = latestTable.getSelectionModel().getSelectedItem();
                if (selected != null && latestRunId > 0) {
                    nav.matchDetail(latestRunId, selected.detail().jobId());
                }
            }
        });

        runBanner.getStyleClass().add("muted");
        latestTable.setVisible(false);
        latestTable.setManaged(false);
        emptyRunLabel.getStyleClass().add("muted");
        Card latestCard = new Card(register("最近一次推荐", "智能推荐", nav::recommendation),
                runBanner, latestTable, emptyRunLabel);
        latestCard.getStyleClass().add("match-log");

        pathTitle.getStyleClass().add("card-title");
        pathProgress.getStyleClass().add("muted");
        pathBar.getStyleClass().add("bar-track");
        pathBar.setPrefWidth(360);
        emptyPathLabel.getStyleClass().add("muted");
        Card pathCard = new Card(register("学习路径进度", "查看路径", nav::learningPath),
                pathTitle, pathProgress, pathBar, emptyPathLabel);

        pathCard.getStyleClass().add("path-log");
        getChildren().add(latestCard);
        getChildren().add(pathCard);
    }

    @Override
    public void refresh() {
        if (journal != null) journal.history();
        UI.db(() -> {
            Session session = sessions.session();
            long id = nav.workingStudentId();
            GenerationResult latest =
                    ctx.recommendationService().latestRun(session, id);
            PathView path = ctx.learningPathService().activePath(session, id);
            // F-04:岗位订阅提醒(仅学生本人;老师/管理员看不到此卡)。
            List<AlertView> alerts = session.role() == Role.STUDENT
                    ? ctx.jobAlertService().myAlerts(session) : List.of();
            return new Loaded(latest, path, alerts);
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        fillAlerts(loaded.alerts());

        GenerationResult latest = loaded.latest();
        if (latest == null) {
            latestRunId = 0;
            runBanner.setVisible(false);
            runBanner.setManaged(false);
            latestTable.setVisible(false);
            latestTable.setManaged(false);
            emptyRunLabel.setVisible(true);
            emptyRunLabel.setManaged(true);
        } else {
            latestRunId = latest.runId();
            runBanner.setVisible(true);
            runBanner.setManaged(true);
            runBanner.setText("候选 " + latest.candidateCount() + " 个岗位"
                    + " · 入榜 Top " + latest.topN());
            latestTable.setVisible(true);
            latestTable.setManaged(true);
            emptyRunLabel.setVisible(false);
            emptyRunLabel.setManaged(false);
            List<Ranked> rows = new ArrayList<>();
            List<MatchDetail> all = latest.results();
            for (int i = 0; i < all.size() && i < 5; i++) {
                rows.add(new Ranked(i + 1, all.get(i)));
            }
            latestTable.setItems(FXCollections.observableArrayList(rows));
        }

        PathView path = loaded.path();
        if (path == null) {
            pathTitle.setVisible(false);
            pathTitle.setManaged(false);
            pathProgress.setVisible(false);
            pathProgress.setManaged(false);
            pathBar.setVisible(false);
            pathBar.setManaged(false);
            emptyPathLabel.setVisible(true);
            emptyPathLabel.setManaged(true);
        } else {
            int total = path.items().size();
            int done = (int) path.items().stream()
                    .filter(LearningPathItem::done).count();
            pathTitle.setVisible(true);
            pathTitle.setManaged(true);
            pathTitle.setText(path.path().title());
            pathProgress.setVisible(true);
            pathProgress.setManaged(true);
            pathProgress.setText("已完成 " + done + " / " + total + " 步");
            pathBar.setVisible(true);
            pathBar.setManaged(true);
            pathBar.setProgress(total == 0 ? 0 : done * 1.0 / total);
            emptyPathLabel.setVisible(false);
            emptyPathLabel.setManaged(false);
        }
    }

    /** F-04:订阅提醒卡——启用中的订阅各一行(新岗位数),点行按该条件打开岗位库。 */
    private void fillAlerts(List<AlertView> alerts) {
        List<AlertView> enabled = alerts.stream()
                .filter(view -> view.alert().enabled())
                .toList();
        if (enabled.isEmpty()) {
            alertLines.getChildren().clear();
            alertCard.setVisible(false);
            alertCard.setManaged(false);
            return;
        }
        // Each count belongs to one subscription; overlapping filters may match the same job.
        long withMatches = enabled.stream().filter(view -> view.newMatchCount() > 0).count();
        alertTitle.setText("岗位订阅提醒 · " + enabled.size() + " 条启用，" + withMatches + " 条有新匹配");
        List<Hyperlink> lines = new ArrayList<>();
        for (AlertView view : enabled) {
            lines.add(alertLine(view));
        }
        alertLines.getChildren().setAll(lines);
        alertCard.setVisible(true);
        alertCard.setManaged(true);
    }

    private Hyperlink alertLine(AlertView view) {
        String summary = JobAlertService.describe(view.alert(), view.categoryName());
        Hyperlink line = new Hyperlink(summary + " · 订阅以来新增 " + view.newMatchCount()
                + " 个 · 查看全部匹配岗位");
        line.getStyleClass().add("muted");
        line.setWrapText(true);
        line.setOnAction(event -> nav.jobs(new AlertConditions(
                view.alert().categoryId(), view.alert().city(),
                view.alert().salaryMin(), view.alert().salaryMax(),
                view.alert().employmentType(), view.alert().remotePreference())));
        return line;
    }

    private String displayName() {
        Session session = sessions.session();
        if (session.realName() == null || session.realName().isBlank()) {
            return session.username();
        }
        return session.realName();
    }

    private static HBox register(String title, String target, Runnable navigate) {
        Label heading = new Label(title);
        heading.getStyleClass().add("register-title");
        Region leader = new Region();
        HBox.setHgrow(leader, Priority.ALWAYS);
        leader.getStyleClass().add("ticket-leader");
        Button link = new Button(target + "   →");
        link.getStyleClass().add("register-link");
        link.setOnAction(event -> navigate.run());
        HBox row = new HBox(14, heading, leader, link);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private record Loaded(GenerationResult latest, PathView path,
                          List<AlertView> alerts) {
    }

    private record Ranked(int rank, MatchDetail detail) {
    }
}