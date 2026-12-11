package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.Map;

/**
 * 导出审计统一入口(F-06/F-01/F-03):各页面导出 CSV/简历文件时,
 * 由本服务写一条审计(谁在何时导出了什么数据、按什么条件)。
 *
 * <p>数据本身的访问权限由前置的取数服务调用校验
 * (如推荐历史导出先走 getRunResults 的 READ 校验);
 * 本方法只做登录校验并落审计,不重复业务权限判断。
 * 审计 detail 只记筛选条件与行数,不含导出正文/敏感字段。
 */
public class ExportAuditService {
    private final AccessService access;
    private final TransactionManager tx;
    private final AuditLogDao auditLogDao;

    public ExportAuditService(AccessService access, TransactionManager tx,
                               AuditLogDao auditLogDao) {
        this.access = access;
        this.tx = tx;
        this.auditLogDao = auditLogDao;
    }

    /** 导出审计:动作名/对象类型由调用方按导出场景给出,细节只放筛选条件与行数。 */
    public void logExport(Session session, String action, String entityType,
                          Long entityId, Map<String, Object> detail) {
        access.requireLogin(session);
        tx.inTransaction(conn -> {
            auditLogDao.insert(conn, session.userId(), action, entityType, entityId,
                    JsonUtils.toJson(detail));
            return null;
        });
    }
}