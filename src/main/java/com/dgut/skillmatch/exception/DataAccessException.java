package com.dgut.skillmatch.exception;

/**
 * 数据访问异常(DB-001):SQLException 的统一包装。
 * 只由 TransactionManager / DAO 抛出,UI 层统一提示「系统繁忙请稍后重试」。
 */
public class DataAccessException extends SkillMatchException {
    public DataAccessException(String message, Throwable cause) {
        super("DB-001", message, cause);
    }
}