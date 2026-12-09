package com.dgut.skillmatch.model;

/** 学习路径状态:进行中 / 已完成 / 已归档。 */
public enum PathStatus {
    ACTIVE("进行中"), COMPLETED("已完成"), ARCHIVED("已归档");

    private final String label;

    PathStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}