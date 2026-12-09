package com.dgut.skillmatch.exception;

/**
 * SkillMatch 异常基类(D.12 错误码体系)。
 * 子类分两支:BusinessException(业务可预期,事务回滚后照常抛给 UI 展示)
 * 与 DataAccessException(系统故障,统一提示 DB-001)。
 */
public class SkillMatchException extends RuntimeException {
    private final String errorCode;

    public SkillMatchException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public SkillMatchException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}