package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.llm.AiTask;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.JobInterestService.InterestState;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.JsonUtils;
import javafx.collections.FXCollections;
import javafx.scene.Cursor;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.Map;

/**
 * 匹配详情页(E.13):总分/等级徽标/置信度 + 五维文字拆解(每维无分值字段,
 * 按解释 JSON 文字行呈现,GAP-03) + 优势/差距表 + 岗位详情入口。
 * 分数拆解全部来自该次推荐落库的 match_results 快照,非前端计算。
 * 只读页:「生成学习路径」「收藏岗位」仅学生本人;「AI 求职建议」
 * 对本人/已授权老师/管理员显示(点击进入 E.15 并带上这次匹配)。
 */
public class MatchDetailPage extends Page {
    private final long runId;
    private final long jobId;

    private final Label backButton = new Label("← 返回智能推荐");
    private final Label titleLabel = new Label();
    private final Label companyLine = new Label();
    private final Label scoreValue = new Label();
    private final Label levelBadge = new Label();
    private final Label confidenceValue = new Label();
    private final Label snapshotHint =
            new Label("分数拆解来自该次推荐落库的 match_results 快照,不随画像更新变化。");
    private final Button jobDetailButton = new Button("查看岗位详情");
    private final Button aiAdviceButton = new Button("AI 求职建议");
    private final Button pathButton = new Button("生成学习路径");
    private final Button favoriteButton = new Button();
    private final VBox dimBox = new VBox(8);
    private final TableView<Map<String, Object>> strengthTable = new TableView<>();
    private final TableView<Map<String, Object>> gapTable = new TableView<>();
    private final Label emptyDimLabel =
            new Label("该次推荐未写入解释数据。");
    private boolean favorited;

    public MatchDetailPage(AppContext ctx, SessionManager sessions,
                           long runId, long jobId) {
        super(ctx, sessions);
        this.runId = runId;
        this.jobId = jobId;
    }

    @Override
    protected void build() {
        backButton.getStyleClass().add("link-button");
        backButton.setCursor(Cursor.HAND);
        backButton.setOnMouseClicked(event -> nav.recommendation());

        titleLabel.getStyleClass().add("h1");
        companyLine.getStyleClass().add("muted");
        snapshotHint.getStyleClass().add("muted");
        snapshotHint.setWrapText(true);

        scoreValue.getStyleClass().add("kpi-value");
        Label scoreLabel = new Label("总分(/100)");
        scoreLabel.getStyleClass().add("kpi-label");
        VBox scoreCard = new VBox(scoreValue, scoreLabel);
        scoreCard.getStyleClass().add("kpi-card");

        levelBadge.getStyleClass().add("match-badge");
        Label levelLabel = new Label("匹配等级");
        levelLabel.getStyleClass().add("kpi-label");
        VBox levelCard = new VBox(levelBadge, levelLabel);
        levelCard.getStyleClass().add("kpi-card");

        confidenceValue.getStyleClass().add("kpi-value");
        Label confidenceLabel = new Label("置信度");
        confidenceLabel.getStyleClass().add("kpi-label");
        VBox confidenceCard = new VBox(confidenceValue, confidenceLabel);
        confidenceCard.getStyleClass().add("kpi-card");

        HBox kpiRow = new HBox(14, scoreCard, levelCard, confidenceCard);

        jobDetailButton.getStyleClass().add("btn-ghost");
        jobDetailButton.setOnAction(event -> nav.jobDetail(jobId));
        aiAdviceButton.getStyleClass().add("btn-primary");
        aiAdviceButton.setOnAction(event ->
                nav.aiAssistant(runId, jobId, AiTask.MATCH_EXPLAIN));
        pathButton.getStyleClass().add("btn-ghost");
        pathButton.setOnAction(event -> generatePath());
        favoriteButton.getStyleClass().add("btn-ghost");
        favoriteButton.setOnAction(event -> toggleFavorite());
        HBox actions = new HBox(10, jobDetailButton, aiAdviceButton,
                pathButton, favoriteButton);
        actions.getStyleClass().add("toolbar");

        dimBox.getStyleClass().add("ai-list");
        emptyDimLabel.getStyleClass().add("muted");

        strengthTable.getColumns().addAll(skillCol(), levelCol(), requiredCol(),
                weightCol(), coverageCol("覆盖率"));
        Tables.setup(strengthTable, "无优势技能记录");
        gapTable.getColumns().addAll(skillCol(), levelCol(), requiredCol(),
                weightCol(), gapCol());
        Tables.setup(gapTable, "无差距技能记录");

        VBox header = new VBox(8, titleLabel, companyLine, kpiRow, snapshotHint);
        Card headerCard = new Card("匹配概览", header, actions);
        Card dimCard = new Card("五维拆解(逐维说明)", dimBox, emptyDimLabel);
        VBox.setVgrow(dimCard, javafx.scene.layout.Priority.ALWAYS);
        Card strengthCard = new Card("优势技能", strengthTable);
        VBox.setVgrow(strengthCard, javafx.scene.layout.Priority.ALWAYS);
        Card gapCard = new Card("差距技能(优先补齐)", gapTable);
        VBox.setVgrow(gapCard, javafx.scene.layout.Priority.ALWAYS);
        HBox tables = new HBox(14, strengthCard, gapCard);
        HBox.setHgrow(strengthCard, javafx.scene.layout.Priority.ALWAYS);
        HBox.setHgrow(gapCard, javafx.scene.layout.Priority.ALWAYS);

        getChildren().addAll(backButton, headerCard, dimCard, tables);
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        boolean own = sessions.role() == Role.STUDENT && viewingOwn();
        long run = runId;
        long job = jobId;
        UI.db(() -> {
            MatchDetail detail = ctx.recommendationService()
                    .getMatchDetail(session, run, job);
            InterestState state = own
                    ? ctx.interestService().getInterestState(session, job) : null;
            return new Loaded(detail, state);
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        MatchDetail detail = loaded.detail();
        if (detail == null) {
            showEmpty("该次推荐中不含此岗位,或推荐记录已被删除。");
            return;
        }
        boolean own = sessions.role() == Role.STUDENT && viewingOwn();
        titleLabel.setText(detail.jobTitle());
        companyLine.setText(detail.companyName() + " · "
                + UI.orDash(detail.city()));

        scoreValue.setText(MatchLevel.formatScore(
                detail.totalScore().doubleValue()));
        levelBadge.setText(detail.matchLevel().label());
        levelBadge.getStyleClass().add("match-" + detail.matchLevel().cssClass());
        confidenceValue.setText(MatchLevel.formatScore(
                detail.confidence().doubleValue() * 100) + "%");

        Map<String, Object> explanation =
                JsonUtils.readMap(detail.explanationJson());
        dimBox.getChildren().clear();
        for (String[] line : DIMENSIONS) {
            String key = line[0];
            Object value = explanation == null ? null : explanation.get(key);
            if (value == null) {
                continue;
            }
            Label name = new Label(line[1]);
            name.getStyleClass().add("form-label");
            name.setMinWidth(120);
            Label text = new Label(String.valueOf(value));
            text.setWrapText(true);
            text.getStyleClass().add("ai-summary");
            HBox row = new HBox(10, name, text);
            row.getStyleClass().add("score-row");
            dimBox.getChildren().add(row);
        }
        emptyDimLabel.setVisible(dimBox.getChildren().isEmpty());
        emptyDimLabel.setManaged(dimBox.getChildren().isEmpty());

        strengthTable.setItems(FXCollections.observableArrayList(
                JsonUtils.readListOfMaps(detail.strengthsJson())));
        gapTable.setItems(FXCollections.observableArrayList(
                JsonUtils.readListOfMaps(detail.gapsJson())));

        InterestState state = loaded.state();
        favorited = state != null && state.favorited();
        pathButton.setVisible(own);
        pathButton.setManaged(own);
        favoriteButton.setVisible(own);
        favoriteButton.setManaged(own);
        if (own) {
            favoriteButton.setText(favorited ? "★ 已收藏(点击取消)" : "☆ 收藏岗位");
        }
    }

    private void showEmpty(String message) {
        titleLabel.setText("未找到匹配详情");
        companyLine.setText("");
        scoreValue.setText("—");
        levelBadge.setText("—");
        confidenceValue.setText("—");
        dimBox.getChildren().clear();
        emptyDimLabel.setText(message);
        emptyDimLabel.setVisible(true);
        emptyDimLabel.setManaged(true);
        strengthTable.getItems().clear();
        gapTable.getItems().clear();
        pathButton.setVisible(false);
        pathButton.setManaged(false);
        favoriteButton.setVisible(false);
        favoriteButton.setManaged(false);
    }

    // ------------------------------------------------------------ 操作

    /** 收藏/取消收藏(E.11 同款开关逻辑;仅本人按钮可见)。 */
    private void toggleFavorite() {
        Session session = sessions.session();
        long job = jobId;
        if (favorited) {
            UI.db(() -> {
                ctx.interestService().removeFavorite(session, job);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
        } else {
            UI.db(() -> {
                ctx.interestService().addFavorite(session, job);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
        }
    }

    /** 基于最近一次推荐中该岗位的差距生成学习路径(仅本人)。 */
    private void generatePath() {
        boolean confirmed = UI.confirm("生成学习路径",
                "将基于最近一次推荐结果中该岗位的技能差距生成 4-6 步学习路径。确定生成吗?");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long job = jobId;
        UI.db(() -> {
            ctx.learningPathService().generateFromLatest(session,
                    nav.workingStudentId(), job);
            return true;
        }, ok -> {
            UI.info("已生成", "学习路径已生成,正在进入「学习路径」页。");
            nav.learningPath();
        }, e -> UI.error("生成失败", e));
    }

    // ------------------------------------------------------------ 列构建

    private static TableColumn<Map<String, Object>, String> skillCol() {
        return Tables.column("技能", 150, m -> text(m.get("skill")));
    }

    private static TableColumn<Map<String, Object>, String> levelCol() {
        return Tables.centered(Tables.column("当前等级", 90,
                m -> text(m.get("level")) + " 级"));
    }

    private static TableColumn<Map<String, Object>, String> requiredCol() {
        return Tables.centered(Tables.column("要求等级", 90,
                m -> text(m.get("requiredLevel")) + " 级"));
    }

    private static TableColumn<Map<String, Object>, String> weightCol() {
        return Tables.centered(Tables.column("权重", 80,
                m -> text(m.get("weight"))));
    }

    private static TableColumn<Map<String, Object>, String> coverageCol(
            String title) {
        return Tables.centered(Tables.column(title, 90,
                m -> text(m.get("coverage"))));
    }

    private static TableColumn<Map<String, Object>, String> gapCol() {
        return Tables.centered(Tables.column("还需提升", 90,
                m -> text(m.get("gap")) + " 级"));
    }

    private static String text(Object value) {
        return value == null ? "—" : String.valueOf(value);
    }

    private record Loaded(MatchDetail detail, InterestState state) {
    }

    /** 五维拆解行的解释 JSON key → 展示名(逐维文字行,GAP-03)。 */
    private static final String[][] DIMENSIONS = {
            {"summary", "总分拆解"},
            {"skill", "技能匹配(45 分)"},
            {"preference", "求职意向(20 分)"},
            {"background", "专业背景(15 分)"},
            {"experience", "项目实习(10 分)"},
            {"potential", "成长潜力(10 分)"},
            {"confidence", "置信度"},
            {"relatedExperience", "相关实习"}
    };
}