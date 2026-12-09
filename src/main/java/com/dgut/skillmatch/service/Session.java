package com.dgut.skillmatch.service;

import com.dgut.skillmatch.model.Role;

/**
 * 登录会话(UI 层由 SessionManager 持有,Service 层以参数传入)。
 * null 表示未登录 → AUTH-003。
 */
public record Session(long userId, String username, Role role, String realName) {
}