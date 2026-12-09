package com.dgut.skillmatch.model;

/**
 * 学生档案。shareWithAdvisor 为本人可改的授权开关:
 * 1 = 辅导员可查看画像并生成推荐(AUTH-005 数据级权限的依据),0 = 不可。
 */
public record Student(long id, long userId, String studentNo, String name,
                       Long majorId, String grade, EducationLevel educationLevel,
                       Integer graduationYear, String bio, boolean shareWithAdvisor) {
}