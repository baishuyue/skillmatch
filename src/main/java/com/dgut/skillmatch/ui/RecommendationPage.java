package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.InterestStatus;
import com.dgut.skillmatch.model.InterestType;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.recommendation.SkillEvidence;
import com.dgut.skillmatch.recommendation.IntentShortlist;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.ShortlistNext;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.repository.JobInterestDao.InterestItem;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService.ProfileView;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.CheckBox;
import javafx.scene.layout.FlowPane;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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
            "完整度和求职方向来自当前资料；下方榜单保留生成时的结果。");

    private final Button generateButton = new Button("生成推荐");
    private Button reviewSkills;
    private final Label skillEvidence = new Label();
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

    private final CheckBox requirementsFirst = new CheckBox("条件优先");
    private final CheckBox intentFirst = new CheckBox("按意向筛选");
    private final ComboBox<String> intentGroup = new ComboBox<>();
    private final Label intentSummary = new Label();
    private final VBox shortlistNext = new VBox(5);
    private IntentShortlist.Result<Ranked> groups;
    private final Label requirementsSummary = new Label();
    private final Label selectedGuidance = new Label();
    private Session boardOwner;
    private final Label conditions = new Label();
    private long refreshId;
    private Runnable unsubscribe;
    private final Button requirementsDetail = new Button("核对详情");
    private final VBox requirementsBox = new VBox(6);
    private List<Ranked> originalRows = List.of();
    private long currentRunId;

    public RecommendationPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        completenessValue.getStyleClass().add("kpi-value");
        Label completenessLabel = new Label("当前画像完整度");
        completenessLabel.getStyleClass().add("kpi-label");
        VBox completenessCard = new VBox(completenessValue, completenessLabel);
        completenessCard.getStyleClass().addAll("kpi-card", "kpi-profile");

        directionValue.getStyleClass().add("kpi-value");
        Label directionLabel = new Label("当前求职方向");
        directionLabel.getStyleClass().add("kpi-label");
        VBox directionCardBox = new VBox(directionValue, directionLabel);
        directionCardBox.getStyleClass().addAll("kpi-card", "kpi-goal");

        latestTimeValue.getStyleClass().add("kpi-value");
        Label latestTimeLabel = new Label("榜单生成时间");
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
        FlowPane actionRow = new FlowPane(10, 8, generateButton);
        if (sessions.role() == Role.STUDENT) {
            reviewSkills = EvidencePreview.button(ctx, sessions);
            reviewSkills.setVisible(false);
            reviewSkills.managedProperty().bind(reviewSkills.visibleProperty());
            actionRow.getChildren().add(reviewSkills);
        }
        actionRow.getStyleClass().add("toolbar");
        VBox actionBar = new VBox(10);
        actionBar.getChildren().addAll(actionRow, introLabel);

        TableColumn<Ranked, Integer> rankCol =
                Tables.centered(Tables.column("原排名", 74, Ranked::rank));
        TableColumn<Ranked, String> titleCol =
                Tables.column("岗位", 190, r -> r.detail().jobTitle());
        TableColumn<Ranked, String> companyCol =
                Tables.column("用人单位", 150, r -> r.detail().companyName());
        TableColumn<Ranked, String> scoreCol =
                Tables.centered(Tables.column("总分", 80,
                        r -> MatchLevel.formatScore(
                                r.detail().totalScore().doubleValue())));
        TableColumn<Ranked, String> confidenceCol =
                Tables.centered(Tables.column("生成时完整度", 110,
                        r -> MatchLevel.formatScore(
                                r.detail().confidence().doubleValue() * 100) + "%"));
        TableColumn<Ranked, String> levelCol =
                Tables.badgeColumn("匹配等级", 110, r -> r.detail().matchLevel());
        TableColumn<Ranked, String> tierCol = Tables.column("条件核对", 110,
                r -> r.audit() == null ? "—" : RequirementsReport.shortLabel(r.audit()));
        tierCol.visibleProperty().bind(requirementsBox.visibleProperty());
        confidenceCol.visibleProperty().bind(requirementsBox.visibleProperty().not()
                .and(table.widthProperty().greaterThanOrEqualTo(715)));
        levelCol.visibleProperty().bind(table.widthProperty().greaterThanOrEqualTo(700));
        table.getColumns().addAll(rankCol, titleCol, companyCol, scoreCol, tierCol,
                confidenceCol, levelCol);
        table.setId("recommendationResults");
        Tables.setup(table, "暂无推荐结果");
        // 820 像素窗口保留岗位、单位、分数、条件和原名次。完整度及等级在详情中始终可查。
        titleCol.setMinWidth(130);
        companyCol.setMinWidth(102);
        scoreCol.setMinWidth(65);
        tierCol.setMinWidth(110);
        buildRequirementsBox();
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
        runBanner.setWrapText(true);
        runBanner.setMinHeight(USE_PREF_SIZE);
        emptyLabel.getStyleClass().add("muted");
        skillEvidence.setId("skillEvidence");
        skillEvidence.setWrapText(true);
        skillEvidence.setVisible(false);
        skillEvidence.managedProperty().bind(skillEvidence.visibleProperty());
        Card card = new Card("生成与查看推荐", actionBar, runBanner, skillEvidence);
        if (sessions.comparison() != null) {
            JobComparisonTray tray = new JobComparisonTray(ctx, sessions, table, row -> row.detail().jobId());
            tray.visibleProperty().bind(Bindings.createBooleanBinding(
                    () -> table.isVisible() && !table.getItems().isEmpty(),
                    table.visibleProperty(), table.itemsProperty()));
            tray.managedProperty().bind(tray.visibleProperty());
            card.getChildren().add(tray);
        }
        card.getChildren().addAll(requirementsBox, table, emptyLabel);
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

    private record Resume(long runId, long jobId, boolean requirements, boolean intent, int group) {}
    private Resume resume;

    @Override
    java.util.function.Consumer<Page> bookmark() {
        Ranked row = table.getSelectionModel().getSelectedItem();
        Resume position = new Resume(currentRunId, row == null ? 0 : row.detail().jobId(),
                requirementsFirst.isSelected(), intentFirst.isSelected(),
                intentGroup.getSelectionModel().getSelectedIndex());
        return page -> ((RecommendationPage) page).resume = position;
    }

    @Override
    void onLeave() {
        ++refreshId;
        clearRead("请重新打开推荐，读取当前工作区的结果。");
        if (unsubscribe != null) {
            unsubscribe.run();
            unsubscribe = null;
        }
    }

    private void clearRead(String message) {
        completenessValue.setText("—");
        directionValue.setText("—");
        latestTimeValue.setText("—");
        fillTable(null, null, false);
        emptyLabel.setText(message);
        interestTable.getItems().clear();
        if (reviewSkills != null) reviewSkills.setVisible(false);
    }

    private void invalidateGuidance() {
        boardOwner = null;
        requirementsSummary.setText("");
        clearSelectionAdvice();
    }

    @Override
    public void refresh() {
        if (!nav.isCurrent(this) || generateButton.isDisable()) return;
        if (unsubscribe == null) unsubscribe = sessions.whileContextActive(this::onLeave);
        clearRead("正在读取当前资料和保存的推荐…");
        long request = ++refreshId;
        Session session = sessions.session();
        final long id;
        try {
            id = nav.workingStudentId();
        } catch (DataAccessException | ValidationException e) {
            emptyLabel.setText("未能读取推荐结果，请重新打开本页重试。");
            UI.error("加载失败", e);
            return;
        }
        UI.db(() -> {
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
            var saved = ctx.recommendationService().latestSavedRun(session, id);
            GenerationResult latest = saved == null ? null : saved.result();
            Session owner = student.id() == id && student.userId() == session.userId()
                    && session.role() == Role.STUDENT ? session : null;
            boolean changed = latest != null && owner != null && changedRequiredRating(profile.skills(), latest);
            List<InterestItem> interests = session.role() == Role.STUDENT
                    ? ctx.interestService().listInterests(session, id)
                    : List.of();
            return new Loaded(completeness, direction, saved == null ? null : saved.createdAt(), latest,
                    interests, session.role() == Role.STUDENT && ctx.recommendationService().canReviewSkills(session),
                    owner, changed);
        }, result -> {
            if (request == refreshId && sessions.session() == session && nav.isCurrent(this)) {
                fill(result);
            }
        }, e -> {
            if (request == refreshId && sessions.session() == session && nav.isCurrent(this)) {
                emptyLabel.setText("未能读取推荐结果，请重新打开本页重试。");
                UI.error("加载失败", e);
            }
        });
    }

    // 只比较保存的必需技能自评；没记录过的字段不能用今天的资料补写，也不能据此宣称整份画像没变。
    private static boolean changedRequiredRating(List<StudentSkill> current, GenerationResult saved) {
        var levels = new HashMap<Long, Integer>();
        for (var skill : current) {
            levels.merge(skill.skillId(), skill.level(), (first, other) -> first.equals(other) ? first : -1);
        }
        // 同一轮中同技能的自评应该一致；已保存的“未填”也是一个可核对的状态。
        var priorLevels = new HashMap<Long, Optional<Integer>>();
        var conflictingSkills = new HashSet<Long>();
        for (var detail : saved.results()) {
            var audit = RequirementAudit.read(detail).orElse(null);
            if (audit == null) continue;
            for (var skill : audit.required()) {
                if (skill.id() <= 0) continue;
                var observed = Optional.ofNullable(skill.level());
                var previous = priorLevels.putIfAbsent(skill.id(), observed);
                if (previous != null && !previous.equals(observed)) conflictingSkills.add(skill.id());
            }
        }
        return priorLevels.entrySet().stream().anyMatch(entry -> {
            if (conflictingSkills.contains(entry.getKey())) return false;
            Integer now = levels.get(entry.getKey()); // null = 当前未填写，不能说“不会”
            return (now == null || (now >= 1 && now <= 5))
                    && !Objects.equals(entry.getValue().orElse(null), now);
        });
    }

    private void fill(Loaded loaded) {
        emptyLabel.setText("还没有推荐结果,点击「生成推荐」开始。");
        if (reviewSkills != null) reviewSkills.setVisible(loaded.canReviewSkills());
        completenessValue.setText(MatchLevel.formatScore(
                loaded.completeness() * 100) + "%");
        directionValue.setText(loaded.direction());
        latestTimeValue.setText(loaded.latest() == null ? "暂无"
                : loaded.latestTime() == null ? "生成时间未记录" : UI.dateTime(loaded.latestTime()));
        fillTable(loaded.latest(), loaded.owner(), loaded.changedRequiredRating());
        Resume saved = resume;
        resume = null;
        if (saved != null && currentRunId != 0 && saved.runId() == currentRunId) {
            if (requirementsBox.isVisible()) {
                requirementsFirst.setSelected(saved.requirements());
                intentGroup.getSelectionModel().select(saved.group());
                intentFirst.setSelected(saved.intent() && groups != null);
                displayOrder();
            }
            table.getSelectionModel().clearSelection();
            table.getItems().stream().filter(row -> row.detail().jobId() == saved.jobId()).findFirst()
                    .ifPresent(row -> {
                        table.getSelectionModel().select(row);
                        table.scrollTo(row);
                    });
        }
        interestTable.setItems(FXCollections.observableArrayList(
                loaded.interests()));
    }

    private void buildRequirementsBox() {
        requirementsFirst.setId("requirementsFirst");
        requirementsSummary.setId("requirementsSummary");
        requirementsSummary.setWrapText(true);
        requirementsSummary.setMinWidth(0);
        requirementsSummary.setMinHeight(USE_PREF_SIZE);
        selectedGuidance.setId("selectedJobGuidance");
        selectedGuidance.getStyleClass().add("advice-row");
        selectedGuidance.setWrapText(true);
        selectedGuidance.setMinWidth(0);
        selectedGuidance.setMaxWidth(Double.MAX_VALUE);
        selectedGuidance.setMinHeight(USE_PREF_SIZE);
        selectedGuidance.managedProperty().bind(selectedGuidance.visibleProperty());
        intentFirst.setId("intentFirst");
        intentFirst.setVisible(false);
        intentFirst.managedProperty().bind(intentFirst.visibleProperty());
        intentGroup.setId("intentGroup");
        intentGroup.setAccessibleText("按意向查看不同分组");
        intentGroup.getItems().setAll("同方向短名单", "还需核对", "偏好不同", "条件冲突");
        intentGroup.getSelectionModel().selectFirst();
        intentSummary.setId("intentSummary");
        intentSummary.setWrapText(true);
        intentSummary.setMinWidth(0);
        intentSummary.setMinHeight(USE_PREF_SIZE);
        intentSummary.getStyleClass().add("muted");
        for (var node : List.of(intentGroup, intentSummary)) {
            node.visibleProperty().bind(intentFirst.selectedProperty());
            node.managedProperty().bind(node.visibleProperty());
        }
        shortlistNext.setId("shortlistNext");
        shortlistNext.getStyleClass().add("advice-row");
        shortlistNext.visibleProperty().bind(intentFirst.selectedProperty()
                .and(intentGroup.getSelectionModel().selectedIndexProperty().isEqualTo(0))
                .and(Bindings.isNotEmpty(shortlistNext.getChildren())));
        shortlistNext.managedProperty().bind(shortlistNext.visibleProperty());
        requirementsDetail.setId("requirementsDetail");
        requirementsDetail.getStyleClass().add("btn-ghost");
        clearSelectionAdvice();
        requirementsDetail.setOnAction(event -> {
            Ranked row = table.getSelectionModel().getSelectedItem();
            if (canDescribe(row)) nav.matchDetail(row.runId(), row.detail().jobId());
            else clearSelectionAdvice();
        });
        Label note = new Label("仅调整本次入榜岗位的查看顺序：条件已对上 → 待核对 → 学历或毕业年份不符。"
                + "同组保留原排名，不改变分数。");
        note.setWrapText(true);
        note.setMinWidth(0);
        note.getStyleClass().add("muted");
        note.visibleProperty().bind(requirementsFirst.selectedProperty());
        note.managedProperty().bind(note.visibleProperty());
        conditions.setId("requirementsCounts");
        conditions.setWrapText(true);
        conditions.setMinWidth(0);
        conditions.getStyleClass().add("muted");
        conditions.visibleProperty().bind(intentFirst.selectedProperty().not());
        conditions.managedProperty().bind(conditions.visibleProperty());
        requirementsBox.getChildren().addAll(new FlowPane(16, 6, requirementsFirst, intentFirst,
                intentGroup, requirementsDetail), conditions, note, intentSummary, shortlistNext,
                requirementsSummary, selectedGuidance);
        requirementsBox.setVisible(false);
        requirementsBox.managedProperty().bind(requirementsBox.visibleProperty());
        requirementsFirst.setOnAction(event -> {
            intentFirst.setSelected(false);
            displayOrder();
        });
        intentFirst.setOnAction(event -> {
            requirementsFirst.setSelected(false);
            intentGroup.getSelectionModel().selectFirst();
            displayOrder();
        });
        intentGroup.setOnAction(event -> {
            if (intentFirst.isSelected()) displayOrder();
        });
        var selection = table.getSelectionModel();
        selection.selectedItemProperty().addListener(obs -> describe(selection.getSelectedItem()));
        selection.selectedIndexProperty().addListener(obs -> describe(selection.getSelectedItem()));
    }

    private void clearSelectionAdvice() {
        selectedGuidance.setText("");
        selectedGuidance.setVisible(false);
        requirementsDetail.setDisable(true);
    }

    /** 选中对象必须同时属于本轮原榜和当前分组，不能按相同岗位号复用上一轮依据。 */
    private boolean canDescribe(Ranked row) {
        var selection = table.getSelectionModel();
        int index = selection.getSelectedIndex();
        return boardOwner != null && boardOwner == sessions.session() && sessions.role() == Role.STUDENT
                && viewingOwn() && nav.isCurrent(this) && requirementsBox.isVisible() && table.isVisible()
                && row != null && row == selection.getSelectedItem()
                && index >= 0 && index < table.getItems().size() && table.getItems().get(index) == row
                && row.rank() > 0 && row.rank() <= originalRows.size() && originalRows.get(row.rank() - 1) == row
                && row.runId() == currentRunId && currentRunId > 0 && row.detail().jobId() > 0
                && row.audit() != null && row.audit().jobId() == row.detail().jobId();
    }

    private void describe(Ranked row) {
        Ranked focus = row == null && !table.getItems().isEmpty() ? table.getItems().get(0) : row;
        var evidence = focus == null ? null : SkillEvidence.read(focus.detail()).orElse(null);
        skillEvidence.setVisible(evidence != null);
        skillEvidence.setText(evidence == null ? "" : focus.detail().jobTitle() + " ｜ "
                + EvidencePreview.summary(evidence) + "。技能自评仅供核对，列表默认按综合匹配排序。");
        if (!canDescribe(row)) {
            clearSelectionAdvice();
            requirementsSummary.setText(intentFirst.isSelected()
                    ? "可切换分组，或取消「按意向筛选」查看原榜。"
                    : "选择岗位，查看本次生成时的条件依据。");
            return;
        }
        String text = row.detail().jobTitle() + "  /  " + RequirementsReport.summary(row.audit());
        if (intentFirst.isSelected() && row.intent() != null) {
            var intent = row.intent();
            var signals = new ArrayList<String>();
            signals.add("目标类别" + evidence(intent.category()));
            if (intent.city() != IntentShortlist.Signal.NOT_SET) signals.add("城市" + evidence(intent.city()));
            switch (intent.salary()) {
                case MATCH -> signals.add("月薪区间有交集");
                case DIFFERENT -> signals.add("已知月薪区间无交集（仅是求职偏好）");
                case UNKNOWN -> signals.add("月薪信息不足，需核对");
                case NOT_SET -> { /* 本次没有设置月薪偏好。 */ }
            }
            if (intent.employment() != IntentShortlist.Signal.NOT_SET) {
                signals.add("用工类型" + evidence(intent.employment()));
            }
            if (intent.workMode() != IntentShortlist.Signal.NOT_SET) {
                signals.add("办公方式" + evidence(intent.workMode()));
            }
            text += "\n生成时：" + String.join("、", signals) + "。";
        }
        requirementsSummary.setText(text);
        selectedGuidance.setText(SelectedJobGuidance.summary(row.audit()));
        selectedGuidance.setVisible(true);
        requirementsDetail.setDisable(false);
    }

    private static String evidence(IntentShortlist.Signal signal) {
        return switch (signal) {
            case MATCH -> "符合偏好";
            case DIFFERENT -> "与偏好不同";
            case UNKNOWN -> "资料不全";
            case NOT_SET -> "未指定";
        };
    }

    private List<Ranked> selectedGroup() {
        return switch (intentGroup.getSelectionModel().getSelectedIndex()) {
            case 1 -> groups.review();
            case 2 -> groups.other();
            case 3 -> groups.conflict();
            default -> groups.focus();
        };
    }

    private void displayOrder() {
        clearSelectionAdvice();
        boolean filtering = intentFirst.isSelected() && groups != null;
        var rows = filtering ? selectedGroup() : requirementsFirst.isSelected()
                ? RequirementAudit.prioritize(originalRows, Ranked::audit) : originalRows;
        table.getSortOrder().clear();
        table.getColumns().forEach(c -> c.setSortable(!requirementsFirst.isSelected() && !filtering));
        table.setPlaceholder(new Label(filtering ? "本组暂无岗位，可切换分组。" : "暂无推荐结果"));
        table.setItems(FXCollections.observableArrayList(rows));
        if (requirementsBox.isVisible() && !rows.isEmpty()) {
            table.getSelectionModel().selectFirst();
            table.scrollTo(0);
        }
        describe(table.getSelectionModel().getSelectedItem());
    }

    private void configureGroups() {
        groups = IntentShortlist.partition(originalRows, Ranked::audit, Ranked::intent);
        intentFirst.setVisible(true);
        boolean noCategory = originalRows.stream()
                .allMatch(r -> r.intent().category() == IntentShortlist.Signal.NOT_SET);
        String hint = noCategory ? "生成时未指定目标类别，无法判断方向是否一致。"
                : groups.focus().isEmpty() ? "短名单为空不代表没有合适岗位。"
                : "短名单仅收录目标类别一致、已填偏好和所列条件都能对上、必需技能自评达标的岗位。";
        intentSummary.setText("本榜 " + originalRows.size() + " 岗：同方向短名单 " + groups.focus().size()
                + "，还需核对 " + groups.review().size() + "，偏好不同 " + groups.other().size()
                + "，学历/年份冲突 " + groups.conflict().size() + "。\n" + hint
                + "仅按生成时的资料分组，不同偏好不是应聘限制。投递前请核实最新要求。");
    }

    private void showNextStep(ShortlistNext.Step step) {
        var owner = sessions.session();
        long runId = currentRunId;
        Label advice = new Label("先做这一件事  ·  " + step.message());
        advice.setId("shortlistAdvice");
        advice.getStyleClass().add("ai-summary");
        Label note = new Label("只统计这一步涉及的岗位，不代表完成后就会入榜。");
        note.getStyleClass().add("muted");
        for (Label line : List.of(advice, note)) {
            line.setWrapText(true);
            line.setMinWidth(0);
            line.setMaxWidth(Double.MAX_VALUE);
            line.setMinHeight(USE_PREF_SIZE);
        }

        // 保留各组原表，不另造一个“推荐”列表。下拉框可逐条核查计入分子的所有原榜行。
        Set<Long> involved = Set.copyOf(step.jobIds());
        List<Ranked> related = originalRows.stream().filter(r -> involved.contains(r.detail().jobId())).toList();
        ComboBox<String> ranks = new ComboBox<>();
        ranks.setId("shortlistRank");
        ranks.setAccessibleText("选择这一步涉及的原榜岗位");
        ranks.getItems().setAll(related.stream().map(r -> "原榜第 " + r.rank() + " 名").toList());
        ranks.getSelectionModel().selectFirst();
        Button evidence = new Button("定位相关岗位");
        evidence.setId("shortlistEvidence");
        evidence.getStyleClass().add("btn-ghost");
        evidence.setOnAction(event -> {
            int selected = ranks.getSelectionModel().getSelectedIndex();
            if (selected < 0 || !canOpenStep(owner, runId)) return;
            int group = switch (step.band()) {
                case REVIEW -> 1;
                case OTHER -> 2;
                case CONFLICT -> 3;
                case FOCUS -> throw new IllegalStateException("短名单非空");
            };
            intentGroup.getSelectionModel().select(group);
            var target = related.get(selected);
            table.getSelectionModel().select(target);
            table.scrollTo(target);
            table.requestFocus();
            revealEvidence();
        });
        FlowPane actions = new FlowPane(10, 6, ranks, evidence);
        String destination = switch (step.kind()) {
            case SET_CATEGORY, CATEGORY, CITY, SALARY, EMPLOYMENT, WORK_MODE -> "查看求职偏好";
            case ASSESS -> "查看技能画像";
            case EDUCATION, GRADUATION, MAJOR -> "查看基本信息";
            default -> null;
        };
        if (destination != null) {
            Button open = new Button(destination);
            open.setId("shortlistGo");
            open.getStyleClass().add("btn-ghost");
            open.setOnAction(event -> {
                if (!canOpenStep(owner, runId)) return;
                switch (step.kind()) {
                    case ASSESS -> nav.skills();
                    case EDUCATION, GRADUATION, MAJOR -> nav.profile();
                    default -> nav.preference();
                }
            });
            actions.getChildren().add(open);
        }
        shortlistNext.getChildren().setAll(advice, actions, note);
    }

    /** 窄屏时 TableView.scrollTo 只滚动表内，外层仍可能停在已经收起的建议卡上。 */
    private void revealEvidence() {
        for (var parent = getParent(); parent != null; parent = parent.getParent()) {
            if (!(parent instanceof ScrollPane scroll) || scroll.getContent() != this) continue;
            scroll.applyCss();
            scroll.layout();
            double height = scroll.getViewportBounds().getHeight();
            double range = getHeight() - height;
            if (range <= 0) return;
            double bottom = sceneToLocal(table.localToScene(table.getBoundsInLocal())).getMaxY();
            double needed = (bottom - height + 6) / range;
            scroll.setVvalue(Math.min(scroll.getVmax(), Math.max(scroll.getVvalue(), needed)));
            return;
        }
    }

    private boolean canOpenStep(Session owner, long runId) {
        return sessions.session() == owner && sessions.role() == Role.STUDENT && viewingOwn()
                && nav.isCurrent(this) && runId == currentRunId && shortlistNext.isVisible();
    }

    private void fillTable(GenerationResult latest, Session owner, boolean changedRequiredRating) {
        invalidateGuidance();
        shortlistNext.getChildren().clear();
        requirementsFirst.setSelected(false);
        intentFirst.setSelected(false);
        intentFirst.setVisible(false);
        intentSummary.setText("");
        groups = null;
        requirementsBox.setVisible(false);
        originalRows = List.of();
        skillEvidence.setVisible(false);
        if (latest == null) {
            table.getItems().clear();
            runBanner.setText("");
            skillEvidence.setText("");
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
        runBanner.setText("已保存的推荐：候选 " + latest.candidateCount() + " 个岗位 · 入榜 " + latest.topN() + " 个。"
                + (changedRequiredRating ? "有必需技能的自评与生成时不同。" : "")
                + "分数和建议不会自动更新。要按当前资料重新匹配，请点击「生成推荐」。");
        table.setVisible(true);
        table.setManaged(true);
        emptyLabel.setVisible(false);
        emptyLabel.setManaged(false);
        List<Ranked> rows = new ArrayList<>();
        List<MatchDetail> all = latest.results();
        for (int i = 0; i < all.size(); i++) {
            MatchDetail detail = all.get(i);
            var audit = RequirementAudit.read(detail).orElse(null);
            var intent = audit != null && sessions.role() == Role.STUDENT
                    ? IntentShortlist.read(detail).orElse(null) : null;
            rows.add(new Ranked(i + 1, currentRunId, detail, audit, intent));
        }
        originalRows = List.copyOf(rows);
        boolean available = owner != null && owner == sessions.session() && viewingOwn()
                && owner.role() == Role.STUDENT && currentRunId > 0 && !rows.isEmpty()
                && rows.size() == latest.topN() && rows.stream().allMatch(r -> r.audit() != null && r.detail().jobId() > 0)
                && rows.stream().map(r -> r.detail().jobId()).distinct().count() == rows.size();
        if (available) boardOwner = owner;
        requirementsBox.setVisible(available);
        if (available) {
            if (rows.stream().allMatch(r -> r.intent() != null)) {
                configureGroups();
                if (groups.focus().isEmpty() && viewingOwn() && currentRunId > 0) {
                    ShortlistNext.plan(rows.stream().map(r -> new ShortlistNext.Row(r.audit(), r.intent()))
                            .toList()).ifPresent(this::showNextStep);
                }
            }
            long conflicts = rows.stream().filter(r ->
                    r.audit().tier() == RequirementAudit.Tier.CONFLICT).count();
            long documented = rows.stream().filter(r ->
                    r.audit().tier() == RequirementAudit.Tier.DOCUMENTED).count();
            conditions.setText("本榜 " + rows.size() + " 岗：已对上 " + documented + "，待核对 "
                    + (rows.size() - conflicts - documented) + "，明确冲突 " + conflicts + "。"
                    + (conflicts == rows.size() ? "本榜均有学历或毕业年份冲突，请到岗位库查看其他机会。"
                            : "核对列数字为必需技能自评达标数 / 总数。"));
        }
        displayOrder();
    }

    private void generate() {
        if (!nav.isCurrent(this) || generateButton.isDisable()) return;
        ++refreshId;
        invalidateGuidance();
        Session session = sessions.session();
        final long id;
        try {
            id = nav.workingStudentId();
        } catch (DataAccessException | ValidationException e) {
            UI.error("生成失败", e);
            return;
        }
        generateButton.setDisable(true);
        UI.db(() -> ctx.recommendationService().generate(session, id), result -> {
            if (sessions.session() != session || !nav.isCurrent(this)) return;
            generateButton.setDisable(false);
            UI.info("生成完成", "共评估 " + result.candidateCount() + " 个岗位，"
                    + "推荐其中 " + result.topN() + " 个。");
            refresh();
        }, e -> {
            if (sessions.session() != session || !nav.isCurrent(this)) return;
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

    private record Ranked(int rank, long runId, MatchDetail detail, RequirementAudit audit,
                          IntentShortlist.Snapshot intent) {
    }

    private record Loaded(double completeness, String direction,
                          LocalDateTime latestTime, GenerationResult latest,
                          List<InterestItem> interests, boolean canReviewSkills, Session owner, boolean changedRequiredRating) {
    }
}