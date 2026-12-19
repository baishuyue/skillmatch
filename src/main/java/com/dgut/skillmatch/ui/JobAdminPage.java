package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.service.JobService.JobDetail;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * 岗位管理页(E.17,仅 ADMIN 导航可达):全量岗位列表(含草稿/已归档)
 * + 关键词/状态查询;新建保存为 DRAFT;发布(DRAFT→PUBLISHED,需 ≥1 个
 * 必需技能,BIZ-002);下架(PUBLISHED→ARCHIVED);删除(仅 DRAFT)。
 * 发布/下架/删除由服务层写 audit_logs;下架后历史推荐快照仍可查看。
 *
 * <p>页面字段统一在 build() 首部赋值:Page 基类构造器调用 build() 时
 * 子类声明处初始化器尚未执行(JLS 12.5),声明处 new 会得到 null 字段。
 * 数据缓存字段仅在 refresh() 之后读取,声明处初始化不受影响。
 */
public class JobAdminPage extends Page {
    private TextField keywordField;
    private ComboBox<JobStatus> statusBox;
    private Button searchButton;
    private Button resetButton;
    private Button addButton;
    private Button editButton;
    private Button publishButton;
    private Button archiveButton;
    private Button deleteButton;
    private TableView<JobSummary> table;
    private Label inventory;

    /** 已加载的全量岗位与字典选项(build() 不读取,refresh 后才用)。 */
    private List<JobSummary> all = List.of();
    private List<Skill> skillChoices = List.of();
    private List<Major> majorChoices = List.of();
    private List<JobCategory> categoryChoices = List.of();

    public JobAdminPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        keywordField = new TextField();
        keywordField.setPromptText("岗位名称 / 用人单位 / 城市关键词");
        keywordField.setPrefWidth(210);
        statusBox = new ComboBox<>();
        statusBox.setPrefWidth(120);
        statusBox.getItems().add(null);
        statusBox.getItems().addAll(JobStatus.values());
        statusBox.setConverter(converter(JobStatus::label, "全部状态"));
        statusBox.getSelectionModel().selectFirst();

        searchButton = new Button("查询");
        searchButton.getStyleClass().add("btn-primary");
        searchButton.setOnAction(event -> applyFilter());
        resetButton = new Button("重置");
        resetButton.getStyleClass().add("btn-ghost");
        resetButton.setOnAction(event -> {
            keywordField.clear();
            statusBox.getSelectionModel().selectFirst();
            applyFilter();
        });

        addButton = new Button("新增岗位");
        addButton.getStyleClass().add("btn-primary");
        addButton.setOnAction(event -> showEditor(null));
        editButton = new Button("编辑草稿");
        editButton.getStyleClass().add("btn-ghost");
        editButton.setOnAction(event -> {
            JobSummary selected = table.getSelectionModel().getSelectedItem();
            if (selected != null && selected.status() == JobStatus.DRAFT) {
                showEditor(selected);
            }
        });
        publishButton = new Button("发布");
        publishButton.getStyleClass().add("btn-primary");
        publishButton.setOnAction(event -> publish());
        archiveButton = new Button("下架");
        archiveButton.getStyleClass().add("btn-warn");
        archiveButton.setOnAction(event -> archive());
        deleteButton = new Button("删除草稿");
        deleteButton.getStyleClass().add("btn-danger");
        deleteButton.setOnAction(event -> delete());
        editButton.setDisable(true);
        publishButton.setDisable(true);
        archiveButton.setDisable(true);
        deleteButton.setDisable(true);

        FlowPane filterBar = new FlowPane(10, 10);
        filterBar.getStyleClass().add("toolbar");
        filterBar.getChildren().addAll(keywordField, statusBox, searchButton,
                resetButton);
        FlowPane actionsBar = new FlowPane(10, 10);
        actionsBar.getStyleClass().add("toolbar");
        actionsBar.getChildren().addAll(addButton, editButton, publishButton,
                archiveButton, deleteButton);

        Button sources = new Button("来源核对");
        sources.getStyleClass().add("btn-ghost");
        sources.setOnAction(event -> {
            Session actor = sessions.session();
            if (sessions.targetStudentId() != null) return;
            sources.setDisable(true);
            UI.db(() -> ctx.jobService().sourceReferences(actor), refs -> {
                sources.setDisable(false);
                if (sessions.session() == actor && sessions.targetStudentId() == null
                        && getScene() != null && getScene().getWindow() != null) {
                    JobSourceDialog.show(getScene().getWindow(), refs);
                }
            }, e -> {
                sources.setDisable(false);
                if (sessions.session() == actor) UI.error("无法读取来源清单", e);
            });
        });
        filterBar.getChildren().add(sources);
        inventory = new Label();
        inventory.getStyleClass().add("muted");
        inventory.setWrapText(true);

        table = new TableView<>();
        TableColumn<JobSummary, String> titleCol =
                Tables.column("岗位名称", 180, s -> s.sourceLabel() + " · " + s.title());
        TableColumn<JobSummary, String> categoryCol =
                Tables.column("类别", 110, JobSummary::categoryName);
        TableColumn<JobSummary, String> companyCol =
                Tables.column("用人单位", 140, JobSummary::companyName);
        TableColumn<JobSummary, String> cityCol =
                Tables.column("城市", 80, JobSummary::city);
        TableColumn<JobSummary, String> salaryCol =
                Tables.column("月薪", 130, this::salaryText);
        TableColumn<JobSummary, String> employmentCol =
                Tables.column("用工", 90, s -> s.employmentType().label());
        TableColumn<JobSummary, String> modeCol =
                Tables.column("办公", 80, s -> s.workMode().label());
        TableColumn<JobSummary, String> statusCol = Tables.centered(
                Tables.column("状态", 90, s -> s.status().label()));
        TableColumn<JobSummary, String> publishedCol =
                Tables.column("发布时间", 150, s -> UI.dateTime(s.publishedAt()));
        table.getColumns().addAll(titleCol, categoryCol, companyCol, cityCol,
                salaryCol, employmentCol, modeCol, statusCol, publishedCol);
        Tables.setup(table, "暂无岗位;点击「新增岗位」创建第一个岗位");
        table.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> updateActions(now));
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                JobSummary selected = table.getSelectionModel().getSelectedItem();
                if (selected == null) {
                    return;
                }
                if (selected.status() == JobStatus.DRAFT) {
                    showEditor(selected);
                } else {
                    UI.info("仅草稿可编辑",
                            "只有 DRAFT(草稿)状态的岗位可以编辑或删除;"
                                    + "已发布岗位可下架,已归档岗位保持只读。");
                }
            }
        });

        Label hint = new Label("发布前至少填写一项必需技能。发布、下架和删除均有操作记录。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        Card card = new Card("岗位列表", filterBar, inventory, actionsBar, table);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        getChildren().addAll(card, hint);
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        UI.db(() -> new Loaded(
                ctx.jobService().listAllForAdmin(session),
                ctx.dictionaryService().listActiveSkills(),
                ctx.dictionaryService().listMajors(),
                ctx.dictionaryService().listJobCategories()),
                this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        all = loaded.jobs();
        skillChoices = loaded.skills();
        majorChoices = loaded.majors();
        categoryChoices = loaded.categories();
        applyFilter();
    }

    // ------------------------------------------------------------ 查询(客户端过滤)

    private void applyFilter() {
        String raw = keywordField.getText();
        String keyword = raw == null || raw.isBlank() ? null : raw.trim();
        JobStatus status = statusBox.getValue();
        List<JobSummary> filtered = new ArrayList<>();
        for (JobSummary job : all) {
            if (keyword != null && !matchesKeyword(job, keyword)) {
                continue;
            }
            if (status != null && job.status() != status) {
                continue;
            }
            filtered.add(job);
        }
        long published = all.stream().filter(j -> j.status() == JobStatus.PUBLISHED).count();
        long draft = all.stream().filter(j -> j.status() == JobStatus.DRAFT).count();
        long archived = all.stream().filter(j -> j.status() == JobStatus.ARCHIVED).count();
        long demo = all.stream().filter(JobSummary::seeded).count();
        inventory.setText("库内 %d 条（含演示 %d 条）  ·  已发布 %d  ·  草稿 %d  ·  已归档 %d  ·  当前显示 %d"
                .formatted(all.size(), demo, published, draft, archived, filtered.size()));
        table.setItems(FXCollections.observableArrayList(filtered));
        updateActions(table.getSelectionModel().getSelectedItem());
    }

    private static boolean matchesKeyword(JobSummary job, String keyword) {
        String key = keyword.toLowerCase(java.util.Locale.ROOT);
        String title = job.title() == null ? "" : job.title();
        String company = job.companyName() == null ? "" : job.companyName();
        String city = job.city() == null ? "" : job.city();
        return title.toLowerCase(java.util.Locale.ROOT).contains(key)
                || company.toLowerCase(java.util.Locale.ROOT).contains(key)
                || city.toLowerCase(java.util.Locale.ROOT).contains(key);
    }

    private void updateActions(JobSummary selected) {
        boolean draft = selected != null && selected.status() == JobStatus.DRAFT;
        boolean published = selected != null
                && selected.status() == JobStatus.PUBLISHED;
        editButton.setDisable(!draft);
        publishButton.setDisable(!draft);
        archiveButton.setDisable(!published);
        deleteButton.setDisable(!draft);
    }

    // ------------------------------------------------------------ 发布 / 下架 / 删除

    private void publish() {
        JobSummary selected = table.getSelectionModel().getSelectedItem();
        if (selected == null || selected.status() != JobStatus.DRAFT) {
            return;
        }
        boolean confirmed = UI.confirm("发布岗位",
                "发布后岗位进入岗位库并对全部角色可见;确定发布「"
                        + selected.title() + "」吗?");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long jobId = selected.id();
        String title = selected.title();
        UI.db(() -> {
            ctx.jobService().publishJob(session, jobId);
            return true;
        }, ok -> {
            UI.info("已发布", "岗位「" + title + "」已发布。");
            refresh();
        }, e -> UI.error("发布失败", e));
    }

    private void archive() {
        JobSummary selected = table.getSelectionModel().getSelectedItem();
        if (selected == null || selected.status() != JobStatus.PUBLISHED) {
            return;
        }
        boolean confirmed = UI.confirm("下架岗位",
                "下架(ARCHIVED)后岗位不再进入新的推荐,历史推荐快照与匹配详情"
                        + "仍可查看;确定下架「" + selected.title() + "」吗?");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long jobId = selected.id();
        String title = selected.title();
        UI.db(() -> {
            ctx.jobService().archiveJob(session, jobId);
            return true;
        }, ok -> {
            UI.info("已下架", "岗位「" + title + "」已下架(ARCHIVED)。");
            refresh();
        }, e -> UI.error("下架失败", e));
    }

    private void delete() {
        JobSummary selected = table.getSelectionModel().getSelectedItem();
        if (selected == null || selected.status() != JobStatus.DRAFT) {
            return;
        }
        boolean confirmed = UI.confirm("删除草稿",
                "确定删除草稿「" + selected.title() + "」吗?删除后不可恢复。");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long jobId = selected.id();
        String title = selected.title();
        UI.db(() -> {
            ctx.jobService().deleteJob(session, jobId);
            return true;
        }, ok -> {
            UI.info("已删除", "草稿岗位「" + title + "」已删除。");
            refresh();
        }, e -> UI.error("删除失败", e));
    }

    // ------------------------------------------------------------ 新增 / 编辑对话框

    private void showEditor(JobSummary existing) {
        if (existing == null) {
            showEditorDialog(null, null);
            return;
        }
        Session session = sessions.session();
        long jobId = existing.id();
        UI.db(() -> ctx.jobService().getJobDetail(session, jobId),
                detail -> showEditorDialog(existing, detail),
                e -> UI.error("加载岗位失败", e));
    }

    private void showEditorDialog(JobSummary existing, JobDetail detail) {
        boolean edit = existing != null;
        Job job = edit ? detail.job() : null;

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(edit ? "编辑岗位(草稿)" : "新增岗位(保存为草稿)");
        dialog.setHeaderText(null);
        dialog.setResizable(true);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.setPrefWidth(660);
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText("保存草稿");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        TextField titleField = new TextField();
        titleField.setPromptText("2-50 字");
        TextField companyField = new TextField();
        companyField.setPromptText("2-50 字");
        TextField cityField = new TextField();
        cityField.setPromptText("如:广州(2-20 字)");
        TextField salaryMinField = new TextField();
        salaryMinField.setPromptText("0-1000000,留空=面议");
        TextField salaryMaxField = new TextField();
        salaryMaxField.setPromptText("0-1000000,留空=面议");
        TextField yearMinField = new TextField();
        yearMinField.setPromptText("如 2026,留空=不限");
        TextField yearMaxField = new TextField();
        yearMaxField.setPromptText("如 2027,留空=不限");

        ComboBox<JobCategory> categoryBox = new ComboBox<>();
        categoryBox.setMaxWidth(Double.MAX_VALUE);
        categoryBox.getItems().addAll(categoryChoices);
        categoryBox.setConverter(converter(JobCategory::name, "请选择岗位类别"));
        ComboBox<EducationRequirement> educationBox = new ComboBox<>();
        educationBox.setMaxWidth(Double.MAX_VALUE);
        educationBox.getItems().addAll(EducationRequirement.values());
        educationBox.setConverter(converter(EducationRequirement::label, "请选择学历要求"));
        ComboBox<EmploymentType> employmentBox = new ComboBox<>();
        employmentBox.setMaxWidth(Double.MAX_VALUE);
        employmentBox.getItems().addAll(EmploymentType.values());
        employmentBox.setConverter(converter(EmploymentType::label, "请选择用工类型"));
        ComboBox<WorkMode> workModeBox = new ComboBox<>();
        workModeBox.setMaxWidth(Double.MAX_VALUE);
        workModeBox.getItems().addAll(WorkMode.values());
        workModeBox.setConverter(converter(WorkMode::label, "请选择办公方式"));

        TextArea descArea = new TextArea();
        descArea.setWrapText(true);
        descArea.setPrefRowCount(3);
        descArea.setPromptText("岗位描述(2000 字内)");
        TextArea respArea = new TextArea();
        respArea.setWrapText(true);
        respArea.setPrefRowCount(3);
        respArea.setPromptText("职责描述(2000 字内)");

        if (edit) {
            titleField.setText(job.title());
            companyField.setText(job.companyName());
            cityField.setText(job.city());
            salaryMinField.setText(job.salaryMin() == null ? ""
                    : String.valueOf(job.salaryMin()));
            salaryMaxField.setText(job.salaryMax() == null ? ""
                    : String.valueOf(job.salaryMax()));
            yearMinField.setText(job.graduationYearMin() == null ? ""
                    : String.valueOf(job.graduationYearMin()));
            yearMaxField.setText(job.graduationYearMax() == null ? ""
                    : String.valueOf(job.graduationYearMax()));
            categoryBox.getSelectionModel().select(categoryChoices.stream()
                    .filter(c -> c.id() == job.categoryId()).findFirst().orElse(null));
            educationBox.getSelectionModel().select(job.educationRequirement());
            employmentBox.getSelectionModel().select(job.employmentType());
            workModeBox.getSelectionModel().select(job.workMode());
            descArea.setText(job.description() == null ? "" : job.description());
            respArea.setText(job.responsibilities() == null ? ""
                    : job.responsibilities());
        } else {
            educationBox.getSelectionModel().select(EducationRequirement.BACHELOR);
            employmentBox.getSelectionModel().select(EmploymentType.BOTH);
            workModeBox.getSelectionModel().select(WorkMode.ONSITE);
        }

        ObservableList<JobSkill> skills = FXCollections.observableArrayList(
                edit ? detail.skills() : List.<JobSkill>of());
        ObservableList<JobMajor> majors = FXCollections.observableArrayList(
                edit ? detail.majors() : List.<JobMajor>of());

        TableView<JobSkill> skillTable = new TableView<>();
        TableColumn<JobSkill, String> skillNameCol =
                Tables.column("技能", 170, JobSkill::skillName);
        TableColumn<JobSkill, String> importanceCol = Tables.centered(
                Tables.column("要求", 80, s -> s.importance().label()));
        TableColumn<JobSkill, Integer> minLevelCol = Tables.centered(
                Tables.column("最低等级", 90, JobSkill::minLevel));
        TableColumn<JobSkill, String> weightCol = Tables.centered(
                Tables.column("权重", 70, s -> s.weight().stripTrailingZeros()
                        .toPlainString()));
        skillTable.getColumns().addAll(skillNameCol, importanceCol, minLevelCol,
                weightCol);
        skillTable.setItems(skills);
        skillTable.setPrefHeight(140);
        Tables.setup(skillTable, "至少添加 1 个必需(REQUIRED)技能后才能保存草稿");

        TableView<JobMajor> majorTable = new TableView<>();
        TableColumn<JobMajor, String> majorNameCol =
                Tables.column("专业", 170, JobMajor::majorName);
        TableColumn<JobMajor, String> majorCategoryCol =
                Tables.column("专业类别", 130, JobMajor::majorCategory);
        TableColumn<JobMajor, String> majorReqCol = Tables.centered(
                Tables.column("要求", 80, m -> m.requirementType().label()));
        majorTable.getColumns().addAll(majorNameCol, majorCategoryCol, majorReqCol);
        majorTable.setItems(majors);
        majorTable.setPrefHeight(110);
        Tables.setup(majorTable, "留空表示未录入专业要求，不代表招聘方不限专业");

        Button addSkillButton = new Button("添加技能要求");
        addSkillButton.getStyleClass().add("btn-ghost");
        addSkillButton.setOnAction(event -> showSkillDialog(skills));
        Button removeSkillButton = new Button("移除选中技能");
        removeSkillButton.getStyleClass().add("btn-danger");
        removeSkillButton.setOnAction(event -> {
            JobSkill selected = skillTable.getSelectionModel().getSelectedItem();
            if (selected != null) {
                skills.remove(selected);
            }
        });
        Button addMajorButton = new Button("添加专业要求");
        addMajorButton.getStyleClass().add("btn-ghost");
        addMajorButton.setOnAction(event -> showMajorDialog(majors));
        Button removeMajorButton = new Button("移除选中专业");
        removeMajorButton.getStyleClass().add("btn-danger");
        removeMajorButton.setOnAction(event -> {
            JobMajor selected = majorTable.getSelectionModel().getSelectedItem();
            if (selected != null) {
                majors.remove(selected);
            }
        });

        HBox skillBar = new HBox(10);
        skillBar.getStyleClass().add("toolbar");
        skillBar.getChildren().addAll(addSkillButton, removeSkillButton);
        HBox majorBar = new HBox(10);
        majorBar.getStyleClass().add("toolbar");
        majorBar.getChildren().addAll(addMajorButton, removeMajorButton);

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.add(caption("岗位名称"), 0, 0);
        form.add(titleField, 1, 0);
        form.add(caption("岗位类别"), 2, 0);
        form.add(categoryBox, 3, 0);
        form.add(caption("用人单位名称"), 0, 1);
        form.add(companyField, 1, 1);
        form.add(caption("工作城市"), 2, 1);
        form.add(cityField, 3, 1);
        form.add(caption("月薪下限"), 0, 2);
        form.add(salaryMinField, 1, 2);
        form.add(caption("月薪上限"), 2, 2);
        form.add(salaryMaxField, 3, 2);
        form.add(caption("学历要求"), 0, 3);
        form.add(educationBox, 1, 3);
        form.add(caption("用工类型"), 2, 3);
        form.add(employmentBox, 3, 3);
        form.add(caption("办公方式"), 0, 4);
        form.add(workModeBox, 1, 4);
        form.add(caption("毕业年份下限"), 2, 4);
        form.add(yearMinField, 3, 4);
        form.add(caption("毕业年份上限"), 0, 5);
        form.add(yearMaxField, 1, 5);
        form.add(caption("岗位描述"), 0, 6);
        form.add(descArea, 1, 6, 3, 1);
        form.add(caption("职责描述"), 0, 7);
        form.add(respArea, 1, 7, 3, 1);

        VBox box = new VBox(12);
        box.getChildren().addAll(form,
                new Card("技能要求(需 ≥1 个 REQUIRED)", skillBar, skillTable),
                new Card("专业要求(可选)", majorBar, majorTable));
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        scroll.setPrefHeight(560);
        pane.setContent(scroll);

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            String title = trimmed(titleField);
            String company = trimmed(companyField);
            String city = trimmed(cityField);
            if (title.length() < 2) {
                event.consume();
                UI.warn("请填写岗位名称", "岗位名称至少 2 个字(50 字内)");
                return;
            }
            if (categoryBox.getValue() == null) {
                event.consume();
                UI.warn("请选择岗位类别", "岗位类别不能为空");
                return;
            }
            if (company.length() < 2) {
                event.consume();
                UI.warn("请填写用人单位名称", "用人单位名称至少 2 个字(50 字内)");
                return;
            }
            if (city.length() < 2) {
                event.consume();
                UI.warn("请填写工作城市", "工作城市至少 2 个字(20 字内)");
                return;
            }
            Integer salaryMin = parseIntOrNull(salaryMinField.getText());
            Integer salaryMax = parseIntOrNull(salaryMaxField.getText());
            if (hasText(salaryMinField.getText()) && salaryMin == null) {
                event.consume();
                UI.warn("月薪下限格式不对", "请填写 0-1000000 的数字,或留空表示面议");
                return;
            }
            if (hasText(salaryMaxField.getText()) && salaryMax == null) {
                event.consume();
                UI.warn("月薪上限格式不对", "请填写 0-1000000 的数字,或留空表示面议");
                return;
            }
            if (salaryMin != null && salaryMax != null && salaryMin > salaryMax) {
                event.consume();
                UI.warn("薪资范围不对", "月薪下限不能大于上限");
                return;
            }
            Integer yearMin = parseIntOrNull(yearMinField.getText());
            Integer yearMax = parseIntOrNull(yearMaxField.getText());
            if (hasText(yearMinField.getText()) && yearMin == null) {
                event.consume();
                UI.warn("毕业年份下限格式不对", "请填写 2000-2100 的数字,或留空表示不限");
                return;
            }
            if (hasText(yearMaxField.getText()) && yearMax == null) {
                event.consume();
                UI.warn("毕业年份上限格式不对", "请填写 2000-2100 的数字,或留空表示不限");
                return;
            }
            if (yearMin != null && yearMax != null && yearMin > yearMax) {
                event.consume();
                UI.warn("毕业年份范围不对", "毕业年份下限不能大于上限");
                return;
            }
            if (educationBox.getValue() == null) {
                event.consume();
                UI.warn("请选择学历要求", "学历要求不能为空");
                return;
            }
            if (employmentBox.getValue() == null) {
                event.consume();
                UI.warn("请选择用工类型", "用工类型不能为空");
                return;
            }
            if (workModeBox.getValue() == null) {
                event.consume();
                UI.warn("请选择办公方式", "办公方式不能为空");
                return;
            }
            boolean hasRequired = skills.stream()
                    .anyMatch(s -> s.importance() == RequirementType.REQUIRED);
            if (!hasRequired) {
                event.consume();
                UI.warn("缺少必需技能",
                        "发布前需至少添加 1 个必需(REQUIRED)技能(BIZ-002);"
                                + "请先在技能要求中添加。");
            }
        });

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        Integer salaryMin = parseIntOrNull(salaryMinField.getText());
        Integer salaryMax = parseIntOrNull(salaryMaxField.getText());
        Integer yearMin = parseIntOrNull(yearMinField.getText());
        Integer yearMax = parseIntOrNull(yearMaxField.getText());
        Job saved = new Job(edit ? existing.id() : 0, trimmed(titleField),
                categoryBox.getValue().id(), trimmed(companyField),
                trimmed(cityField), salaryMin, salaryMax,
                educationBox.getValue(), yearMin, yearMax,
                trimOrNull(descArea), trimOrNull(respArea),
                employmentBox.getValue(), workModeBox.getValue(),
                JobStatus.DRAFT, null, null);
        List<JobSkill> skillList = new ArrayList<>(skills);
        List<JobMajor> majorList = new ArrayList<>(majors);
        Session session = sessions.session();
        long jobId = edit ? existing.id() : 0L;
        boolean editing = edit;
        UI.db(() -> {
            if (editing) {
                ctx.jobService().updateJob(session, jobId, saved,
                        skillList, majorList);
            } else {
                ctx.jobService().createJob(session, saved, skillList, majorList);
            }
            return true;
        }, ok2 -> {
            UI.info("已保存", "岗位「" + saved.title() + "」已保存为草稿。");
            refresh();
        }, e -> UI.error("保存失败", e));
    }

    // ------------------------------------------------------------ 技能/专业要求子对话框

    private void showSkillDialog(ObservableList<JobSkill> current) {
        List<Skill> choices = new ArrayList<>(skillChoices);
        for (JobSkill js : current) {
            choices.removeIf(skill -> skill.id() == js.skillId());
        }
        if (choices.isEmpty()) {
            UI.info("没有可选技能",
                    "技能字典中没有可新增的技能(或已全部加入要求列表);"
                            + "可在「技能与专业管理」页先维护技能字典。");
            return;
        }

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("添加技能要求");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.setPrefWidth(420);
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText("添加");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        ComboBox<Skill> skillBox = new ComboBox<>();
        skillBox.setMaxWidth(Double.MAX_VALUE);
        skillBox.getItems().addAll(choices);
        skillBox.setConverter(converter(Skill::name, "请选择技能"));
        skillBox.getSelectionModel().selectFirst();

        ComboBox<RequirementType> importanceBox = new ComboBox<>();
        importanceBox.setMaxWidth(Double.MAX_VALUE);
        importanceBox.getItems().addAll(RequirementType.values());
        importanceBox.setConverter(converter(RequirementType::label, "请选择要求"));
        importanceBox.getSelectionModel().select(RequirementType.REQUIRED);

        ComboBox<Integer> levelBox = new ComboBox<>();
        levelBox.setMaxWidth(Double.MAX_VALUE);
        levelBox.getItems().addAll(1, 2, 3, 4, 5);
        levelBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Integer level) {
                return level == null ? "" : level + " 级";
            }

            @Override
            public Integer fromString(String string) {
                return null;
            }
        });
        levelBox.getSelectionModel().select(3);

        ComboBox<String> weightBox = new ComboBox<>();
        weightBox.setMaxWidth(Double.MAX_VALUE);
        weightBox.getItems().addAll("1.0", "1.5", "2.0", "2.5", "3.0");
        weightBox.getSelectionModel().select("2.0");

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.add(caption("技能"), 0, 0);
        form.add(skillBox, 1, 0);
        form.add(caption("要求类型"), 0, 1);
        form.add(importanceBox, 1, 1);
        form.add(caption("最低等级"), 0, 2);
        form.add(levelBox, 1, 2);
        form.add(caption("权重(1.0-3.0)"), 0, 3);
        form.add(weightBox, 1, 3);
        pane.setContent(form);

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            if (skillBox.getValue() == null) {
                event.consume();
                UI.warn("请选择技能", "技能不能为空");
            }
        });

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        Skill skill = skillBox.getValue();
        RequirementType importance = importanceBox.getValue();
        int minLevel = levelBox.getValue();
        BigDecimal weight = new BigDecimal(weightBox.getValue());
        current.add(new JobSkill(0, skill.id(), skill.name(), importance,
                minLevel, weight));
    }

    private void showMajorDialog(ObservableList<JobMajor> current) {
        List<Major> choices = new ArrayList<>(majorChoices);
        for (JobMajor jm : current) {
            choices.removeIf(major -> major.id() == jm.majorId());
        }
        if (choices.isEmpty()) {
            UI.info("没有可选专业",
                    "专业字典中没有可新增的专业(或已全部加入要求列表);"
                            + "可在「技能与专业管理」页先维护专业字典。");
            return;
        }

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("添加专业要求");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.setPrefWidth(420);
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText("添加");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        ComboBox<Major> majorBox = new ComboBox<>();
        majorBox.setMaxWidth(Double.MAX_VALUE);
        majorBox.getItems().addAll(choices);
        majorBox.setConverter(converter(Major::name, "请选择专业"));
        majorBox.getSelectionModel().selectFirst();

        ComboBox<RequirementType> reqBox = new ComboBox<>();
        reqBox.setMaxWidth(Double.MAX_VALUE);
        reqBox.getItems().addAll(RequirementType.values());
        reqBox.setConverter(converter(RequirementType::label, "请选择要求"));
        reqBox.getSelectionModel().select(RequirementType.PREFERRED);

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.add(caption("专业"), 0, 0);
        form.add(majorBox, 1, 0);
        form.add(caption("要求类型"), 0, 1);
        form.add(reqBox, 1, 1);
        pane.setContent(form);

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            if (majorBox.getValue() == null) {
                event.consume();
                UI.warn("请选择专业", "专业不能为空");
            }
        });

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        Major major = majorBox.getValue();
        RequirementType req = reqBox.getValue();
        current.add(new JobMajor(0, major.id(), major.name(), major.category(), req));
    }

    // ------------------------------------------------------------ 助手

    private String salaryText(JobSummary summary) {
        Integer min = summary.salaryMin();
        Integer max = summary.salaryMax();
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

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("form-label");
        return label;
    }

    private static String trimmed(TextField field) {
        String text = field.getText();
        return text == null ? "" : text.trim();
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    private static Integer parseIntOrNull(String text) {
        if (!hasText(text)) {
            return null;
        }
        try {
            return Integer.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trimOrNull(TextArea area) {
        String text = area.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static <T> StringConverter<T> converter(Function<T, String> label,
                                                    String nullText) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? nullText : label.apply(value);
            }

            @Override
            public T fromString(String string) {
                return null;
            }
        };
    }

    private record Loaded(List<JobSummary> jobs, List<Skill> skills,
                          List<Major> majors, List<JobCategory> categories) {
    }
}