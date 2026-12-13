package com.dgut.skillmatch.model;

/** 学生自行记录的求职阶段，不代表用人单位在平台上作了答复。 */
public enum ApplicationStage {
    PREPARING("准备投递"),
    APPLIED("已投递"),
    INTERVIEW("面试中"),
    OFFER("收到录用意向"),
    ACCEPTED("已接受录用"),
    ENDED("已结束");

    private final String label;

    ApplicationStage(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean finished() {
        return this == ACCEPTED || this == ENDED;
    }
}
