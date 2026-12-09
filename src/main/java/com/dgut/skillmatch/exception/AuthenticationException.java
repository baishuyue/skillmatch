package com.dgut.skillmatch.exception;

/** 认证异常:AUTH-001 账号或密码错误 / AUTH-002 账号被禁用 / AUTH-003 请先登录。 */
public class AuthenticationException extends BusinessException {
    public AuthenticationException(String errorCode, String message) {
        super(errorCode, message);
    }
}