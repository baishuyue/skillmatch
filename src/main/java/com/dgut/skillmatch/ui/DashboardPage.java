package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.service.DashboardService;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * 数据看板页(E.19):匿名 KPI 计数卡 + 技能采纳榜 / 岗位需求榜条形图
 * (javafx.scene.chart.BarChart 页面内构建)。
 *
 * <p>角色口径(权限矩阵 2.2):学生 = 匿名统计(服务层 loadOverview 的
 * studentRows 为 null),不显示明细;老师 = 已授权(共享)学生明细;
 * 管理员 = 全量明细;点击明细行进入该学生画像。任何角色不显示
 * 手机号 / 邮箱列(2.3 隐私红线)。不做筛选器(GAP-10 descoped)。
 *
 * <p>页面字段统一在 build() 首部赋值:Page 基类构造器调用 build() 时
 * 子类声明处初始化器尚未执行(JLS 12.5),声明处 new 会得到 null 字段。
 */
public class DashboardPage extends Page {
    private Label studentCountValue;
    private Label jobCountValue;
    private Label runCountValue;
    private Label skillCountValue;
    private Label avgScoreValue;
    private BarChart<String, Number> adoptionChart;
    private BarChart<String, Number> demandChart;
    private Label adoptionSummary;
    private Label demandSummary;
    private Label scopeLabel;
    private Label anonNote;
    private TableView<DashboardService.StudentRow> studentTable;
    private Button enterButton;
    private Card studentCard;

    public DashboardPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        // ------------------------------------------------------------ KPI 卡
        studentCountValue = kpiValue("—");
        jobCountValue = kpiValue("—");
        runCountValue = kpiValue("—");
        skillCountValue = kpiValue("—");
        avgScoreValue = kpiValue("—");
        HBox kpiRow = new HBox(14);
        kpiRow.getStyleClass().add("kpi-grid");
        kpiRow.getChildren().addAll(
                kpiCard(studentCountValue, "学生数"),
                kpiCard(jobCountValue, "已发布岗位数"),
                kpiCard(runCountValue, "推荐运行次数"),
                kpiCard(skillCountValue, "技能总数"),
                kpiCard(avgScoreValue, "平均匹配分"));

        // ------------------------------------------------------------ 技能采纳榜
        CategoryAxis adoptionX = new CategoryAxis();
        adoptionX.setTickLabelRotation(45);
        NumberAxis adoptionY = new NumberAxis();
        adoptionY.setLabel("掌握人数");
        adoptionChart = new BarChart<>(adoptionX, adoptionY);
        adoptionChart.setLegendVisible(false);
        adoptionChart.setAnimated(false);
        adoptionChart.setPrefHeight(260);
        adoptionSummary = new Label("加载中…");
        adoptionSummary.getStyleClass().add("muted");
        adoptionSummary.setWrapText(true);
        Card adoptionCard = new Card("技能采纳榜(Top 10)", adoptionChart,
                adoptionSummary);

        // ------------------------------------------------------------ 岗位需求榜
        CategoryAxis demandX = new CategoryAxis();
        NumberAxis demandY = new NumberAxis();
        demandY.setLabel("已发布岗位数");
        demandChart = new BarChart<>(demandX, demandY);
        demandChart.setLegendVisible(false);
        demandChart.setAnimated(false);
        demandChart.setPrefHeight(260);
        demandSummary = new Label("加载中…");
        demandSummary.getStyleClass().add("muted");
        demandSummary.setWrapText(true);
        Card demandCard = new Card("岗位需求榜(Top 10)", demandChart,
                demandSummary);

        HBox chartsRow = new HBox(14);
        chartsRow.getChildren().addAll(adoptionCard, demandCard);
        HBox.setHgrow(adoptionCard, javafx.scene.layout.Priority.ALWAYS);
        HBox.setHgrow(demandCard, javafx.scene.layout.Priority.ALWAYS);

        // ------------------------------------------------------------ 学生明细
        enterButton = new Button("进入画像");
        enterButton.getStyleClass().add("btn-ghost");
        enterButton.setDisable(true);
        enterButton.setOnAction(event -> enterStudent());
        HBox actionsBar = new HBox(10);
        actionsBar.getStyleClass().add("toolbar");
        actionsBar.getChildren().add(enterButton);

        scopeLabel = new Label();
        scopeLabel.getStyleClass().add("muted");
        scopeLabel.setWrapText(true);

        studentTable = new TableView<>();
        TableColumn<DashboardService.StudentRow, String> noCol = Tables.column(
                "学号", 130, DashboardService.StudentRow::studentNo);
        TableColumn<DashboardService.StudentRow, String> nameCol = Tables.column(
                "姓名", 110, DashboardService.StudentRow::name);
        TableColumn<DashboardService.StudentRow, String> majorCol =
                Tables.column("专业", 160,
                        r -> UI.orDash(r.majorName()));
        TableColumn<DashboardService.StudentRow, String> completenessCol =
                Tables.centered(Tables.column("画像完整度", 110,
                        r -> r.completenessPercent() + "%"));
        TableColumn<DashboardService.StudentRow, String> scoreCol =
                Tables.centered(Tables.column("最近平均匹配分", 130,
                        r -> UI.orDash(r.avgScore())));
        TableColumn<DashboardService.StudentRow, String> gapCol =
                Tables.centered(Tables.column("缺口技能数", 110,
                        r -> String.valueOf(r.gapCount())));
        studentTable.getColumns().addAll(noCol, nameCol, majorCol,
                completenessCol, scoreCol, gapCol);
        Tables.setup(studentTable, "暂无学生明细");
        studentTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> enterButton.setDisable(now == null));
        studentTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                enterStudent();
            }
        });

        studentCard = new Card("学生明细", actionsBar, studentTable, scopeLabel);
        VBox.setVgrow(studentCard, javafx.scene.layout.Priority.ALWAYS);
        studentCard.setVisible(false);
        studentCard.setManaged(false);

        anonNote = new Label("匿名统计:学生身份仅显示全站汇总 KPI 与榜单,"
                + "不含学生明细,也不显示手机号 / 邮箱。");
        anonNote.getStyleClass().add("muted");
        anonNote.setWrapText(true);
        anonNote.setVisible(false);
        anonNote.setManaged(false);

        getChildren().addAll(kpiRow, chartsRow, studentCard, anonNote);
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        UI.db(() -> ctx.dashboardService().loadOverview(session), this::fill,
                e -> UI.error("看板加载失败", e));
    }

    private void fill(DashboardService.OverviewData data) {
        studentCountValue.setText(String.valueOf(data.studentCount()));
        jobCountValue.setText(String.valueOf(data.publishedJobCount()));
        runCountValue.setText(String.valueOf(data.recommendationRunCount()));
        skillCountValue.setText(String.valueOf(data.skillCount()));
        avgScoreValue.setText(data.avgMatchScore());

        List<StudentSkillDao.SkillAdoption> adoption =
                data.skillAdoption() == null ? List.of() : data.skillAdoption();
        List<StudentSkillDao.SkillAdoption> adoptionTop =
                topByCount(adoption, 10, StudentSkillDao.SkillAdoption::count);
        XYChart.Series<String, Number> adoptionSeries = new XYChart.Series<>();
        for (StudentSkillDao.SkillAdoption row : adoptionTop) {
            adoptionSeries.getData().add(
                    new XYChart.Data<>(row.skillName(), row.count()));
        }
        adoptionChart.getData().setAll(adoptionSeries);
        adoptionSummary.setText(adoptionSummaryText(adoptionTop));

        List<JobDao.CategoryDemand> demand =
                data.jobDemand() == null ? List.of() : data.jobDemand();
        List<JobDao.CategoryDemand> demandTop =
                topByCount(demand, 10, JobDao.CategoryDemand::count);
        XYChart.Series<String, Number> demandSeries = new XYChart.Series<>();
        for (JobDao.CategoryDemand row : demandTop) {
            demandSeries.getData().add(
                    new XYChart.Data<>(row.categoryName(), row.count()));
        }
        demandChart.getData().setAll(demandSeries);
        demandSummary.setText(demandSummaryText(demandTop));

        if (data.studentRows() == null) {
            studentTable.setItems(FXCollections.observableArrayList());
            studentCard.setVisible(false);
            studentCard.setManaged(false);
            anonNote.setVisible(true);
            anonNote.setManaged(true);
            return;
        }
        anonNote.setVisible(false);
        anonNote.setManaged(false);
        studentCard.setVisible(true);
        studentCard.setManaged(true);
        studentTable.setItems(FXCollections.observableArrayList(data.studentRows()));
        scopeLabel.setText(sessions.role() == Role.ADMIN
                ? "管理员视角:明细包含全部学生;双击或点击「进入画像」查看该学生画像。"
                : "老师视角:明细仅包含已授权(共享)给你的学生;双击或点击「进入画像」查看该学生画像。");
    }

    /** 进入选中学生的画像(管理员 / 老师视角)。 */
    private void enterStudent() {
        DashboardService.StudentRow selected =
                studentTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        nav.openStudent(selected.studentId(), selected.studentNo(),
                selected.name());
    }

    // ------------------------------------------------------------ 助手

    private static Label kpiValue(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("kpi-value");
        return label;
    }

    private static VBox kpiCard(Label valueLabel, String title) {
        Label nameLabel = new Label(title);
        nameLabel.getStyleClass().add("kpi-label");
        VBox card = new VBox(4, valueLabel, nameLabel);
        card.getStyleClass().add("kpi-card");
        return card;
    }

    /** 计数降序取前 limit 条(榜单可读性)。 */
    private static <T> List<T> topByCount(List<T> rows, int limit,
                                           ToIntFunction<T> counter) {
        List<T> copy = new ArrayList<>(rows);
        copy.sort(Comparator.comparingInt(counter).reversed());
        if (copy.size() > limit) {
            return new ArrayList<>(copy.subList(0, limit));
        }
        return copy;
    }

    private static String adoptionSummaryText(
            List<StudentSkillDao.SkillAdoption> rows) {
        if (rows.isEmpty()) {
            return "暂无数据";
        }
        StringBuilder sb = new StringBuilder();
        for (StudentSkillDao.SkillAdoption row : rows) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(row.skillName()).append("(")
                    .append(row.count()).append(" 人)");
        }
        return sb.toString();
    }

    private static String demandSummaryText(List<JobDao.CategoryDemand> rows) {
        if (rows.isEmpty()) {
            return "暂无数据";
        }
        StringBuilder sb = new StringBuilder();
        for (JobDao.CategoryDemand row : rows) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(row.categoryName()).append("(")
                    .append(row.count()).append(" 个岗位)");
        }
        return sb.toString();
    }
}