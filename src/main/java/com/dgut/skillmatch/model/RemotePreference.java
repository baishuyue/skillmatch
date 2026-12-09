package com.dgut.skillmatch.model;

import java.util.Locale;

/** 学生远程偏好:到岗 / 远程 / 混合 / 无偏好。 */
public enum RemotePreference {
    ONSITE("到岗"), REMOTE("远程"), HYBRID("混合"), ANY("无偏好");

    private final String label;

    RemotePreference(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static RemotePreference fromDb(String value) {
        return value == null ? null : RemotePreference.valueOf(value.toUpperCase(Locale.ROOT));
    }
}