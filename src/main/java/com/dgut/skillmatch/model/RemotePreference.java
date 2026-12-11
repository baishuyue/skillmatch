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

    /** 岗位库筛选的办公方式 → 订阅偏好(null → ANY 无偏好;F-04 订阅共用取值)。 */
    public static RemotePreference fromWorkMode(WorkMode mode) {
        return mode == null ? ANY : valueOf(mode.name());
    }

    /** 订阅偏好 → 岗位库筛选的办公方式(ANY → null 不限)。 */
    public WorkMode toWorkMode() {
        return this == ANY ? null : WorkMode.valueOf(name());
    }
}