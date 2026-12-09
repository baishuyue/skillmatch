package com.dgut.skillmatch.model;

/** 收藏/意向类型:FAVORITE 收藏 / INTENTION 求职意向。 */
public enum InterestType {
    FAVORITE("收藏"), INTENTION("意向");

    private final String label;

    InterestType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}