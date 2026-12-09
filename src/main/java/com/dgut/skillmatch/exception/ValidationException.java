package com.dgut.skillmatch.exception;

/** 输入校验异常:VAL-001 请检查输入内容。 */
public class ValidationException extends BusinessException {
    public ValidationException(String message) {
        super("VAL-001", message);
    }
}