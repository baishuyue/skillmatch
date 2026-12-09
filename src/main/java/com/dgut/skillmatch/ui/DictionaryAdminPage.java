package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.SkillCategory;
import com.dgut.skillmatch.model.SkillStatus;
import com.dgut.skillmatch.repository.SkillDao.SkillAdminRow;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * 字典管理页(E.18,仅 ADMIN 导航可达):技能 / 专业 / 岗位类别三个 Tab。
 * 技能支持新增、修改、启用停用;专业与岗位类别支持新增、修改。
 * 删除不在本期范围(GAP-06):被岗位或学生引用的技能只能停用,
 * 页面不提供任何删除按钮。
 *
 * <p>页面字段统一在 build() 首部赋值:Page 基类构造器调用 build() 时
 * 子类声明处初始化器尚未执行(JLS 12.5),声明处 new 会得到 null 字段。
 */
public class DictionaryAdminPage extends Page {
    private TableView<SkillAdminRow> skillTable;
    private Button addSkillButton;
    private Button editSkillButton;
    private Button toggleSkillButton;

    private TableView<Major> majorTable;
    private Button addMajorButton;
    private Button editMajorButton;

    private TableView<JobCategory> categoryTable;
    private Button addCategoryButton;
    private Button editCategoryButton;

    /** 技能分类选项(build() 不读取,refresh 后才用)。 */
    private List<SkillCategory> skillCategories = List.of();

    public DictionaryAdminPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        // ------------------------------------------------------------ 技能 Tab
        addSkillButton = new Button("新增技能");
        addSkillButton.getStyleClass().add("btn-primary");
        addSkillButton.setOnAction(event -> showSkillEditor(null));
        editSkillButton = new Button("修改技能");
        editSkillButton.getStyleClass().add("btn-ghost");
        editSkillButton.setDisable(true);
        editSkillButton.setOnAction(event -> {
            SkillAdminRow selected = skillTable.getSelectionModel().getSelectedItem();
            if (selected != null) {
                showSkillEditor(selected);
            }
        });
        toggleSkillButton = new Button("停用技能");
        toggleSkillButton.getStyleClass().add("btn-warn");
        toggleSkillButton.setDisable(true);
        toggleSkillButton.setOnAction(event -> toggleSkill());
        HBox skillBar = new HBox(10);
        skillBar.getStyleClass().add("toolbar");
        skillBar.getChildren().addAll(addSkillButton, editSkillButton,
                toggleSkillButton);

        skillTable = new TableView<>();
        TableColumn<SkillAdminRow, String> skillNameCol =
                Tables.column("技能名称", 170, SkillAdminRow::name);
        TableColumn<SkillAdminRow, String> skillCategoryCol =
                Tables.column("所属分类", 140, r -> UI.orDash(r.categoryName()));
        TableColumn<SkillAdminRow, String> skillDescCol =
                Tables.column("描述", 300, r -> UI.orDash(r.description()));
        TableColumn<SkillAdminRow, String> skillStatusCol = Tables.centered(
                Tables.column("状态", 90, r -> statusText(r.status())));
        skillTable.getColumns().addAll(skillNameCol, skillCategoryCol,
                skillDescCol, skillStatusCol);
        Tables.setup(skillTable, "暂无技能;点击「新增技能」维护技能字典");
        skillTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> {
                    boolean has = now != null;
                    editSkillButton.setDisable(!has);
                    toggleSkillButton.setDisable(!has);
                    toggleSkillButton.setText(has && now.status() == SkillStatus.DISABLED
                            ? "启用技能" : "停用技能");
                });
        skillTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                SkillAdminRow selected =
                        skillTable.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    showSkillEditor(selected);
                }
            }
        });

        Label skillHint = new Label("停用后技能不再出现在画像可选项;删除不在本期范围:"
                + "被岗位或学生引用的技能只能停用(GAP-06)。双击行可快速修改。");
        skillHint.getStyleClass().add("muted");
        skillHint.setWrapText(true);

        Card skillCard = new Card("技能字典", skillBar, skillTable);
        VBox skillBox = new VBox(10);
        skillBox.getChildren().addAll(skillCard, skillHint);
        VBox.setVgrow(skillCard, javafx.scene.layout.Priority.ALWAYS);
        Tab skillTab = new Tab("技能", skillBox);
        skillTab.setClosable(false);

        // ------------------------------------------------------------ 专业 Tab
        addMajorButton = new Button("新增专业");
        addMajorButton.getStyleClass().add("btn-primary");
        addMajorButton.setOnAction(event -> showMajorEditor(null));
        editMajorButton = new Button("修改专业");
        editMajorButton.getStyleClass().add("btn-ghost");
        editMajorButton.setDisable(true);
        editMajorButton.setOnAction(event -> {
            Major selected = majorTable.getSelectionModel().getSelectedItem();
            if (selected != null) {
                showMajorEditor(selected);
            }
        });
        HBox majorBar = new HBox(10);
        majorBar.getStyleClass().add("toolbar");
        majorBar.getChildren().addAll(addMajorButton, editMajorButton);

        majorTable = new TableView<>();
        TableColumn<Major, String> majorNameCol =
                Tables.column("专业名称", 200, Major::name);
        TableColumn<Major, String> majorCategoryCol =
                Tables.column("专业门类", 180, Major::category);
        majorTable.getColumns().addAll(majorNameCol, majorCategoryCol);
        Tables.setup(majorTable, "暂无专业;点击「新增专业」维护专业字典");
        majorTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> editMajorButton.setDisable(now == null));
        majorTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Major selected = majorTable.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    showMajorEditor(selected);
                }
            }
        });

        Label majorHint = new Label("专业用于画像与岗位的专业匹配判断;删除不在本期范围"
                + "(GAP-06)。双击行可快速修改。");
        majorHint.getStyleClass().add("muted");
        majorHint.setWrapText(true);
        Card majorCard = new Card("专业字典", majorBar, majorTable);
        VBox majorBox = new VBox(10);
        majorBox.getChildren().addAll(majorCard, majorHint);
        VBox.setVgrow(majorCard, javafx.scene.layout.Priority.ALWAYS);
        Tab majorTab = new Tab("专业", majorBox);
        majorTab.setClosable(false);

        // ------------------------------------------------------------ 岗位类别 Tab
        addCategoryButton = new Button("新增类别");
        addCategoryButton.getStyleClass().add("btn-primary");
        addCategoryButton.setOnAction(event -> showCategoryEditor(null));
        editCategoryButton = new Button("修改类别");
        editCategoryButton.getStyleClass().add("btn-ghost");
        editCategoryButton.setDisable(true);
        editCategoryButton.setOnAction(event -> {
            JobCategory selected =
                    categoryTable.getSelectionModel().getSelectedItem();
            if (selected != null) {
                showCategoryEditor(selected);
            }
        });
        HBox categoryBar = new HBox(10);
        categoryBar.getStyleClass().add("toolbar");
        categoryBar.getChildren().addAll(addCategoryButton, editCategoryButton);

        categoryTable = new TableView<>();
        TableColumn<JobCategory, String> categoryNameCol =
                Tables.column("类别名称", 200, JobCategory::name);
        TableColumn<JobCategory, String> categoryDescCol =
                Tables.column("描述", 300, c -> UI.orDash(c.description()));
        categoryTable.getColumns().addAll(categoryNameCol, categoryDescCol);
        Tables.setup(categoryTable, "暂无岗位类别;点击「新增类别」维护岗位类别字典");
        categoryTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> editCategoryButton.setDisable(now == null));
        categoryTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                JobCategory selected =
                        categoryTable.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    showCategoryEditor(selected);
                }
            }
        });

        Label categoryHint = new Label("岗位类别用于岗位管理与筛选;删除不在本期范围"
                + "(GAP-06)。双击行可快速修改。");
        categoryHint.getStyleClass().add("muted");
        categoryHint.setWrapText(true);
        Card categoryCard = new Card("岗位类别字典", categoryBar, categoryTable);
        VBox categoryBox = new VBox(10);
        categoryBox.getChildren().addAll(categoryCard, categoryHint);
        VBox.setVgrow(categoryCard, javafx.scene.layout.Priority.ALWAYS);
        Tab categoryTab = new Tab("岗位类别", categoryBox);
        categoryTab.setClosable(false);

        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(skillTab, majorTab, categoryTab);
        VBox.setVgrow(tabs, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(tabs);
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        UI.db(() -> new Loaded(
                ctx.dictionaryService().listSkillsForAdmin(session),
                ctx.dictionaryService().listMajors(),
                ctx.dictionaryService().listJobCategories(),
                ctx.dictionaryService().listSkillCategories()),
                this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        skillCategories = loaded.skillCategories();
        skillTable.setItems(FXCollections.observableArrayList(loaded.skills()));
        majorTable.setItems(FXCollections.observableArrayList(loaded.majors()));
        categoryTable.setItems(FXCollections.observableArrayList(
                loaded.categories()));
    }

    // ------------------------------------------------------------ 技能启用 / 停用

    private void toggleSkill() {
        SkillAdminRow selected = skillTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        Session session = sessions.session();
        long skillId = selected.id();
        String name = selected.name();
        if (selected.status() == SkillStatus.ACTIVE) {
            boolean confirmed = UI.confirm("停用技能",
                    "停用后「" + name + "」不再出现在学生画像可选项;"
                            + "已被岗位或学生引用的记录保持不变"
                            + "(引用技能只能停用,删除不在本期范围 GAP-06)。"
                            + "确定停用吗?");
            if (!confirmed) {
                return;
            }
            UI.db(() -> {
                ctx.dictionaryService().setSkillStatus(session, skillId,
                        SkillStatus.DISABLED);
                return true;
            }, ok -> {
                UI.info("已停用", "技能「" + name + "」已停用。");
                refresh();
            }, e -> UI.error("停用失败", e));
        } else {
            UI.db(() -> {
                ctx.dictionaryService().setSkillStatus(session, skillId,
                        SkillStatus.ACTIVE);
                return true;
            }, ok -> {
                UI.info("已启用", "技能「" + name + "」已重新启用。");
                refresh();
            }, e -> UI.error("启用失败", e));
        }
    }

    // ------------------------------------------------------------ 编辑器

    private void showSkillEditor(SkillAdminRow existing) {
        boolean edit = existing != null;
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(edit ? "修改技能" : "新增技能");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.setPrefWidth(420);
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText(edit ? "保存" : "添加");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        TextField nameField = new TextField();
        nameField.setPromptText("技能名称(1-50 字)");
        ComboBox<SkillCategory> categoryBox = new ComboBox<>();
        categoryBox.setMaxWidth(Double.MAX_VALUE);
        categoryBox.getItems().add(null);
        categoryBox.getItems().addAll(skillCategories);
        categoryBox.setConverter(converter(SkillCategory::name, "暂不设置分类"));
        categoryBox.getSelectionModel().selectFirst();
        TextArea descArea = new TextArea();
        descArea.setWrapText(true);
        descArea.setPrefRowCount(3);
        descArea.setPromptText("技能描述(200 字内,可留空)");

        if (edit) {
            nameField.setText(existing.name());
            categoryBox.getSelectionModel().select(skillCategories.stream()
                    .filter(c -> c.name().equals(existing.categoryName()))
                    .findFirst().orElse(null));
            descArea.setText(existing.description() == null ? ""
                    : existing.description());
        }

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            String name = nameField.getText() == null ? ""
                    : nameField.getText().trim();
            if (name.isEmpty()) {
                event.consume();
                UI.warn("请填写技能名称", "技能名称不能为空(1-50 字)");
            }
        });

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.add(caption("技能名称"), 0, 0);
        form.add(nameField, 1, 0);
        form.add(caption("技能分类"), 0, 1);
        form.add(categoryBox, 1, 1);
        form.add(caption("技能描述"), 0, 2);
        form.add(descArea, 1, 2);
        pane.setContent(form);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        String name = nameField.getText().trim();
        Long categoryId = categoryBox.getValue() == null ? null
                : categoryBox.getValue().id();
        String description = trimOrNull(descArea);
        Session session = sessions.session();
        long id = edit ? existing.id() : 0L;
        boolean editing = edit;
        UI.db(() -> {
            if (editing) {
                ctx.dictionaryService().updateSkill(session, id, name,
                        categoryId, description);
            } else {
                ctx.dictionaryService().createSkill(session, name,
                        categoryId, description);
            }
            return true;
        }, ok2 -> {
            UI.info("已保存", "技能「" + name + "」已保存。");
            refresh();
        }, e -> UI.error("保存失败", e));
    }

    private void showMajorEditor(Major existing) {
        boolean edit = existing != null;
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(edit ? "修改专业" : "新增专业");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.setPrefWidth(420);
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText(edit ? "保存" : "添加");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        TextField nameField = new TextField();
        nameField.setPromptText("专业名称(1-50 字)");
        TextField categoryField = new TextField();
        categoryField.setPromptText("专业门类(如:工学;1-30 字)");
        if (edit) {
            nameField.setText(existing.name());
            categoryField.setText(existing.category());
        }

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            String name = nameField.getText() == null ? ""
                    : nameField.getText().trim();
            String category = categoryField.getText() == null ? ""
                    : categoryField.getText().trim();
            if (name.isEmpty()) {
                event.consume();
                UI.warn("请填写专业名称", "专业名称不能为空(1-50 字)");
                return;
            }
            if (category.isEmpty()) {
                event.consume();
                UI.warn("请填写专业门类", "专业门类不能为空(1-30 字)");
            }
        });

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.add(caption("专业名称"), 0, 0);
        form.add(nameField, 1, 0);
        form.add(caption("专业门类"), 0, 1);
        form.add(categoryField, 1, 1);
        pane.setContent(form);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        String name = nameField.getText().trim();
        String category = categoryField.getText().trim();
        Session session = sessions.session();
        long id = edit ? existing.id() : 0L;
        boolean editing = edit;
        UI.db(() -> {
            if (editing) {
                ctx.dictionaryService().updateMajor(session, id, name, category);
            } else {
                ctx.dictionaryService().createMajor(session, name, category);
            }
            return true;
        }, ok2 -> {
            UI.info("已保存", "专业「" + name + "」已保存。");
            refresh();
        }, e -> UI.error("保存失败", e));
    }

    private void showCategoryEditor(JobCategory existing) {
        boolean edit = existing != null;
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(edit ? "修改岗位类别" : "新增岗位类别");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.setPrefWidth(420);
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText(edit ? "保存" : "添加");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        TextField nameField = new TextField();
        nameField.setPromptText("岗位类别名称(1-50 字)");
        TextArea descArea = new TextArea();
        descArea.setWrapText(true);
        descArea.setPrefRowCount(3);
        descArea.setPromptText("类别描述(200 字内,可留空)");
        if (edit) {
            nameField.setText(existing.name());
            descArea.setText(existing.description() == null ? ""
                    : existing.description());
        }

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            String name = nameField.getText() == null ? ""
                    : nameField.getText().trim();
            if (name.isEmpty()) {
                event.consume();
                UI.warn("请填写类别名称", "岗位类别名称不能为空(1-50 字)");
            }
        });

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.add(caption("类别名称"), 0, 0);
        form.add(nameField, 1, 0);
        form.add(caption("类别描述"), 0, 1);
        form.add(descArea, 1, 1);
        pane.setContent(form);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        String name = nameField.getText().trim();
        String description = trimOrNull(descArea);
        Session session = sessions.session();
        long id = edit ? existing.id() : 0L;
        boolean editing = edit;
        UI.db(() -> {
            if (editing) {
                ctx.dictionaryService().updateJobCategory(session, id, name,
                        description);
            } else {
                ctx.dictionaryService().createJobCategory(session, name,
                        description);
            }
            return true;
        }, ok2 -> {
            UI.info("已保存", "岗位类别「" + name + "」已保存。");
            refresh();
        }, e -> UI.error("保存失败", e));
    }

    // ------------------------------------------------------------ 助手

    private static String statusText(SkillStatus status) {
        return status == SkillStatus.ACTIVE ? "启用" : "停用";
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("form-label");
        return label;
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

    private record Loaded(List<SkillAdminRow> skills, List<Major> majors,
                          List<JobCategory> categories,
                          List<SkillCategory> skillCategories) {
    }
}