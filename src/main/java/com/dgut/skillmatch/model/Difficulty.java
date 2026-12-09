package com.dgut.skillmatch.model;

import java.util.Locale;

/** 学习资源难度:入门 / 进阶 / 高阶。 */
public enum Difficulty {
    BEGINNER("入门"), INTERMEDIATE("进阶"), ADVANCED("高阶");

    private final String label;

    Difficulty(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static Difficulty fromDb(String value) {
        return value == null ? null : Difficulty.valueOf(value.toUpperCase(Locale.ROOT));
    }
}