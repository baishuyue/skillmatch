package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.service.DashboardService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.ui.component.Icon;
import com.dgut.skillmatch.ui.component.SectionHeader;
import com.dgut.skillmatch.ui.component.StatCard;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import com.dgut.skillmatch.ui.component.AdaptiveGrid;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * 数据看板页(E.19 / 设计系统 §13.3):KPI 数据卡行(StatCard,图标 + 数值)
 * + 技能采纳榜 / 岗位需求榜 50/50 双图(柱顶数值标签,高 340)
 * + 学生明细表(斑马纹 + 匹配等级徽标)。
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
    private StatCard studentCountCard;
    private StatCard jobCountCard;
    private StatCard runCountCard;
    private StatCard skillCountCard;
    private StatCard avgScoreCard;
    private BarChart<String, Number> adoptionChart;
    private BarChart<String, Number> demandChart;
    private Label adoptionSummary;
    private Label demandSummary;
    private Label scopeLabel;
    private Card anonCard;
    private TableView<DashboardService.StudentRow> studentTable;
    private Button enterButton;
    private Card studentCard;

    public DashboardPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        // ------------------------------------------------------------ KPI 行(§5.1 数据卡)
        studentCountCard = new StatCard(Icon.DOT, Icon.PRIMARY,
                "—", "学生数", "注册学生账号总数");
        jobCountCard = new StatCard(Icon.SQUARE, Icon.ACCENT,
                "—", "已发布岗位数", "库内发布量，不代表在招");
        runCountCard = new StatCard(Icon.TRIANGLE, Icon.SUCCESS,
                "—", "推荐运行次数", "累计生成推荐次数");
        skillCountCard = new StatCard(Icon.DIAMOND, Icon.WARNING,
                "—", "技能总数", "技能字典条目数");
        avgScoreCard = new StatCard(Icon.STAR, Icon.PRIMARY,
                "—", "平均匹配分", "全站匹配记录平均总分");
        avgScoreCard.valueAccent();
        AdaptiveGrid kpiRow = new AdaptiveGrid(175, studentCountCard, jobCountCard,
                runCountCard, skillCountCard, avgScoreCard);

        // ------------------------------------------------------------ 技能采纳榜(青绿柱)
        CategoryAxis adoptionX = new CategoryAxis();
        adoptionX.setTickLabelRotation(45);
        NumberAxis adoptionY = new NumberAxis();
        adoptionY.setLabel("掌握人数");
        adoptionChart = new BarChart<>(adoptionX, adoptionY);
        adoptionChart.setLegendVisible(false);
        adoptionChart.setAnimated(false);
        adoptionChart.setPrefHeight(340);
        adoptionSummary = new Label("加载中…");
        adoptionSummary.getStyleClass().add("muted");
        adoptionSummary.setWrapText(true);
        // wrap Label 一旦经历布局,prefWidth(-1) 会膨胀成整行文本宽
        // (实测 913px),把 Card 的 pref 顶到 1500+,HBox 收缩路径把
        // 左卡压到 min(238px)、右卡吞掉其余 → 双图 1:3 比例。pref/min
        // 归零后卡宽由图表主导,摘要由 VBox fillWidth 拉满换行。
        adoptionSummary.setMinWidth(0);
        adoptionSummary.setPrefWidth(0);
        adoptionSummary.setMaxWidth(Double.MAX_VALUE);
        Card adoptionCard = new Card("技能采纳榜(Top 10)", adoptionChart,
                adoptionSummary);

        // ------------------------------------------------------------ 岗位需求榜(主蓝柱)
        CategoryAxis demandX = new CategoryAxis();
        // 类目名 4 字 CJK,50/50 卡宽下 10 格仅 ~42px/格,横排放不下;
        // 与采纳榜一致转 45° 斜排,避免相邻标签重叠
        demandX.setTickLabelRotation(45);
        NumberAxis demandY = new NumberAxis();
        demandY.setLabel("已发布岗位数");
        demandChart = new BarChart<>(demandX, demandY);
        demandChart.getStyleClass().add("demand-chart");
        demandChart.setLegendVisible(false);
        demandChart.setAnimated(false);
        demandChart.setPrefHeight(340);
        demandSummary = new Label("加载中…");
        demandSummary.getStyleClass().add("muted");
        demandSummary.setWrapText(true);
        // 同采纳榜摘要:不参与卡宽计算(避免双图被压成 1:3)
        demandSummary.setMinWidth(0);
        demandSummary.setPrefWidth(0);
        demandSummary.setMaxWidth(Double.MAX_VALUE);
        Card demandCard = new Card("岗位需求榜(Top 10)", demandChart,
                demandSummary);

        // 双图 50/50(§13.3)
        AdaptiveGrid chartsRow = new AdaptiveGrid(440, adoptionCard, demandCard);

        // ------------------------------------------------------------ 学生明细(斑马纹 + 徽标)
        enterButton = new Button("进入画像");
        enterButton.getStyleClass().add("btn-ghost");
        enterButton.setDisable(true);
        enterButton.setOnAction(event -> enterStudent());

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
                Tables.centered(Tables.column("最近平均匹配分", 140,
                        r -> UI.orDash(r.avgScore())));
        // 匹配等级徽标列(§13.3:明细表加徽标;口径 A.7:85/70/55 分档;
        // 注意不能套 centered():会覆盖徽标 cellFactory)
        TableColumn<DashboardService.StudentRow, String> levelCol =
                Tables.badgeColumn("匹配等级", 120,
                        r -> parseLevel(r.avgScore()));
        TableColumn<DashboardService.StudentRow, String> gapCol =
                Tables.centered(Tables.column("自评低于要求", 115,
                        r -> r.evidence().assessed() == 0 ? "—" : String.valueOf(r.evidence().below())));
        TableColumn<DashboardService.StudentRow, String> unratedCol =
                Tables.centered(Tables.column("尚未自评", 100,
                        r -> r.evidence().assessed() == 0 ? "—" : String.valueOf(r.evidence().unrated())));
        TableColumn<DashboardService.StudentRow, String> basisCol =
                Tables.column("核对范围", 225, r -> evidenceCoverage(r.evidence()));
        studentTable.getColumns().addAll(noCol, nameCol, majorCol,
                completenessCol, scoreCol, levelCol, gapCol, unratedCol, basisCol);
        Tables.setup(studentTable, "暂无学生明细");
        studentTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> enterButton.setDisable(now == null));
        studentTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                enterStudent();
            }
        });

        studentCard = new Card(
                new SectionHeader("学生明细", null, enterButton),
                studentTable, scopeLabel);
        VBox.setVgrow(studentCard, Priority.ALWAYS);
        studentCard.setVisible(false);
        studentCard.setManaged(false);

        Label anonText = new Label(
                "学生身份仅显示全站汇总 KPI 与榜单,不含学生明细,"
                        + "也不显示手机号 / 邮箱。");
        anonText.getStyleClass().add("muted");
        anonText.setWrapText(true);
        anonCard = new Card("匿名统计口径", anonText);
        anonCard.setVisible(false);
        anonCard.setManaged(false);

        getChildren().addAll(kpiRow, chartsRow, studentCard, anonCard);
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        UI.db(() -> ctx.dashboardService().loadOverview(session), this::fill,
                e -> UI.error("看板加载失败", e));
    }

    private void fill(DashboardService.OverviewData data) {
        studentCountCard.setValue(String.valueOf(data.studentCount()));
        jobCountCard.setValue(String.valueOf(data.publishedJobCount()));
        runCountCard.setValue(String.valueOf(data.recommendationRunCount()));
        skillCountCard.setValue(String.valueOf(data.skillCount()));
        avgScoreCard.setValue(data.avgMatchScore());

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
        attachValueLabels(adoptionSeries);
        adoptionSummary.setText(adoptionSummaryText(adoption, adoptionTop));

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
        attachValueLabels(demandSeries);
        demandSummary.setText(demandSummaryText(demand, demandTop));

        if (data.studentRows() == null) {
            studentTable.setItems(FXCollections.observableArrayList());
            studentCard.setVisible(false);
            studentCard.setManaged(false);
            anonCard.setVisible(true);
            anonCard.setManaged(true);
            return;
        }
        anonCard.setVisible(false);
        anonCard.setManaged(false);
        studentCard.setVisible(true);
        studentCard.setManaged(true);
        studentTable.setItems(FXCollections.observableArrayList(data.studentRows()));
        scopeLabel.setText((sessions.role() == Role.ADMIN
                ? "管理员视角:明细包含全部学生;双击或点击「进入画像」查看该学生画像。"
                : "老师视角:明细仅包含已授权(共享)给你的学生;双击或点击「进入画像」查看该学生画像。")
                + "\n仅统计最近一次推荐前 5 个入榜岗位中可核对的必需技能，按技能去重。"
                + "“尚未自评”不是能力不足；横线表示没有可计数的依据。");
    }

    private static String evidenceCoverage(DashboardService.RequiredSkillEvidence e) {
        return switch (e.state()) {
            case NO_RUN -> "尚无推荐记录";
            case EMPTY_RUN -> "本次没有入榜岗位";
            case RANKED -> e.assessed() + "/" + e.sampled() + " 岗有必需项依据"
                    + (e.unlisted() == 0 ? "" : "；" + e.unlisted() + " 岗未列必需项");
        };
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

    /**
     * 柱顶数值标签(§13.3):把数值小签贴到柱 StackPane 顶部。
     *
     * <p>注意时序:图表已显示时 {@code getData().setAll(...)} 会同步走
     * dataItemAdded → createBar → {@code Data.setNode}(BarChart 21 字节码
     * 实证),监听器来不及注册。因此先看节点是否已建好:已建直接贴,
     * 未建再挂 nodeProperty 监听兜底。
     */
    private static void attachValueLabels(XYChart.Series<String, Number> series) {
        for (XYChart.Data<String, Number> datum : series.getData()) {
            Label valueLabel = new Label(String.valueOf(datum.getYValue()));
            valueLabel.getStyleClass().add("chart-value-label");
            if (datum.getNode() instanceof StackPane pane) {
                placeOnBarTop(valueLabel, pane);
            } else {
                datum.nodeProperty().addListener((obs, old, node) -> {
                    if (node instanceof StackPane pane) {
                        placeOnBarTop(valueLabel, pane);
                    }
                });
            }
        }
    }

    /** 小签贴到柱顶(StackPane 不裁剪子节点,负 margin 上移出柱面)。 */
    private static void placeOnBarTop(Label valueLabel, StackPane bar) {
        StackPane.setAlignment(valueLabel, Pos.TOP_CENTER);
        StackPane.setMargin(valueLabel, new Insets(-20, 0, 0, 0));
        bar.getChildren().add(valueLabel);
    }

    /** 「暂无」/ 非数字评分 → null(徽标列空显示);其余按 A.7 分档。 */
    private static MatchLevel parseLevel(String avgScore) {
        if (avgScore == null || "暂无".equals(avgScore)) {
            return null;
        }
        try {
            return MatchLevel.fromScore(Double.parseDouble(avgScore));
        } catch (NumberFormatException e) {
            return null;
        }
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

    /**
     * 榜单摘要(§13.3「说明文字放卡片底部,不要大段」):单行简短口径说明,
     * 不再逐项罗列(名次与人数已在柱顶数值签 / 轴标签上)。
     *
     * <p>注意保持单行:50/50 卡宽下内容区约 472px,文字超过会换行到 2 行,
     * 卡片高度随之 +20px,页面垂直预算(1280×780 ≈ 724px)收紧后
     * VBox 赤字收缩会转而压缩图表与摘要。
     */
    private static String adoptionSummaryText(
            List<StudentSkillDao.SkillAdoption> all,
            List<StudentSkillDao.SkillAdoption> top) {
        if (top.isEmpty()) {
            return "暂无数据";
        }
        return "共 " + all.size() + " 项技能有掌握记录,上图为人数最多的前 "
                + top.size() + " 项。";
    }

    /** 同 {@link #adoptionSummaryText}:单行口径说明(见其注释)。 */
    private static String demandSummaryText(
            List<JobDao.CategoryDemand> all,
            List<JobDao.CategoryDemand> top) {
        if (top.isEmpty()) {
            return "暂无数据";
        }
        return "共 " + all.size() + " 个类别有已发布岗位,上图为岗位数最多的前 "
                + top.size() + " 个。";
    }
}