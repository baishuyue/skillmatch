package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.JobCompetitionService.CompetitionResult;
import com.dgut.skillmatch.service.JobInterestService.InterestState;
import com.dgut.skillmatch.service.JobService.JobDetail;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * 岗位详情页(E.11):岗位信息 + 技能/专业要求 + 学生收藏与求职意向。
 * 收藏与意向仅学生本人可操作(服务层 requireRole STUDENT)。
 */
public class JobDetailPage extends Page {
    private final long jobId;
    private final Label backButton = new Label("← 返回岗位库");
    private final Label titleLabel = new Label();
    private final Label companyLine = new Label();
    private final HBox tagLine = new HBox(8);
    private final Label salaryLine = new Label();
    private final Label eduLine = new Label();
    private final Label yearLine = new Label();
    private final Label descLabel = new Label();
    private final Label respLabel = new Label();
    private final TableView<JobSkill> skillTable = new TableView<>();
    private final TableView<JobMajor> majorTable = new TableView<>();
    private final Button favoriteButton = new Button();
    private final Button intentionButton = new Button();
    private Card interestCard;
    private final VBox competitionBox = new VBox(6);
    private Card competitionCard;

    public JobDetailPage(AppContext ctx, SessionManager sessions, long jobId) {
        super(ctx, sessions);
        this.jobId = jobId;
    }

    @Override
    protected void build() {
        backButton.getStyleClass().add("link-button");
        backButton.setCursor(javafx.scene.Cursor.HAND);
        backButton.setOnMouseClicked(event -> nav.jobs());

        titleLabel.getStyleClass().add("h1");
        companyLine.getStyleClass().add("muted");
        tagLine.getStyleClass().add("toolbar");
        salaryLine.getStyleClass().add("muted");
        eduLine.getStyleClass().add("muted");
        yearLine.getStyleClass().add("muted");
        descLabel.setWrapText(true);
        respLabel.setWrapText(true);
        descLabel.getStyleClass().add("ai-summary");
        respLabel.getStyleClass().add("ai-summary");

        TableColumn<JobSkill, String> skillNameCol =
                Tables.column("技能名称", 160, JobSkill::skillName);
        TableColumn<JobSkill, String> importanceCol =
                Tables.centered(Tables.column("重要性", 90,
                        s -> s.importance().label()));
        TableColumn<JobSkill, String> minLevelCol =
                Tables.centered(Tables.column("最低等级", 90,
                        s -> s.minLevel() + " 级"));
        TableColumn<JobSkill, String> weightCol =
                Tables.centered(Tables.column("权重", 80,
                        s -> s.weight() == null ? "—"
                                : s.weight().stripTrailingZeros().toPlainString()));
        skillTable.getColumns().addAll(skillNameCol, importanceCol, minLevelCol,
                weightCol);
        Tables.setup(skillTable, "暂无技能要求");

        TableColumn<JobMajor, String> majorNameCol =
                Tables.column("专业", 170, JobMajor::majorName);
        TableColumn<JobMajor, String> majorCategoryCol =
                Tables.column("专业类别", 120, JobMajor::majorCategory);
        TableColumn<JobMajor, String> requirementCol =
                Tables.centered(Tables.column("要求", 90,
                        m -> m.requirementType().label()));
        majorTable.getColumns().addAll(majorNameCol, majorCategoryCol, requirementCol);
        Tables.setup(majorTable, "不限专业");

        favoriteButton.getStyleClass().add("btn-ghost");
        favoriteButton.setOnAction(event -> toggleFavorite());
        intentionButton.getStyleClass().add("btn-primary");
        intentionButton.setOnAction(event -> toggleIntention());
        Label privacyHint = new Label("收藏和求职意向只有你本人和管理员(只读)能看到;"
                + "不会公开展示给其他同学。");
        privacyHint.getStyleClass().add("muted");
        privacyHint.setWrapText(true);
        HBox interestBox = new HBox(10);
        interestBox.getStyleClass().add("toolbar");
        interestBox.getChildren().addAll(favoriteButton, intentionButton);

        interestCard = new Card("收藏与求职意向", interestBox, privacyHint);
        competitionCard = new Card("竞争分析(模拟)", competitionBox);

        Card header = new Card(titleLabel, companyLine, tagLine, salaryLine,
                eduLine, yearLine);
        Card descCard = new Card("岗位描述", descLabel);
        Card respCard = new Card("工作职责", respLabel);
        Card skillCard = new Card("技能要求", skillTable);
        Card majorCard = new Card("专业要求", majorTable);
        getChildren().addAll(backButton, header, descCard, respCard, skillCard,
                majorCard, competitionCard, interestCard);
    }

    @Override
    public void refresh() {
        long id = jobId;
        Session session = sessions.session();
        boolean student = sessions.role() == Role.STUDENT;
        UI.db(() -> {
            JobDetail detail = ctx.jobService().getJobDetail(session, id);
            InterestState state = student
                    ? ctx.interestService().getInterestState(session, id) : null;
            CompetitionResult competition =
                    ctx.jobCompetitionService().analyze(session, id);
            return new Loaded(detail, state, competition);
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        JobDetail detail = loaded.detail();
        Job job = detail.job();
        titleLabel.setText(job.title());
        companyLine.setText(job.companyName() + " · " + job.city());
        tagLine.getChildren().clear();
        tagLine.getChildren().addAll(
                tag(detail.categoryName()),
                tag(job.employmentType().label()),
                tag(job.workMode().label()),
                tag(job.status().label()));
        salaryLine.setText("月薪:" + salary(job.salaryMin(), job.salaryMax()));
        eduLine.setText("学历要求:" + job.educationRequirement().label());
        String yearText = graduationYearText(job);
        yearLine.setText(yearText == null ? "" : yearText);
        yearLine.setVisible(yearText != null);
        yearLine.setManaged(yearText != null);
        descLabel.setText(job.description() == null ? "—" : job.description());
        respLabel.setText(job.responsibilities() == null ? "—" : job.responsibilities());
        skillTable.setItems(FXCollections.observableArrayList(detail.skills()));
        majorTable.setItems(FXCollections.observableArrayList(detail.majors()));

        boolean student = sessions.role() == Role.STUDENT;
        interestCard.setVisible(student);
        interestCard.setManaged(student);
        if (student) {
            InterestState state = loaded.state();
            boolean favorited = state != null && state.favorited();
            boolean intended = state != null && state.intended();
            favoriteButton.setText(favorited ? "★ 已收藏(点击取消)" : "☆ 收藏岗位");
            intentionButton.setText(intended ? "撤回求职意向" : "提交求职意向");
        }
        fillCompetition(loaded.competition());
    }

    // ------------------------------------------------------------ 收藏 / 意向

    private void toggleFavorite() {
        boolean favorited = favoriteButton.getText().contains("已收藏");
        Session session = sessions.session();
        long id = jobId;
        if (favorited) {
            UI.db(() -> {
                ctx.interestService().removeFavorite(session, id);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
        } else {
            UI.db(() -> {
                ctx.interestService().addFavorite(session, id);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
        }
    }

    private void toggleIntention() {
        boolean intended = intentionButton.getText().startsWith("撤回");
        Session session = sessions.session();
        long id = jobId;
        if (intended) {
            boolean confirmed = UI.confirm("撤回求职意向",
                    "撤回后企业端将不再看到你的申请,确定撤回吗?");
            if (confirmed) {
                UI.db(() -> {
                    ctx.interestService().withdrawIntention(session, id);
                    return true;
                }, ok -> refresh(), e -> UI.error("操作失败", e));
            }
            return;
        }
        submitDialog(session, id);
    }

    private void submitDialog(Session session, long id) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("提交求职意向");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button okButton = (Button) pane.lookupButton(ButtonType.OK);
        okButton.setText("提交");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");
        TextArea noteArea = new TextArea();
        noteArea.setWrapText(true);
        noteArea.setPrefRowCount(4);
        noteArea.setPromptText("想对企业说的话(选填,200 字内);"
                + "不要填写手机号、邮箱等联系方式");
        Label noteLabel = new Label("备注");
        noteLabel.getStyleClass().add("form-label");
        VBox box = new VBox(8);
        box.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        box.getChildren().addAll(noteLabel, noteArea);
        pane.setContent(box);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        String raw = noteArea.getText();
        String note = raw == null || raw.isBlank() ? null : raw.trim();
        UI.db(() -> {
            ctx.interestService().submitIntention(session, id, note);
            return true;
        }, ok -> {
            UI.info("已提交", "求职意向已提交。");
            refresh();
        }, e -> UI.error("提交失败", e));
    }

    // ------------------------------------------------------------ 格式化

    private static Label tag(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("tag");
        return label;
    }

    private static String salary(Integer min, Integer max) {
        if (min == null && max == null) {
            return "面议";
        }
        if (max == null) {
            return min + " 元/月起";
        }
        if (min == null) {
            return "≤ " + max + " 元/月";
        }
        return min + "-" + max + " 元/月";
    }

    private static String graduationYearText(Job job) {
        Integer min = job.graduationYearMin();
        Integer max = job.graduationYearMax();
        if (min == null && max == null) {
            return null;
        }
        if (max == null) {
            return "毕业年份:" + min + " 及以后";
        }
        if (min == null) {
            return "毕业年份:" + max + " 及以前";
        }
        return "毕业年份:" + min + "-" + max;
    }

    // ------------------------------------------------------------ 竞争分析卡片(P8-D §4)

    /** 岗位竞争分析卡片(§4.1):指数/匹配候选人/覆盖率/你的排名/热门技能/
     * 薪资对比/建议;全部数字为模拟口径,页面只做展示不做计算。 */
    private void fillCompetition(CompetitionResult competition) {
        competitionBox.getChildren().clear();
        Label indexLabel = new Label("竞争指数:" + num(competition.competitionIndex())
                + " / 100(" + competition.level() + "竞争,模拟)");
        indexLabel.getStyleClass().add("kpi-value");
        Label matchedLabel = new Label("匹配候选人:" + competition.matchedCount()
                + " / " + competition.candidateCount()
                + "(必需技能加权覆盖率 ≥ 60%,模拟)");
        Label avgLabel = new Label("平均必需技能覆盖率:"
                + pct(competition.avgCoverage()) + "(模拟)");
        Label topLabel = new Label("最高候选人覆盖率:"
                + pct(competition.topCoverage()) + "(模拟)");
        competitionBox.getChildren().addAll(indexLabel, matchedLabel,
                avgLabel, topLabel);

        Label yoursLabel;
        if (competition.yourCoverage() != null && competition.yourRank() != null) {
            yoursLabel = new Label("你的覆盖率:" + pct(competition.yourCoverage())
                    + ",排名 " + competition.yourRank() + " / "
                    + competition.rankTotal() + "(模拟)");
        } else {
            yoursLabel = new Label("以学生身份登录可查看自己对该岗位的覆盖率与排名"
                    + "(当前为聚合数据,不含个人信息)");
            yoursLabel.getStyleClass().add("muted");
        }
        yoursLabel.setWrapText(true);
        competitionBox.getChildren().add(yoursLabel);

        String hotText = competition.hotSkills().isEmpty()
                ? "该岗位暂无必需技能要求"
                : String.join("、", competition.hotSkills());
        Label hotLabel = new Label("热门技能(岗位权重核心):" + hotText + "(模拟)");
        hotLabel.setWrapText(true);
        Label salaryLabel = new Label(salaryComparisonText(competition));
        salaryLabel.setWrapText(true);
        Label compositionLabel = new Label("指数构成:匹配率 30% + 平均覆盖 25%"
                + " + 最高覆盖 20% + 技能稀缺度 15% + 薪资吸引力 10%(模拟)");
        compositionLabel.getStyleClass().add("muted");
        compositionLabel.setWrapText(true);
        Label sampleLabel = new Label(competition.insufficient()
                ? "候选人样本不足,仅供参考"
                : "以上为模拟口径:演示学生 + " + PeerPool.SYNTHETIC_COUNT
                        + " 名合成同伴聚合,非真实申请人统计");
        sampleLabel.getStyleClass().add("muted");
        sampleLabel.setWrapText(true);

        VBox adviceBox = new VBox(6);
        for (int i = 0; i < competition.suggestions().size(); i++) {
            Label line = new Label((i + 1) + ". "
                    + competition.suggestions().get(i));
            line.setWrapText(true);
            adviceBox.getChildren().add(line);
        }
        competitionBox.getChildren().addAll(hotLabel, salaryLabel,
                compositionLabel, sampleLabel, adviceBox);
    }

    /** 薪资对比文案:与同类岗位(同类别 PUBLISHED)薪资中位数比,样本不足时如实标注。 */
    private static String salaryComparisonText(CompetitionResult competition) {
        Integer midpoint = competition.jobSalaryMidpoint();
        if (midpoint == null) {
            return "薪资水平:面议(暂不参与同类薪资比较,模拟)";
        }
        if (competition.categorySampleSize() <= 0
                || competition.categoryMedianSalary() <= 0) {
            return "薪资水平:中位数 " + midpoint + " 元/月(同类薪资样本不足,模拟)";
        }
        long median = competition.categoryMedianSalary();
        String relation = midpoint < median ? "低于"
                : midpoint > median ? "高于" : "持平于";
        return "薪资水平:中位数 " + midpoint + " 元/月," + relation
                + "同类岗位中位数 " + median + "(模拟)";
    }

    private static String num(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static String pct(double value) {
        return Math.round(value * 100.0) + "%";
    }

    private record Loaded(JobDetail detail, InterestState state,
                           CompetitionResult competition) {
    }
}