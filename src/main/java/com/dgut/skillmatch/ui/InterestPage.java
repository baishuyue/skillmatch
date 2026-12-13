package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.InterestStatus;
import com.dgut.skillmatch.model.InterestType;
import com.dgut.skillmatch.repository.JobInterestDao;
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

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 收藏与意向页(E.22,仅 ADMIN 导航可达):管理员只读查看全量学生的
 * 岗位收藏与申请意向,支持类型 / 状态 / 关键词筛选(纯视图控件,
 * 不产生任何数据操作)。AC-24:本页无任何操作按钮。
 *
 * <p>时间列显示 createdAt(GAP-09:无 updatedAt)。AdminInterestItem 不含
 * jobId 与备注字段 → 不提供跳转岗位详情(冻结层缺口,交付报告已登记)。
 *
 * <p>页面字段统一在 build() 首部赋值:Page 基类构造器调用 build() 时
 * 子类声明处初始化器尚未执行(JLS 12.5),声明处 new 会得到 null 字段。
 */
public class InterestPage extends Page {
    private TextField keywordField;
    private ComboBox<InterestType> typeBox;
    private ComboBox<InterestStatus> statusBox;
    private Button searchButton;
    private Button resetButton;
    private TableView<JobInterestDao.AdminInterestItem> table;

    /** 全量数据缓存(声明处初始化安全:仅 refresh 回调后才被读取)。 */
    private List<JobInterestDao.AdminInterestItem> all = List.of();

    public InterestPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        keywordField = new TextField();
        keywordField.setPromptText("学生姓名 / 学号 / 岗位 / 用人单位");
        keywordField.setPrefWidth(210);
        typeBox = new ComboBox<>();
        typeBox.setPrefWidth(110);
        typeBox.getItems().add(null);
        typeBox.getItems().addAll(InterestType.values());
        typeBox.setConverter(converter(InterestType::label, "全部类型"));
        typeBox.getSelectionModel().selectFirst();
        statusBox = new ComboBox<>();
        statusBox.setPrefWidth(110);
        statusBox.getItems().add(null);
        statusBox.getItems().addAll(InterestStatus.values());
        statusBox.setConverter(converter(InterestStatus::label, "全部状态"));
        statusBox.getSelectionModel().selectFirst();

        searchButton = new Button("筛选");
        searchButton.getStyleClass().add("btn-primary");
        searchButton.setOnAction(event -> applyFilter());
        resetButton = new Button("重置");
        resetButton.getStyleClass().add("btn-ghost");
        resetButton.setOnAction(event -> {
            keywordField.clear();
            typeBox.getSelectionModel().selectFirst();
            statusBox.getSelectionModel().selectFirst();
            loadAll();
        });

        FlowPane filterBar = new FlowPane(10, 10);
        filterBar.getStyleClass().add("toolbar");
        filterBar.getChildren().addAll(keywordField, typeBox, statusBox,
                searchButton, resetButton);

        table = new TableView<>();
        TableColumn<JobInterestDao.AdminInterestItem, String> studentCol =
                Tables.column("学生", 170,
                        i -> i.studentName() + "(" + i.studentNo() + ")");
        TableColumn<JobInterestDao.AdminInterestItem, String> jobCol =
                Tables.column("岗位", 220,
                        JobInterestDao.AdminInterestItem::jobTitle);
        TableColumn<JobInterestDao.AdminInterestItem, String> companyCol =
                Tables.column("用人单位", 170,
                        JobInterestDao.AdminInterestItem::company);
        TableColumn<JobInterestDao.AdminInterestItem, String> cityCol =
                Tables.column("城市", 100, i -> UI.orDash(i.city()));
        TableColumn<JobInterestDao.AdminInterestItem, String> typeCol =
                Tables.centered(Tables.column("类型", 90,
                        i -> i.type().label()));
        TableColumn<JobInterestDao.AdminInterestItem, String> statusCol =
                Tables.centered(Tables.column("状态", 90,
                        i -> i.status().label()));
        TableColumn<JobInterestDao.AdminInterestItem, String> timeCol =
                Tables.column("创建时间", 150,
                        i -> UI.dateTime(i.createdAt()));
        table.getColumns().addAll(studentCol, jobCol, companyCol, cityCol,
                typeCol, statusCol, timeCol);
        Tables.setup(table, "暂无收藏与申请意向记录");

        Label hint = new Label("管理员只读视图(AC-24):本页不提供任何操作按钮;"
                + "学生收藏 / 意向的撤回与恢复由学生本人在「岗位详情」完成。"
                + "时间列为记录创建时间 createdAt(GAP-09:无 updatedAt)。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        Card card = new Card("收藏与申请意向(全部学生)", filterBar, table);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        getChildren().addAll(card, hint);
    }

    @Override
    public void refresh() {
        loadAll();
    }

    private void loadAll() {
        Session session = sessions.session();
        UI.db(() -> ctx.interestService().listAllForAdmin(session), items -> {
            all = items == null ? List.of() : items;
            applyFilter();
        }, e -> UI.error("加载失败", e));
    }

    /** 客户端过滤:全量一次拉取后本地筛选,无逐行回查(GAP-07 口径)。 */
    private void applyFilter() {
        String keyword = trimOrNull(keywordField);
        InterestType type = typeBox.getValue();
        InterestStatus status = statusBox.getValue();
        List<JobInterestDao.AdminInterestItem> filtered = new ArrayList<>();
        for (JobInterestDao.AdminInterestItem item : all) {
            if (type != null && item.type() != type) {
                continue;
            }
            if (status != null && item.status() != status) {
                continue;
            }
            if (keyword != null && !matchesKeyword(item, keyword)) {
                continue;
            }
            filtered.add(item);
        }
        table.setItems(FXCollections.observableArrayList(filtered));
    }

    // ------------------------------------------------------------ 助手

    private static boolean matchesKeyword(
            JobInterestDao.AdminInterestItem item, String keyword) {
        return containsIgnoreCase(item.studentName(), keyword)
                || containsIgnoreCase(item.studentNo(), keyword)
                || containsIgnoreCase(item.jobTitle(), keyword)
                || containsIgnoreCase(item.company(), keyword);
    }

    private static boolean containsIgnoreCase(String text, String keyword) {
        return text != null && text.toLowerCase().contains(keyword.toLowerCase());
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