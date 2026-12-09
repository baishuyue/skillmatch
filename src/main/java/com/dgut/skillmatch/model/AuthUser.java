package com.dgut.skillmatch.model;

/**
 * 登录校验用的用户记录(带口令哈希)。
 * 只在认证链路中流转,禁止在任何界面/日志/推荐上下文中展示。
 */
public record AuthUser(long id, String username, String passwordHash, Role role,
                       String realName, UserStatus status) {
}