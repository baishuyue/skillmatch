package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/**
 * 审计日志条目:岗位发布/归档/删除、账号启用/停用、
 * 管理员代维护档案、老师/管理员代生成推荐、AI 辅助(AI_ASSIST)。
 */
public record AuditLog(long id, Long userId, String action, String entityType, Long entityId,
                       String detailJson, LocalDateTime createdAt) {
}