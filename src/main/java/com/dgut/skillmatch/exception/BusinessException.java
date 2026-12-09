package com.dgut.skillmatch.exception;

/**
 * 业务异常(BIZ-001~006 / VAL-001 / AUTH-001~005)。
 * TransactionManager 对本类及子类只回滚、不包装,原样上抛(D.10 已修复问题)。
 */
public class BusinessException extends SkillMatchException {
    public BusinessException(String errorCode, String message) {
        super(errorCode, message);
    }
}