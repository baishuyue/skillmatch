package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.JobCompetitionService.CompetitionResult;
import com.dgut.skillmatch.service.JobInterestService.InterestState;
import com.dgut.skillmatch.service.JobService.JobDetail;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.ui.component.Badge;
import com.dgut.skillmatch.ui.component.DataBar;
import com.dgut.skillmatch.ui.component.Icon;
import com.dgut.skillmatch.ui.component.StatCard;
import com.dgut.skillmatch.util.ValidationUtils;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * 岗位详情页(E.11 / 设计系统 §13.5):页签「岗位信息 / 竞争分析」。
 *
 * <p>页签用两个 Button 实现({@code tab-toggle})而非 TabPane:内容直接
 * 留在页面 VBox 里(未选中侧 visible/managed 关闭),保留外层 page-scroll
 * 滚动与既有的布局路径;Button 保证 Tab 键焦点可达(§9.2)。
 *
 * <p>竞争分析页签(§13.5 + P8-D §4):竞争指数大数字 + 进度条(DataBar),
 * 匹配候选人 / 覆盖率 / 排名 3 个 StatCard,热门技能 chips,建议卡片列表;
 * 全部数字为模拟口径,页面只做展示不做计算。D-10 口径:排名分母(rankTotal)
 * 含你、匹配候选人与覆盖率统计池(candidateCount)不含你,页面明示换算
 * 关系「池 123(不含你)+ 你 = 124 人」,数字自洽。
 *
 * <p>收藏与意向仅学生本人可操作(服务层 requireRole STUDENT)。
 * 注意竞争页签的换行 Label 全部做宽度中和(min/pref 归零)并保持单行
 * 文案:页面高度由 fitToHeight 收紧时,VBox 赤字收缩会把可收缩(换行)
 * 的标签压成单行截断(数据看板页实测过),单行文案 pref == min 不可收缩。
 */
public class JobDetailPage extends Page {
    private static final String NO_SKILL_RECORDS = "当前岗位记录未列明技能要求";
    private final long jobId;
    private final Button trackButton = new Button("记录求职进度");

    // ------------------------------------------------------------ 岗位信息页签
    private final Label titleLabel = new Label();
    private final Label companyLine = new Label();
    private final FlowPane tagLine = new FlowPane(7, 5);
    private final Label salaryLine = new Label();
    private final Label eduLine = new Label();
    private final Label yearLine = new Label();
    private final Label descLabel = new Label();
    private final Label respLabel = new Label();
    private final TableView<JobSkill> skillTable = new TableView<>();
    private final TableView<JobMajor> majorTable = new TableView<>();
    private final Button favoriteButton = new Button();
    private final Button intentionButton = new Button();
    private final VBox skillsSummary = new VBox(8);
    private final Button skillDetails = new Button("查看等级与权重");
    private final VBox interestBox = new VBox(6);

    // ------------------------------------------------------------ 页签条(§13.5)
    private final Button infoTabButton = new Button("岗位信息");
    private final Button competitionTabButton = new Button("竞争分析");
    private VBox infoPane;
    private VBox competitionPane;

    // ------------------------------------------------------------ 竞争分析页签(§13.5 + D-10)
    private final Label compositionLabel = new Label();
    private final Label indexValueLabel = new Label("—");
    private final HBox levelBadgeBox = new HBox();
    private final VBox indexBarBox = new VBox();
    private final StatCard matchedCard = new StatCard(Icon.DOT,
            Icon.PRIMARY, "—", "匹配候选人");
    private final StatCard coverageCard = new StatCard(Icon.SQUARE,
            Icon.ACCENT, "—", "平均覆盖率");
    private final StatCard rankCard = new StatCard(Icon.TRIANGLE,
            Icon.SUCCESS, "—", "模拟样本内排名");
    private final FlowPane hotSkillsBox = new FlowPane(8, 6);
    private final Label salaryCompareLabel = new Label();
    private final Label sampleLabel = new Label("加载中…");
    private final VBox adviceBox = new VBox(6);

    public JobDetailPage(AppContext ctx, SessionManager sessions, long jobId) {
        super(ctx, sessions);
        this.jobId = jobId;
    }

    @Override
    protected void build() {
        getStylesheets().add(JobDetailPage.class.getResource("/css/rail-record.css").toExternalForm());
        // ---- 页签条:两 Button,互斥切换信息 / 竞争分析 ----
        HBox tabBar = new HBox(0, infoTabButton, competitionTabButton);
        tabBar.getStyleClass().add("tab-bar");
        infoTabButton.getStyleClass().addAll("tab-toggle", "active");
        competitionTabButton.getStyleClass().add("tab-toggle");
        infoTabButton.setOnAction(event -> selectTab(false));
        competitionTabButton.setOnAction(event -> selectTab(true));

        // ------------------------------------------------------------ 岗位信息页签
        titleLabel.getStyleClass().add("h1");
        companyLine.getStyleClass().add("muted");
        salaryLine.getStyleClass().add("fare-value");
        eduLine.getStyleClass().add("muted");
        yearLine.getStyleClass().add("muted");
        for (Label line : List.of(titleLabel, companyLine, descLabel, respLabel)) {
            line.setWrapText(true);
            line.setMinWidth(0);
            line.setPrefWidth(0);
            line.setMaxWidth(Double.MAX_VALUE);
            line.setMinHeight(Region.USE_PREF_SIZE);
        }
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
        Tables.setup(skillTable, NO_SKILL_RECORDS);

        TableColumn<JobMajor, String> majorNameCol =
                Tables.column("专业", 170, JobMajor::majorName);
        TableColumn<JobMajor, String> majorCategoryCol =
                Tables.column("专业类别", 120, JobMajor::majorCategory);
        TableColumn<JobMajor, String> requirementCol =
                Tables.centered(Tables.column("要求", 90,
                        m -> m.requirementType().label()));
        majorTable.getColumns().addAll(majorNameCol, majorCategoryCol, requirementCol);
        Tables.setup(majorTable, "当前岗位记录未列明专业要求，请核对招聘公告");

        favoriteButton.getStyleClass().add("btn-ghost");
        favoriteButton.setOnAction(event -> toggleFavorite());
        intentionButton.getStyleClass().add("btn-ghost");
        intentionButton.setOnAction(event -> toggleIntention());
        VBox jobName = new VBox(2, titleLabel, companyLine);
        jobName.setMinWidth(0);
        HBox.setHgrow(jobName, Priority.ALWAYS);
        Label salaryCaption = new Label("月薪");
        salaryCaption.getStyleClass().add("fare-caption");
        VBox fare = new VBox(0, salaryCaption, salaryLine);
        fare.setMinWidth(Region.USE_PREF_SIZE);
        fare.getStyleClass().add("fare-stub");
        HBox headline = new HBox(16, jobName, fare);
        headline.setAlignment(Pos.CENTER_LEFT);
        Card header = new Card(headline, tagLine);
        header.getStyleClass().add("job-ticket");
        if (sessions.role() == Role.STUDENT) {
            trackButton.setDisable(true);
            trackButton.getStyleClass().add("btn-primary");
            trackButton.setId("application-start");
            FlowPane actions = new FlowPane(9, 6, trackButton, favoriteButton, intentionButton);
            Label privacyHint = new Label("收藏和意向仅本人和管理员（只读）可见。提交意向不会向企业投递简历。");
            privacyHint.getStyleClass().add("record-note");
            privacyHint.setWrapText(true);
            interestBox.getChildren().addAll(actions, privacyHint);
            interestBox.getStyleClass().add("ticket-tear");
            interestBox.setDisable(true);
            header.getChildren().add(interestBox);
        }

        // 摘要先按必需 / 优先展示，原始可排序表格仍可展开查阅。
        Label skillTitle = new Label("技能要求");
        skillTitle.getStyleClass().add("record-heading");
        Region skillSpace = new Region();
        HBox.setHgrow(skillSpace, Priority.ALWAYS);
        skillDetails.getStyleClass().add("link-button");
        skillDetails.setId("job-skill-details");
        skillDetails.setOnAction(event -> {
            boolean show = !skillTable.isVisible();
            skillTable.setVisible(show);
            skillDetails.setText(show ? "收起等级与权重" : "查看等级与权重");
        });
        skillTable.setVisible(false);
        skillTable.managedProperty().bind(skillTable.visibleProperty());
        HBox skillHead = new HBox(8, skillTitle, skillSpace, skillDetails);
        skillHead.setAlignment(Pos.CENTER_LEFT);
        Card skillCard = new Card(skillHead, skillsSummary, skillTable);
        Card majorCard = new Card("专业要求", majorTable);
        Card about = new Card("岗位描述", descLabel);
        Label responsibilities = new Label("工作职责");
        responsibilities.getStyleClass().add("card-title");
        about.getChildren().addAll(responsibilities, respLabel);
        infoPane = new VBox(13, header, skillCard, about, majorCard);

        // ------------------------------------------------------------ 竞争分析页签(§13.5)
        indexValueLabel.setId("competition-index");
        matchedCard.setId("competition-matched");
        coverageCard.setId("competition-coverage");
        rankCard.setId("competition-rank");
        indexValueLabel.getStyleClass().add("kpi-value");
        HBox indexHead = new HBox(12, indexValueLabel, levelBadgeBox);
        indexHead.getStyleClass().add("toolbar");

        compositionLabel.setText("指数构成:匹配率 30% + 平均覆盖 25%"
                + " + 最高覆盖 20% + 技能稀缺度 15% + 薪资吸引力 10%(模拟)");
        compositionLabel.getStyleClass().add("muted");
        compositionLabel.setWrapText(true);
        compositionLabel.setMinWidth(0);
        compositionLabel.setPrefWidth(0);
        compositionLabel.setMaxWidth(Double.MAX_VALUE);

        sampleLabel.getStyleClass().add("muted");
        sampleLabel.setWrapText(true);
        sampleLabel.setMinWidth(0);
        sampleLabel.setPrefWidth(0);
        sampleLabel.setMaxWidth(Double.MAX_VALUE);

        Card indexCard = new Card("竞争分析(模拟)", indexHead, indexBarBox,
                compositionLabel, sampleLabel);

        // 3 个数据卡(§13.5):匹配候选人 / 覆盖率 / 排名;等宽同看板 KPI 行
        HBox statRow = new HBox(14, matchedCard, coverageCard, rankCard);
        for (StatCard card : List.of(matchedCard, coverageCard, rankCard)) {
            HBox.setHgrow(card, Priority.ALWAYS);
            card.setMaxWidth(Double.MAX_VALUE);
            card.setMinWidth(0);
            card.setPrefWidth(0);
        }

        Card hotCard = new Card("热门技能(权重核心,模拟)", hotSkillsBox);

        salaryCompareLabel.getStyleClass().add("muted");
        salaryCompareLabel.setWrapText(true);
        salaryCompareLabel.setMinWidth(0);
        salaryCompareLabel.setPrefWidth(0);
        salaryCompareLabel.setMaxWidth(Double.MAX_VALUE);
        Label salaryBasis = new Label("参考最近发布的最多 200 条同类站内岗位，可能包含本岗；按元取整，不代表实际发薪。");
        salaryBasis.setWrapText(true);
        salaryBasis.getStyleClass().add("muted");
        Card salaryCard = new Card("薪资对比(模拟)", salaryCompareLabel, salaryBasis);

        Card adviceCard = new Card("下一步怎么准备", adviceBox);

        competitionPane = new VBox(14, indexCard, statRow, hotCard, salaryCard,
                adviceCard);
        competitionPane.setVisible(false);
        competitionPane.setManaged(false);

        getChildren().addAll(tabBar, infoPane, competitionPane);
    }

    @Override
    java.util.function.Consumer<Page> bookmark() {
        boolean competition = competitionPane.isVisible();
        boolean details = skillTable.isVisible();
        return page -> {
            JobDetailPage detail = (JobDetailPage) page;
            detail.selectTab(competition);
            if (details) detail.skillDetails.fire();
        };
    }

    /** 切换页签:未选中侧 visible/managed 关闭,不参与布局与场景查找。 */
    private void selectTab(boolean competition) {
        infoTabButton.getStyleClass().remove("active");
        competitionTabButton.getStyleClass().remove("active");
        (competition ? competitionTabButton : infoTabButton)
                .getStyleClass().add("active");
        infoPane.setVisible(!competition);
        infoPane.setManaged(!competition);
        competitionPane.setVisible(competition);
        competitionPane.setManaged(competition);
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
        }, loaded -> {
            if (nav.isCurrent(this)) fill(loaded);
        }, e -> {
            if (nav.isCurrent(this)) UI.error("加载失败", e);
        });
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
                tag(job.workMode().label()), tag(job.status().label()),
                tag(Job.isSeeded(job.source()) ? "演示岗位" : "来源未核验"),
                eduLine, yearLine);
        salaryLine.setText(salary(job.salaryMin(), job.salaryMax()));
        eduLine.setText("学历要求:" + job.educationRequirement().label());
        String yearText = graduationYearText(job);
        yearLine.setText(yearText == null ? "" : yearText);
        yearLine.setVisible(yearText != null);
        yearLine.setManaged(yearText != null);
        descLabel.setText(job.description() == null ? "—" : job.description());
        respLabel.setText(job.responsibilities() == null ? "—" : job.responsibilities());
        fillSkills(detail.skills());
        skillTable.setItems(FXCollections.observableArrayList(detail.skills()));
        skillTable.setPrefHeight(tableHeight(detail.skills().size()));
        majorTable.setPrefHeight(tableHeight(detail.majors().size()));
        majorTable.setItems(FXCollections.observableArrayList(detail.majors()));

        boolean student = sessions.role() == Role.STUDENT;
        if (student) {
            trackButton.setOnAction(event -> nav.applicationTracker(job));
            interestBox.setDisable(false);
            trackButton.setDisable(false);
            InterestState state = loaded.state();
            boolean favorited = state != null && state.favorited();
            boolean intended = state != null && state.intended();
            favoriteButton.setText(favorited ? "★ 已收藏(点击取消)" : "☆ 收藏岗位");
            intentionButton.setText(intended ? "撤回求职意向" : "提交求职意向");
        }
        fillCompetition(job, loaded.competition());
    }

    private static double tableHeight(int rows) {
        return 50 + 42 * Math.max(1, Math.min(6, rows));
    }

    private void fillSkills(List<JobSkill> skills) {
        skillsSummary.getChildren().clear();
        skillDetails.setVisible(!skills.isEmpty());
        skillDetails.setManaged(!skills.isEmpty());
        if (skills.isEmpty()) {
            skillsSummary.getChildren().add(skillRecordNote(NO_SKILL_RECORDS
                    + "。可先查看下方岗位描述和工作职责。"));
            return;
        }
        var tasks = skills.stream().sorted(java.util.Comparator.comparing(
                        (JobSkill s) -> s.importance() != RequirementType.REQUIRED))
                .map(s -> new SkillTaskPanel.Item(s.skillName(), s.minLevel(),
                        s.importance().label(), s.importance().label() + "技能，参考目标：" + SkillTaskGuide.action(s.minLevel())))
                .toList();
        if (skills.stream().noneMatch(skill -> skill.importance() == RequirementType.REQUIRED)) {
            skillsSummary.getChildren().add(skillRecordNote("当前记录仅列优先技能，未列明必需项。"));
        }
        skillsSummary.getChildren().add(new SkillTaskPanel(tasks, tasks.getFirst()));
    }

    private static Label skillRecordNote(String message) {
        Label note = new Label(message);
        note.getStyleClass().add("muted");
        note.setWrapText(true);
        note.setMinWidth(0);
        note.setMinHeight(Region.USE_PREF_SIZE);
        return note;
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
                    "确定撤回校内求职意向吗？不会影响你在其他渠道的实际投递。");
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
        noteArea.setPromptText("意向备注（选填，200 字内）；"
                + "不要填写手机号、邮箱等联系方式");
        Label noteLabel = new Label("备注");
        noteLabel.getStyleClass().add("form-label");
        Label notice = new Label("仅登记校内求职意向，不会向用人单位投递简历。");
        notice.setWrapText(true);
        notice.getStyleClass().add("muted");
        VBox box = new VBox(8);
        box.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        box.getChildren().addAll(notice, noteLabel, noteArea);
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
            UI.info("已提交", "校内意向已登记。实际投递后可在“求职进度”中记录后续安排。");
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
        if (!ValidationUtils.isValidSalaryRange(min, max)) {
            return "待核对";
        }
        if (min == null && max == null) {
            return "未列明";
        }
        if (max == null) {
            return min + " 元/月起";
        }
        if (min == null) {
            return "≤ " + max + " 元/月";
        }
        return min.equals(max) ? min + " 元/月" : min + "-" + max + " 元/月";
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

    // ------------------------------------------------------------ 竞争分析页签(P8-D §4 + §13.5)

    /**
     * 竞争分析页签(§4.1 字段 → §13.5 布局):指数大数字 + 等级徽标 +
     * 进度条(DataBar),匹配候选人 / 覆盖率 / 排名 3 个 StatCard,
     * 热门技能 chips,薪资对比,建议列表;数字全为模拟口径,
     * 页面只做展示不做计算。描述文案保持单行(见类注释)。
     */
    private void fillCompetition(Job job, CompetitionResult competition) {
        boolean hasRequired = competition.requiredCount() > 0;
        boolean sameSalaryBasis = competition.usesSameSalaryBasisAs(job);
        boolean showIndex = hasRequired && sameSalaryBasis;
        compositionLabel.setVisible(showIndex);
        compositionLabel.setManaged(showIndex);
        if (showIndex) {
            indexValueLabel.setText(num(competition.competitionIndex()));
            levelBadgeBox.getChildren().setAll(levelBadge(competition));
            indexBarBox.getChildren().setAll(DataBar.score("竞争指数",
                    competition.competitionIndex(), "bar-fill-blue"));
        } else {
            indexValueLabel.setText(sameSalaryBasis || !hasRequired ? "暂不计分" : "待刷新");
            levelBadgeBox.getChildren().clear();
            indexBarBox.getChildren().clear();
        }
        if (hasRequired) {
            matchedCard.setValue(competition.matchedCount() + " / " + competition.candidateCount());
            matchedCard.setDesc("模拟候选人的必需技能覆盖率 ≥ 60%");
            coverageCard.setValue(pct(competition.avgCoverage()));
            coverageCard.setDesc("模拟候选人平均；最高 " + pct(competition.topCoverage()));
        } else {
            matchedCard.setValue("—");
            matchedCard.setDesc("岗位未列明必需技能，无法判断匹配人数");
            coverageCard.setValue("—");
            coverageCard.setDesc("没有必需技能清单，无法判断覆盖率");
        }
        if (!hasRequired) {
            rankCard.setValue("—");
            rankCard.setDesc("没有必需技能清单，不展示个人覆盖率和排名");
        } else if (competition.yourRank() != null && competition.unratedRequiredCount() > 0) {
            rankCard.setValue("—");
            rankCard.setDesc("有 " + competition.unratedRequiredCount()
                    + " 项必需技能尚未自评，暂不展示个人覆盖率和排名");
        } else if (competition.yourCoverage() != null && competition.yourRank() != null) {
            // D-10 口径自洽:池(candidateCount)不含你,排名分母
            // (rankTotal)含你;页面明示换算关系,不再让 123/124 裸并存。
            rankCard.setValue(competition.yourRank() + " / "
                    + competition.rankTotal());
            rankCard.setDesc("你的覆盖率 " + pct(competition.yourCoverage())
                    + ";池 " + competition.candidateCount() + "(不含你)"
                    + " + 你 = " + competition.rankTotal() + " 人");
        } else {
            rankCard.setValue("—");
            rankCard.setDesc("没有可用的学生画像，不展示个人覆盖率和排名");
        }

        hotSkillsBox.getChildren().clear();
        if (competition.hotSkills().isEmpty()) {
            Label emptyHot = new Label("当前记录未列明必需技能");
            emptyHot.getStyleClass().add("muted");
            hotSkillsBox.getChildren().add(emptyHot);
        } else {
            for (String skill : competition.hotSkills()) {
                hotSkillsBox.getChildren().add(tag(skill));
            }
        }

        salaryCompareLabel.setText(sameSalaryBasis ? salaryComparisonText(competition)
                : "薪资水平：岗位月薪或类别在读取期间更新，暂不作同类比较。请返回列表后重新打开岗位。");
        String sample = competition.insufficient() ? "模拟样本不足。"
                : "模拟样本含 " + PeerPool.SYNTHETIC_COUNT + " 名合成同伴，不是真实申请人统计。";
        sampleLabel.setText(sample + "样本内排名不代表招聘方排名；投递时间请核对招聘方公告。");

        adviceBox.getChildren().clear();
        for (int i = 0; i < competition.suggestions().size(); i++) {
            Label line = new Label((i + 1) + ". "
                    + competition.suggestions().get(i));
            line.setWrapText(true);
            line.setMinWidth(0);
            line.setPrefWidth(0);
            line.setMaxWidth(Double.MAX_VALUE);
            adviceBox.getChildren().add(line);
        }
    }

    /** 竞争等级徽标(§5.4 语义色):低=绿(机会)/ 中=中性 / 高=琥珀(激烈)。 */
    private static Badge levelBadge(CompetitionResult competition) {
        return switch (competition.level()) {
            case "高" -> Badge.warning("高竞争");
            case "低" -> Badge.success("低竞争");
            default -> Badge.neutral("中竞争");
        };
    }

    /** 薪资对比文案:与同类岗位(同类别 PUBLISHED)薪资中位数比,样本不足时如实标注。 */
    private static String salaryComparisonText(CompetitionResult competition) {
        String prefix = "薪资水平：";
        Integer low = competition.jobSalaryMin();
        Integer high = competition.jobSalaryMax();
        if (!ValidationUtils.isValidSalaryRange(low, high)) {
            return prefix + "岗位月薪记录异常，待核对，不作同类比较。";
        }
        if (low == null || high == null) {
            String bounds = low != null ? "下限 " + low + " 元/月，上限未列明"
                    : high != null ? "上限 " + high + " 元/月，下限未列明" : "未列明月薪";
            return prefix + bounds + "，不作同类比较。";
        }
        int midpoint = competition.jobSalaryMidpoint();
        String posting = low.equals(high) ? "标明月薪 " + low : "区间中点 " + midpoint;
        String own = prefix + posting + " 元/月";
        if (competition.categorySampleSize() == 0) {
            return own + "；同类岗位没有完整区间样本，不作同类比较。";
        }
        long median = competition.categoryMedianSalary();
        if (median == 0) {
            return own + "；同类样本中位数为 0，不作同类比较。";
        }
        String relation = midpoint < median ? "低于" : midpoint > median ? "高于" : "等于";
        return own + "，" + relation + "近期同类 " + competition.categorySampleSize()
                + " 条完整月薪区间中点的中位数（" + median + " 元/月）。";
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