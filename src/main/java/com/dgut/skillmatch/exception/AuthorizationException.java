package com.dgut.skillmatch.exception;

/** 授权异常:AUTH-004 没有权限执行此操作 / AUTH-005 你没有权限查看该学生的信息。 */
public class AuthorizationException extends BusinessException {
    public AuthorizationException(String errorCode, String message) {
        super(errorCode, message);
    }
}