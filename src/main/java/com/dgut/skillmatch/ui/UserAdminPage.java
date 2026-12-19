package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.function.Function;

/**
 * 用户管理页(E.20,仅 ADMIN 导航可达):账号列表 + 角色/状态/关键词筛选;
 * 禁用/启用切换(服务层写审计 USER_ENABLE/USER_DISABLE);
 * 不能禁用当前登录账号(服务层校验,页面禁用按钮并提示)。
 *
 * <p>红线(2.2/2.3):列表不显示手机号与邮箱;审计日志标签不在本页
 * 展示(GAP-11);账号只停用不删除。
 *
 * <p>页面字段统一在 build() 首部赋值:Page 基类构造器调用 build() 时
 * 子类声明处初始化器尚未执行(JLS 12.5),声明处 new 会得到 null 字段。
 */
public class UserAdminPage extends Page {
    private TextField keywordField;
    private ComboBox<Role> roleBox;
    private ComboBox<UserStatus> statusBox;
    private Button searchButton;
    private Button resetButton;
    private Button toggleButton;
    private Button enterButton;
    private Label selfHint;
    private TableView<User> table;
    private long queryGeneration;
    private long selectionGeneration;
    private Session rowsOwner;
    private static final String EMPTY = "暂无账号;请调整筛选条件后重试";

    public UserAdminPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        keywordField = new TextField();
        keywordField.setPromptText("用户名 / 姓名");
        keywordField.setPrefWidth(180);
        roleBox = new ComboBox<>();
        roleBox.setPrefWidth(110);
        roleBox.getItems().add(null);
        roleBox.getItems().addAll(Role.values());
        roleBox.setConverter(converter(UserAdminPage::roleName, "全部角色"));
        roleBox.getSelectionModel().selectFirst();
        statusBox = new ComboBox<>();
        statusBox.setPrefWidth(110);
        statusBox.getItems().add(null);
        statusBox.getItems().addAll(UserStatus.values());
        statusBox.setConverter(converter(UserAdminPage::statusName, "全部状态"));
        statusBox.getSelectionModel().selectFirst();

        searchButton = new Button("查询");
        searchButton.getStyleClass().add("btn-primary");
        searchButton.setOnAction(event -> load());
        resetButton = new Button("重置");
        resetButton.getStyleClass().add("btn-ghost");
        resetButton.setOnAction(event -> {
            keywordField.clear();
            roleBox.getSelectionModel().selectFirst();
            statusBox.getSelectionModel().selectFirst();
            load();
        });

        toggleButton = new Button("禁用账号");
        toggleButton.getStyleClass().add("btn-warn");
        toggleButton.setDisable(true);
        toggleButton.setOnAction(event -> toggleUser());
        enterButton = new Button("进入学生画像");
        enterButton.getStyleClass().add("btn-ghost");
        enterButton.setDisable(true);
        enterButton.setOnAction(event -> enterProfile());

        FlowPane filterBar = new FlowPane(10, 10);
        filterBar.getStyleClass().add("toolbar");
        filterBar.getChildren().addAll(keywordField, roleBox, statusBox,
                searchButton, resetButton);
        FlowPane actionsBar = new FlowPane(10, 10);
        actionsBar.getStyleClass().add("toolbar");
        actionsBar.getChildren().addAll(toggleButton, enterButton);
        selfHint = new Label();
        selfHint.getStyleClass().add("muted");
        selfHint.setWrapText(true);
        selfHint.setVisible(false);
        selfHint.setManaged(false);

        table = new TableView<>();
        TableColumn<User, String> usernameCol =
                Tables.column("用户名", 170, User::username);
        TableColumn<User, String> realNameCol =
                Tables.column("姓名", 150, u -> UI.orDash(u.realName()));
        TableColumn<User, String> roleCol = Tables.centered(
                Tables.column("角色", 90, u -> roleName(u.role())));
        TableColumn<User, String> statusCol = Tables.centered(
                Tables.column("状态", 90, u -> statusName(u.status())));
        table.getColumns().addAll(usernameCol, realNameCol, roleCol, statusCol);
        Tables.setup(table, EMPTY);
        table.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> {
                    selectionGeneration++;
                    refreshActions(now);
                });
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                User selected = table.getSelectionModel().getSelectedItem();
                if (selected != null && selected.role() == Role.STUDENT) {
                    enterProfile();
                }
            }
        });

        Label hint = new Label("禁用后该账号无法登录(AUTH-002);启用/禁用均写入审计日志;"
                + "列表不显示手机号与邮箱;双击学生账号可进入其画像(代维护模式)。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        Card card = new Card("账号列表", filterBar, actionsBar, selfHint, table);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        getChildren().addAll(card, hint);
    }

    @Override
    public void refresh() {
        load();
    }

    private void load() {
        String role = roleBox.getValue() == null ? null : roleBox.getValue().name();
        String status = statusBox.getValue() == null ? null
                : statusBox.getValue().name();
        String keyword = trimOrNull(keywordField);
        Session session = sessions.session();
        long request = ++queryGeneration;
        discardRows();
        if (!active(session)) return;
        table.setPlaceholder(new Label("正在查询账号…"));
        UI.db(() -> ctx.userService().listUsers(session, role, status, keyword),
                users -> {
                    if (request != queryGeneration || !active(session)) return;
                    rowsOwner = session;
                    table.setPlaceholder(new Label(EMPTY));
                    table.setItems(FXCollections.observableArrayList(users));
                    refreshActions(table.getSelectionModel().getSelectedItem());
                }, e -> {
                    if (request == queryGeneration && active(session)) {
                        table.setPlaceholder(new Label("账号列表读取失败：" + UI.text(e) + " 请重新查询。"));
                    }
                });
    }

    private boolean active(Session session) {
        return session != null && session == sessions.session() && session.role() == Role.ADMIN
                && viewingOwn() && nav.isCurrent(this);
    }

    private boolean currentRow(Session session, long selection, User user) {
        return rowsOwner == session && active(session) && selection == selectionGeneration
                && user != null && user == table.getSelectionModel().getSelectedItem();
    }

    private void discardRows() {
        rowsOwner = null;
        selectionGeneration++;
        table.getSelectionModel().clearSelection();
        table.getItems().clear();
        refreshActions(null);
    }

    @Override void onLeave() {
        queryGeneration++;
        discardRows();
    }

    /** 按选中行刷新操作按钮与自禁用提示。 */
    private void refreshActions(User selected) {
        boolean has = selected != null && active(rowsOwner);
        boolean self = has && selected.id() == sessions.session().userId();
        boolean disabled = has && selected.status() == UserStatus.DISABLED;
        toggleButton.setDisable(!has || self);
        toggleButton.setText(disabled ? "启用账号" : "禁用账号");
        enterButton.setDisable(!(has && selected.role() == Role.STUDENT));
        selfHint.setVisible(self);
        selfHint.setManaged(self);
        if (self) {
            selfHint.setText("当前登录账号(自己)不能禁用;"
                    + "服务层同样会拒绝此操作。");
        }
    }

    // ------------------------------------------------------------ 禁用 / 启用

    private void toggleUser() {
        User selected = table.getSelectionModel().getSelectedItem();
        Session session = sessions.session();
        long selection = selectionGeneration;
        if (!currentRow(session, selection, selected) || selected.id() == session.userId()) return;
        long userId = selected.id();
        String username = selected.username();
        if (selected.status() == UserStatus.ACTIVE) {
            boolean confirmed = UI.confirm("禁用账号",
                    "禁用后「" + username + "」将无法登录(AUTH-002);确定禁用吗?");
            if (!confirmed || !currentRow(session, selection, selected)) {
                return;
            }
            UI.db(() -> {
                ctx.userService().setUserStatus(session, userId,
                        UserStatus.DISABLED);
                return true;
            }, ok -> {
                if (!active(session)) return;
                UI.info("已禁用", "账号「" + username + "」已禁用。");
                if (active(session)) load();
            }, e -> { if (active(session)) UI.error("禁用失败", e); });
        } else {
            UI.db(() -> {
                ctx.userService().setUserStatus(session, userId,
                        UserStatus.ACTIVE);
                return true;
            }, ok -> {
                if (!active(session)) return;
                UI.info("已启用", "账号「" + username + "」已重新启用。");
                if (active(session)) load();
            }, e -> { if (active(session)) UI.error("启用失败", e); });
        }
    }

    // ------------------------------------------------------------ 进入学生画像

    private void enterProfile() {
        User selected = table.getSelectionModel().getSelectedItem();
        Session session = sessions.session();
        long selection = selectionGeneration;
        if (!currentRow(session, selection, selected) || selected.role() != Role.STUDENT) return;
        long userId = selected.id();
        UI.db(() -> ctx.studentDao().findByUserId(userId), studentOpt -> {
            if (!currentRow(session, selection, selected)) return;
            Student student = studentOpt.orElse(null);
            if (student == null) {
                UI.warn("没有学生档案", "该账号没有对应的学生档案,无法进入画像。");
                return;
            }
            nav.openStudent(student.id(), student.studentNo(), student.name());
        }, e -> { if (currentRow(session, selection, selected)) UI.error("加载失败", e); });
    }

    // ------------------------------------------------------------ 助手

    private static String roleName(Role role) {
        if (role == null) {
            return "";
        }
        return switch (role) {
            case STUDENT -> "学生";
            case ADVISOR -> "老师";
            case ADMIN -> "管理员";
        };
    }

    private static String statusName(UserStatus status) {
        if (status == null) {
            return "";
        }
        return status == UserStatus.ACTIVE ? "正常" : "禁用";
    }

    private static String trimOrNull(TextField field) {
        String text = field.getText();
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
}