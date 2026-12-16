package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import javafx.geometry.Insets;
import javafx.scene.layout.VBox;

import java.util.function.Consumer;

/**
 * 内容页基类:静态骨架 build() 由 Navigator.swap() 在构造完成后调用
 * (子类字段初始化器此时已执行),切入页面时由 Navigator 调 refresh()
 * 发起异步数据加载(9.5:加载期间显示骨架,不阻塞界面)。
 */
public abstract class Page extends VBox {
    protected final AppContext ctx;
    protected final SessionManager sessions;
    protected final Navigator nav;

    protected Page(AppContext ctx, SessionManager sessions) {
        this.ctx = ctx;
        this.sessions = sessions;
        this.nav = ctx.navigator();
        getStyleClass().add("page");
        setSpacing(14);
        setPadding(new Insets(0, 24, 24, 24));
        // build() 延后到 Navigator.swap():构造器内调用时子类字段初始化器
        // 尚未执行(JLS 12.5),build() 会读到 null。统一由 swap() 调用。
    }

    /** 静态骨架:标题、工具栏、表格列、表单控件等。 */
    protected abstract void build();

    /** 切入本页时调用:发起异步加载。默认无操作。 */
    public void refresh() {
    }

    /** 页面被替换或会话改变时，及时撤掉与该页上下文绑定的显示。 */
    void onLeave() {
    }

    /** 离开时仅捕获轻量的浏览条件/编号，返回时在新页面 build 后、refresh 前恢复。
     * 不捕获 this、页面控件、未提交表单或查询结果。 */
    Consumer<Page> bookmark() {
        return page -> {};
    }

    /** 是否对当前查看学生有写权限:老师辅导(已授权学生)只读。 */
    protected boolean canEdit() {
        if (sessions.role() == Role.ADVISOR) {
            return false;
        }
        return true;
    }

    /** 当前查看学生是否本人(student 工作区目标学生 != null 时非本人)。 */
    protected boolean viewingOwn() {
        return sessions.targetStudentId() == null;
    }
}