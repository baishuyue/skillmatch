package com.dgut.skillmatch.model;

/** 学习资源类型:课程 / 图书 / 视频 / 项目实战 / 文档。 */
public enum ResourceType {
    COURSE("课程"), BOOK("图书"), VIDEO("视频"), PROJECT("项目实战"), DOC("文档");

    private final String label;

    ResourceType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static ResourceType fromDb(String value) {
        return value == null ? null : ResourceType.valueOf(value.toUpperCase(java.util.Locale.ROOT));
    }
}