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
import javafx.scene.Cursor;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/** 学生首页(E.3):欢迎 + 快捷入口 + 最近一次推荐(Top 5)+ 学习路径进度。 */
public class HomePage extends Page {
    private final Label welcomeTitle = new Label();
    private final Label subtitle =
            new Label("欢迎回来:完善画像 → 生成推荐 → 按路径学习。");
    private final Label runBanner = new Label();
    private final TableView<Ranked> latestTable = new TableView<>();
    private final Label emptyRunLabel =
            new Label("还没有推荐结果。先完善技能画像,再到「智能推荐」生成第一次推荐。");
    private final Label pathTitle = new Label();
    private final Label pathProgress = new Label();
    private final ProgressBar pathBar = new ProgressBar();
    private final Label emptyPathLabel =
            new Label("还没有进行中的学习路径;可以从匹配详情页一键生成。");

    // F-04:岗位订阅提醒卡(有启用中的订阅才显示)。
    private final Label alertTitle = new Label("岗位订阅提醒");
    private final VBox alertLines = new VBox(6);
    private Card alertCard;

    private long latestRunId;

    public HomePage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        welcomeTitle.getStyleClass().add("h1");
        subtitle.getStyleClass().add("muted");
        getChildren().add(new Card(welcomeTitle, subtitle));

        HBox quickLinks = new HBox(14);
        quickLinks.getChildren().addAll(
                shortcut("完善画像", "基本信息 / 技能 / 项目 / 证书", nav::profile),
                shortcut("岗位库", "浏览并收藏感兴趣的岗位", nav::jobs),
                shortcut("智能推荐", "基于画像生成 Top-N 匹配", nav::recommendation),
                shortcut("学习路径", "针对差距岗位生成学习计划", nav::learningPath));
        getChildren().add(quickLinks);

        alertTitle.getStyleClass().add("card-title");
        alertCard = new Card(alertTitle, alertLines);
        // 无订阅时整卡隐藏(fillAlerts 里有启用中的订阅才显示)。
        alertCard.setVisible(false);
        alertCard.setManaged(false);
        getChildren().add(alertCard);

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
        latestTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Ranked selected = latestTable.getSelectionModel().getSelectedItem();
                if (selected != null && latestRunId > 0) {
                    nav.matchDetail(latestRunId, selected.detail().jobId());
                }
            }
        });

        runBanner.getStyleClass().add("muted");
        emptyRunLabel.getStyleClass().add("muted");
        Card latestCard = new Card("最近一次推荐", runBanner, latestTable, emptyRunLabel);

        pathTitle.getStyleClass().add("card-title");
        pathProgress.getStyleClass().add("muted");
        pathBar.getStyleClass().add("bar-track");
        pathBar.setPrefWidth(360);
        emptyPathLabel.getStyleClass().add("muted");
        Card pathCard = new Card("学习路径进度",
                pathTitle, pathProgress, pathBar, emptyPathLabel);

        getChildren().add(latestCard);
        getChildren().add(pathCard);
    }

    @Override
    public void refresh() {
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
        welcomeTitle.setText("你好," + displayName() + "!");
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
            runBanner.setText("算法版本 v" + latest.algorithmVersion()
                    + " · 候选 " + latest.candidateCount() + " 个岗位"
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
            alertCard.setVisible(false);
            alertCard.setManaged(false);
            return;
        }
        long total = enabled.stream().mapToLong(AlertView::newMatchCount).sum();
        alertTitle.setText("岗位订阅提醒 · 共 " + total + " 个新岗位");
        List<Label> lines = new ArrayList<>();
        for (AlertView view : enabled) {
            lines.add(alertLine(view));
        }
        alertLines.getChildren().setAll(lines);
        alertCard.setVisible(true);
        alertCard.setManaged(true);
    }

    private Label alertLine(AlertView view) {
        String summary = JobAlertService.describe(view.alert(), view.categoryName());
        Label line = new Label(summary + " · " + view.newMatchCount() + " 个新岗位");
        line.getStyleClass().add("muted");
        line.setWrapText(true);
        line.setCursor(Cursor.HAND);
        line.setOnMouseClicked(event -> nav.jobs(new AlertConditions(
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

    private Card shortcut(String title, String desc, Runnable action) {
        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("card-title");
        Label descLabel = new Label(desc);
        descLabel.getStyleClass().add("muted");
        descLabel.setWrapText(true);
        Card card = new Card(titleLabel, descLabel);
        card.getStyleClass().add("kpi-card");
        card.setCursor(Cursor.HAND);
        card.setOnMouseClicked(event -> action.run());
        return card;
    }

    private record Loaded(GenerationResult latest, PathView path,
                          List<AlertView> alerts) {
    }

    private record Ranked(int rank, MatchDetail detail) {
    }
}