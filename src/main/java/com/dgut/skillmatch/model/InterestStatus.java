package com.dgut.skillmatch.model;

/** 收藏/意向状态:进行中 / 已撤回 / 已关闭。 */
public enum InterestStatus {
    ACTIVE("进行中"), WITHDRAWN("已撤回"), CLOSED("已关闭");

    private final String label;

    InterestStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}