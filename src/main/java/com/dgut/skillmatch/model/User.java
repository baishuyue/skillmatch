package com.dgut.skillmatch.model;

/**
 * 用户(不含口令哈希 —— 哈希只存在于 AuthUser,登录校验专用,不出现在展示层)。
 */
public record User(long id, String username, Role role, String realName,
                    String phone, String email, UserStatus status) {
}