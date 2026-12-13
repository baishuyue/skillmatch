package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.SkillProficiency;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService.ProfileView;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import com.dgut.skillmatch.ui.component.AdaptiveGrid;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 技能画像页(E.5):技能表格 + 雷达图 + 维护。
 * 学生本人可增删改;管理员代维护(服务层写审计);
 * 老师工作区只读(隐藏工具栏)。
 */
public class SkillsPage extends Page {
    private final TableView<SkillProficiency> table = new TableView<>();
    private final VBox chartBox = new VBox();
    private final HBox toolbar = new HBox(10);
    private final Button addButton = new Button("添加技能");
    private final Button editButton = new Button("修改等级");
    private final Button removeButton = new Button("移除");

    private List<SkillProficiency> current = List.of();
    private List<Skill> activeSkills = List.of();

    public SkillsPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        addButton.getStyleClass().add("btn-primary");
        editButton.getStyleClass().add("btn-ghost");
        removeButton.getStyleClass().add("btn-danger");
        editButton.setDisable(true);
        removeButton.setDisable(true);
        toolbar.getStyleClass().add("toolbar");
        toolbar.getChildren().addAll(addButton, editButton, removeButton);

        addButton.setOnAction(event -> showEditor(null));
        editButton.setOnAction(event -> {
            if (editable()) {
                showEditor(table.getSelectionModel().getSelectedItem());
            }
        });
        removeButton.setOnAction(event -> remove());
        table.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> {
                    boolean has = now != null;
                    editButton.setDisable(!has);
                    removeButton.setDisable(!has);
                });
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2 && editable()) {
                SkillProficiency selected = table.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    showEditor(selected);
                }
            }
        });

        TableColumn<SkillProficiency, String> nameCol =
                Tables.column("技能名称", 150, SkillProficiency::skillName);
        TableColumn<SkillProficiency, String> categoryCol =
                Tables.column("分类", 110, SkillProficiency::categoryName);
        TableColumn<SkillProficiency, Integer> levelCol =
                Tables.centered(Tables.column("等级(1-5)", 90, SkillProficiency::level));
        TableColumn<SkillProficiency, String> evidenceCol =
                Tables.column("佐证材料", 300, SkillProficiency::evidence);
        table.getColumns().addAll(nameCol, categoryCol, levelCol, evidenceCol);
        Tables.setup(table, "暂无技能,点击「添加技能」开始构建你的能力画像");

        Label chartHint = new Label("雷达图展示各技能等级(1-5 级,数值越大越熟练)。");
        chartHint.getStyleClass().add("muted");

        Card tableCard = new Card("技能列表", toolbar, table);
        Card chartCard = new Card("技能雷达图", chartBox, chartHint);
        chartBox.setAlignment(javafx.geometry.Pos.CENTER);
        chartHint.setWrapText(true);
        AdaptiveGrid content = new AdaptiveGrid(516, tableCard, chartCard);
        getChildren().add(content);
    }

    @Override
    public void refresh() {
        UI.db(() -> {
            long id = nav.workingStudentId();
            ProfileView view = ctx.studentService().getProfileView(sessions.session(), id);
            return new Loaded(view.skills(), ctx.studentService().listActiveSkills());
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        this.current = loaded.skills();
        this.activeSkills = loaded.active();
        table.setItems(FXCollections.observableArrayList(current));

        boolean edit = editable();
        toolbar.setVisible(edit);
        toolbar.setManaged(edit);
        editButton.setDisable(true);
        removeButton.setDisable(true);

        List<String> labels = current.stream()
                .map(SkillProficiency::skillName).toList();
        List<Double> values = current.stream()
                .map(skill -> (double) skill.level()).toList();
        chartBox.getChildren().setAll(new RadarChart(300, labels, values));
    }

    /** 技能维护:学生本人或管理员代维护;老师工作区只读。 */
    private boolean editable() {
        return sessions.role() != Role.ADVISOR;
    }

    // ------------------------------------------------------------ 添加 / 修改

    private void showEditor(SkillProficiency existing) {
        boolean edit = existing != null;
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(edit ? "修改技能等级" : "添加技能");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText(edit ? "保存" : "添加");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        ComboBox<Skill> skillBox = new ComboBox<>();
        skillBox.setMaxWidth(Double.MAX_VALUE);
        skillBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Skill skill) {
                return skill == null ? "" : skill.name();
            }

            @Override
            public Skill fromString(String string) {
                return null;
            }
        });
        List<Skill> choices = new ArrayList<>(activeSkills);
        Skill currentSkill = null;
        if (edit) {
            currentSkill = choices.stream()
                    .filter(s -> s.id() == existing.skillId())
                    .findFirst().orElseGet(() ->
                            new Skill(existing.skillId(), existing.skillName(),
                                    null, null, null));
            if (choices.stream().noneMatch(s -> s.id() == existing.skillId())) {
                choices.add(currentSkill);
            }
        } else {
            Set<Long> possessed = new HashSet<>();
            current.forEach(skill -> possessed.add(skill.skillId()));
            choices.removeIf(skill -> possessed.contains(skill.id()));
        }
        skillBox.setItems(FXCollections.observableArrayList(choices));
        skillBox.getSelectionModel().select(currentSkill);
        if (edit) {
            skillBox.setDisable(true);
        }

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
        if (edit) {
            levelBox.getSelectionModel().select(existing.level());
        } else {
            levelBox.getSelectionModel().selectFirst();
        }

        TextArea evidenceArea = new TextArea();
        evidenceArea.setWrapText(true);
        evidenceArea.setPrefRowCount(3);
        evidenceArea.setPromptText(
                "课程成绩/项目/证书等佐证;不要填写手机号、邮箱等联系方式");
        if (edit && existing.evidence() != null) {
            evidenceArea.setText(existing.evidence());
        }

        Label privacyHint = new Label("等级 1-5 由低到高;佐证最多 200 字。");
        privacyHint.getStyleClass().add("muted");

        Label skillLabel = new Label("技能");
        skillLabel.getStyleClass().add("form-label");
        Label levelLabel = new Label("等级");
        levelLabel.getStyleClass().add("form-label");
        Label evidenceLabel = new Label("佐证材料");
        evidenceLabel.getStyleClass().add("form-label");
        VBox evidenceBox = new VBox(6, evidenceLabel, evidenceArea, privacyHint);

        VBox form = new VBox(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.getChildren().addAll(skillLabel, skillBox, levelLabel, levelBox,
                evidenceBox);

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            if (!edit && skillBox.getValue() == null) {
                event.consume();
                UI.warn("请选择技能", "请先选择要添加的技能");
            } else if (levelBox.getValue() == null) {
                event.consume();
                UI.warn("请选择等级", "技能等级不能为空");
            }
        });
        pane.setContent(form);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        long skillId = edit ? existing.skillId() : skillBox.getValue().id();
        int level = levelBox.getValue();
        String raw = evidenceArea.getText();
        String evidence = raw == null || raw.isBlank() ? null : raw.trim();
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        UI.db(() -> {
            ctx.studentService().upsertSkill(session, studentId, skillId,
                    level, evidence);
            return true;
        }, ok2 -> refresh(), e -> UI.error("保存失败", e));
    }

    // ------------------------------------------------------------ 移除

    private void remove() {
        SkillProficiency selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        boolean confirmed = UI.confirm("移除技能",
                "确定移除「" + selected.skillName() + "」吗?移除后如需恢复请重新添加。");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        long skillId = selected.skillId();
        UI.db(() -> {
            ctx.studentService().removeSkill(session, studentId, skillId);
            return true;
        }, ok -> refresh(), e -> UI.error("移除失败", e));
    }

    private record Loaded(List<SkillProficiency> skills, List<Skill> active) {
    }
}