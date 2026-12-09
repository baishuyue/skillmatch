package com.dgut.skillmatch.model;

import java.util.Locale;

/** 办公方式:到岗 / 远程 / 混合。 */
public enum WorkMode {
    ONSITE("到岗"), REMOTE("远程"), HYBRID("混合");

    private final String label;

    WorkMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static WorkMode fromDb(String value) {
        return value == null ? null : WorkMode.valueOf(value.toUpperCase(Locale.ROOT));
    }
}