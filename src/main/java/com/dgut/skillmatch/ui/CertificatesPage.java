package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService.ProfileView;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * 证书荣誉页(E.8):证书列表 + 添加/删除。
 * 维护:学生本人或管理员代维护(服务层写审计);老师工作区双击只读查看。
 */
public class CertificatesPage extends Page {
    private final TableView<Certificate> table = new TableView<>();
    private final HBox toolbar = new HBox(10);
    private final Button addButton = new Button("添加证书");
    private final Button removeButton = new Button("删除");

    public CertificatesPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        addButton.getStyleClass().add("btn-primary");
        removeButton.getStyleClass().add("btn-danger");
        removeButton.setDisable(true);
        toolbar.getStyleClass().add("toolbar");
        toolbar.getChildren().addAll(addButton, removeButton);

        addButton.setOnAction(event -> showDialog());
        removeButton.setOnAction(event -> remove());
        table.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> removeButton.setDisable(now == null));
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Certificate selected = table.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    showView(selected);
                }
            }
        });

        TableColumn<Certificate, String> nameCol =
                Tables.column("证书名称", 180, Certificate::name);
        TableColumn<Certificate, String> issuerCol =
                Tables.column("颁发机构", 160, Certificate::issuer);
        TableColumn<Certificate, String> dateCol =
                Tables.column("获得日期", 120, c -> UI.date(c.obtainedDate()));
        TableColumn<Certificate, String> scoreCol =
                Tables.column("成绩", 110, c -> UI.orDash(c.score()));
        table.getColumns().addAll(nameCol, issuerCol, dateCol, scoreCol);
        Tables.setup(table, "暂无证书,点击「添加证书」记录你的荣誉");

        Card card = new Card("证书荣誉", toolbar, table);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(card);
    }

    @Override
    public void refresh() {
        UI.db(() -> ctx.studentService()
                .getProfileView(sessions.session(), nav.workingStudentId()),
                this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(ProfileView view) {
        table.setItems(FXCollections.observableArrayList(view.certificates()));
        boolean edit = editable();
        toolbar.setVisible(edit);
        toolbar.setManaged(edit);
        removeButton.setDisable(true);
    }

    /** 证书维护:学生本人或管理员代维护;老师工作区只读。 */
    private boolean editable() {
        return sessions.role() != Role.ADVISOR;
    }

    // ------------------------------------------------------------ 添加对话框

    private void showDialog() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("添加证书");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText("添加");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        TextField nameField = new TextField();
        nameField.setPromptText("证书名称(2-50 字),如:大学英语六级");
        TextField issuerField = new TextField();
        issuerField.setPromptText("颁发机构(2-50 字),如:教育部考试中心");
        TextField dateField = new TextField();
        dateField.setPromptText("如 2026-06-30");
        TextField scoreField = new TextField();
        scoreField.setPromptText("成绩/分数(选填),如 530");

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            String name = nameField.getText() == null ? "" : nameField.getText().trim();
            String issuer = issuerField.getText() == null ? ""
                    : issuerField.getText().trim();
            LocalDate obtained;
            try {
                obtained = parseDate(dateField.getText());
            } catch (DateTimeParseException e) {
                event.consume();
                UI.warn("日期格式不对", "获得日期请用 yyyy-MM-dd 格式,如 2026-06-30");
                return;
            }
            if (name.length() < 2) {
                event.consume();
                UI.warn("请填写证书名称", "证书名称至少 2 个字");
                return;
            }
            if (issuer.length() < 2) {
                event.consume();
                UI.warn("请填写颁发机构", "颁发机构至少 2 个字");
                return;
            }
            if (obtained == null) {
                event.consume();
                UI.warn("请填写获得日期", "获得日期不能为空");
            }
        });

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.add(caption("证书名称"), 0, 0);
        form.add(nameField, 1, 0);
        form.add(caption("颁发机构"), 0, 1);
        form.add(issuerField, 1, 1);
        form.add(caption("获得日期"), 0, 2);
        form.add(dateField, 1, 2);
        form.add(caption("成绩"), 0, 3);
        form.add(scoreField, 1, 3);
        pane.setContent(form);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        String name = nameField.getText().trim();
        String issuer = issuerField.getText().trim();
        LocalDate obtained = parseDate(dateField.getText());
        String score = trimOrNull(scoreField);
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        UI.db(() -> {
            ctx.studentService().addCertificate(session, studentId, name, issuer,
                    obtained, score);
            return true;
        }, ok2 -> refresh(), e -> UI.error("保存失败", e));
    }

    // ------------------------------------------------------------ 查看 / 删除

    private void showView(Certificate selected) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("查看证书");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        pane.getButtonTypes().add(ButtonType.CLOSE);
        ((Button) pane.lookupButton(ButtonType.CLOSE)).setText("关闭");

        GridPane view = new GridPane();
        view.getStyleClass().add("form-grid");
        view.setVgap(12);
        view.setHgap(12);
        view.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        view.add(caption("证书名称"), 0, 0);
        view.add(readonlyLabel(selected.name()), 1, 0);
        view.add(caption("颁发机构"), 0, 1);
        view.add(readonlyLabel(selected.issuer()), 1, 1);
        view.add(caption("获得日期"), 0, 2);
        view.add(readonlyLabel(UI.date(selected.obtainedDate())), 1, 2);
        view.add(caption("成绩"), 0, 3);
        view.add(readonlyLabel(UI.orDash(selected.score())), 1, 3);
        pane.setContent(view);
        dialog.showAndWait();
    }

    private void remove() {
        Certificate selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        boolean confirmed = UI.confirm("删除证书",
                "确定删除「" + selected.name() + "」吗?删除后不可恢复。");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        long id = selected.id();
        UI.db(() -> {
            ctx.studentService().removeCertificate(session, studentId, id);
            return true;
        }, ok -> refresh(), e -> UI.error("删除失败", e));
    }

    // ------------------------------------------------------------ 助手

    private static LocalDate parseDate(String text)
            throws DateTimeParseException {
        if (text == null || text.isBlank()) {
            return null;
        }
        return LocalDate.parse(text.trim());
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("form-label");
        return label;
    }

    private static Label readonlyLabel(String text) {
        Label label = new Label(text == null ? "—" : text);
        label.setWrapText(true);
        return label;
    }

    private static String trimOrNull(TextField field) {
        String text = field.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }
}