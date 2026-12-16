package com.dgut.skillmatch.access;

import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.Role;

/**
 * 已校验身份后的学生档案访问规则，不是登录或网络认证。
 * 角色和目标事实须由调用方从可信数据源取得，不能采信客户端声明。
 * 本规则不替代日志、投递记录等功能各自的本人限制。
 */
public final class StudentAccessPolicy {
    private StudentAccessPolicy() {}

    public record Target(boolean exists, boolean ownedByActor, boolean sharedWithAdvisor) {}

    public static boolean allows(Role role, AccessLevel level, Target target) {
        if (!target.exists()) return false;
        if (role == Role.STUDENT) return target.ownedByActor();
        if (role == Role.ADMIN) return true;
        // 保留桌面门面的非 EDIT 语义（包括旧的 null 行为），调用方应传明确级别。
        return role == Role.ADVISOR && target.sharedWithAdvisor() && level != AccessLevel.EDIT;
    }
}
