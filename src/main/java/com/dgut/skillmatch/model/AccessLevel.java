package com.dgut.skillmatch.model;

/**
 * 对学生数据的数据级权限(AUTH-005,第 2 章 2.4):
 * READ 查看画像 / GENERATE 生成推荐与 AI 辅导 / EDIT 代维护档案。
 */
public enum AccessLevel {
    READ, GENERATE, EDIT
}