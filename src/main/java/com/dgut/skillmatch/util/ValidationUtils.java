package com.dgut.skillmatch.util;

import com.dgut.skillmatch.exception.ValidationException;

import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 输入校验(D.12 VAL-001),非法时抛 ValidationException。
 * 另提供 SQL LIKE 通配符转义,配合 ESCAPE 子句防注入绕过。
 */
public final class ValidationUtils {
    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9_]{3,50}$");
    private static final Pattern PASSWORD = Pattern.compile("^.{8,64}$");
    /** 密码复杂度(P8-B P1-4):至少一个英文字母 + 至少一个数字(0-9)。 */
    private static final Pattern HAS_LETTER = Pattern.compile("[A-Za-z]");
    private static final Pattern HAS_DIGIT = Pattern.compile("[0-9]");
    private static final Pattern STUDENT_NO = Pattern.compile("^\\d{6,30}$");
    /** 年级长度上界(P8-B P1-6,对应 students.grade VARCHAR(20))。 */
    public static final int GRADE_MAX_LENGTH = 20;
    /** 个人简介长度上界(P8-B P1-6,students.bio 为 TEXT,应用层限 1000 字)。 */
    public static final int BIO_MAX_LENGTH = 1000;
    /** 岗位列表排序字段白名单(防 ORDER BY 注入,4.2 节)。 */
    public static final Set<String> JOB_SORT_FIELDS = Set.of(
            "published_at", "salary_min", "title", "city", "company_name", "id");

    private ValidationUtils() {
    }

    public static void requireUsername(String username) {
        if (username == null || !USERNAME.matcher(username).matches()) {
            throw new ValidationException("用户名须为 3-50 位字母/数字/下划线");
        }
    }

    /**
     * 密码 8-64 个字符且至少一个英文字母 + 至少一个数字(检查顺序:长度 → 首尾空格 → 复杂度)。
     * v2.0(P0-1):注册时拒绝首尾空格,注册与登录统一不 trim,
     * 杜绝"首尾带空格的密码注册成功后永远无法登录";
     * P8-B(P1-4/GAP-17 关闭):在 8-64 位长度之上增加复杂度要求,
     * 字母按英文字母(A-Z/a-z)、数字按阿拉伯数字(0-9)口径。
     */
    public static void requirePassword(String password) {
        if (password == null || !PASSWORD.matcher(password).matches()) {
            throw new ValidationException("密码长度须为 8-64 个字符");
        }
        if (password.trim().length() != password.length()) {
            throw new ValidationException("密码不能以空格开头或结尾");
        }
        if (!HAS_LETTER.matcher(password).find() || !HAS_DIGIT.matcher(password).find()) {
            throw new ValidationException("密码须同时包含字母和数字");
        }
    }

    public static void requireRealName(String name) {
        requireLength(name == null ? null : name.trim(), "姓名", 2, 50);
    }

    public static void requireStudentNo(String studentNo) {
        if (studentNo == null || !STUDENT_NO.matcher(studentNo).matches()) {
            throw new ValidationException("学号须为 6-30 位数字");
        }
    }

    public static void requireLevel(int level) {
        if (level < 1 || level > 5) {
            throw new ValidationException("技能等级须为 1-5(了解/会用/熟悉/熟练/精通)");
        }
    }

    public static void requireSalaryRange(Integer min, Integer max) {
        if (min != null && (min < 0 || min > 1_000_000)) {
            throw new ValidationException("薪资下限须在 0-1000000 之间");
        }
        if (max != null && (max < 0 || max > 1_000_000)) {
            throw new ValidationException("薪资上限须在 0-1000000 之间");
        }
        if (min != null && max != null && min > max) {
            throw new ValidationException("薪资下限不能大于上限");
        }
    }

    /** 已存记录也可能来源于旧数据；展示/统计时沿用同一薪资校验，但不阻断页面。 */
    public static boolean isValidSalaryRange(Integer min, Integer max) {
        try {
            requireSalaryRange(min, max);
            return true;
        } catch (ValidationException invalid) {
            return false;
        }
    }

    public static void requireGraduationYear(Integer year) {
        if (year != null && (year < 2000 || year > 2100)) {
            throw new ValidationException("毕业年份须在 2000-2100 之间");
        }
    }

    public static void requireLength(String value, String field, int min, int max) {
        String v = value == null ? "" : value.trim();
        if (v.length() < min || v.length() > max) {
            throw new ValidationException(field + "须为 " + min + "-" + max + " 个字符");
        }
    }

    public static void requireMaxLength(String value, String field, int max) {
        String v = value == null ? "" : value.trim();
        if (v.length() > max) {
            throw new ValidationException(field + "不能超过 " + max + " 个字符");
        }
    }

    /**
     * LIKE 通配符转义:% _ \\ 前加反斜杠;配合 SQL 里 ESCAPE '\\\\' 使用。
     * 所有用户输入的模糊搜索词必须先经过本方法。
     */
    public static String escapeLike(String keyword) {
        if (keyword == null) {
            return null;
        }
        return keyword.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    /** 校验排序字段是否在白名单内,返回安全的列名。 */
    public static String safeSortField(String sortField) {
        if (sortField == null) {
            return "published_at";
        }
        String f = sortField.trim().toLowerCase();
        if (!JOB_SORT_FIELDS.contains(f)) {
            throw new ValidationException("非法的排序字段");
        }
        return f;
    }

    /** 安全的方向子句:仅接受 asc/desc。 */
    public static String safeSortDirection(String direction) {
        if (direction == null) {
            return "DESC";
        }
        return "desc".equalsIgnoreCase(direction.trim()) ? "DESC" : "ASC";
    }

    /** 技术栈字符串按中英文分隔符拆分(用于相关性判断,附录 A)。 */
    public static String[] splitTechStack(String techStack) {
        if (techStack == null || techStack.isBlank()) {
            return new String[0];
        }
        return Arrays.stream(techStack.split("[,，/、;\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
    }
}