package com.dgut.skillmatch.util;

import com.dgut.skillmatch.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 ValidationUtils 用例 + ST-03 边界真值表(单元,无 DB)。
 * 每个方法按 min-1 拒 / min 过 / max 过 / max+1 拒 四边界覆盖;
 * 限值以 ValidationUtils 实际实现为准(GAP-12:与设计文档数值的差异
 * 在交付报告第 6 部分登记,不视为缺陷)。
 */
class ValidationUtilsTest {

    // ------------------------------------------------------------ 用户名 3-50

    @ParameterizedTest(name = "[{index}] 合法用户名 {0} → 通过")
    @MethodSource("validUsernames")
    void usernameValidPasses(String username) {
        assertDoesNotThrow(() -> ValidationUtils.requireUsername(username));
    }

    static Stream<String> validUsernames() {
        return Stream.of("abc", "user_01", "12345", "a".repeat(50));
    }

    @ParameterizedTest(name = "[{index}] 非法用户名 {0} → 拒绝")
    @MethodSource("invalidUsernames")
    void usernameInvalidRejected(String username) {
        ValidationException ex = assertThrows(ValidationException.class,
                () -> ValidationUtils.requireUsername(username));
        assertTrue(ex.getMessage().contains("3-50"), "提示应含区间: " + ex.getMessage());
    }

    static Stream<String> invalidUsernames() {
        return Stream.of("ab", "a".repeat(51), "ab-cd", "用户名甲", null, "");
    }

    // ------------------------------------------------------------ 密码 8-64

    @ParameterizedTest(name = "[{index}] 合法密码长度 {0} 字符 → 通过")
    @MethodSource("validPasswords")
    void passwordValidPasses(String password) {
        assertDoesNotThrow(() -> ValidationUtils.requirePassword(password));
    }

    static Stream<String> validPasswords() {
        // v2.0:仅首尾空格被拒,密码中间的空格合法;
        // P8-B(GAP-17 关闭):还须至少一个英文字母 + 一个数字,64 位边界用 a1 交替保持。
        return Stream.of("abc12345", "Demo@Pass123", "a1".repeat(32), "abc 12345");
    }

    @ParameterizedTest(name = "[{index}] 非法密码 {0} → 拒绝")
    @MethodSource("invalidPasswords")
    void passwordInvalidRejected(String password) {
        ValidationException ex = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(password));
        assertTrue(ex.getMessage().contains("8-64"), "提示应含区间: " + ex.getMessage());
    }

    static Stream<String> invalidPasswords() {
        return Stream.of("1234567", "x".repeat(65), null, "");
    }

    @ParameterizedTest(name = "[{index}] v2.0 首尾空格密码 {0} → 拒绝(P0-1)")
    @MethodSource("spaceEdgePasswords")
    void passwordWithLeadingTrailingSpaceRejected(String password) {
        ValidationException ex = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(password));
        assertTrue(ex.getMessage().contains("空格"), "提示应指明空格问题: " + ex.getMessage());
    }

    static Stream<String> spaceEdgePasswords() {
        return Stream.of(" abc12345 ", " abc12345", "abc12345 ");
    }

    @ParameterizedTest(name = "[{index}] 纯数字/纯字母/纯符号密码 {0} → 拒绝(GAP-17)")
    @MethodSource("complexityMissingPasswords")
    void passwordWithoutLetterOrDigitRejected(String password) {
        ValidationException ex = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(password));
        assertTrue(ex.getMessage().contains("字母"), "提示应说明复杂度不足: " + ex.getMessage());
    }

    static Stream<String> complexityMissingPasswords() {
        // 长度全部合法(8-64),只缺字母或只缺数字:复杂度独立于长度/空格生效
        return Stream.of("12345678", "abcdefgh", "x".repeat(64),
                "1 2345 678", "密码一二三四五六");
    }

    // ------------------------------------------------------------ 学号 6-30

    @ParameterizedTest(name = "[{index}] 合法学号 {0} → 通过")
    @MethodSource("validStudentNos")
    void studentNoValidPasses(String studentNo) {
        assertDoesNotThrow(() -> ValidationUtils.requireStudentNo(studentNo));
    }

    static Stream<String> validStudentNos() {
        return Stream.of("123456", "202442330101", "9".repeat(30));
    }

    @ParameterizedTest(name = "[{index}] 非法学号 {0} → 拒绝")
    @MethodSource("invalidStudentNos")
    void studentNoInvalidRejected(String studentNo) {
        ValidationException ex = assertThrows(ValidationException.class,
                () -> ValidationUtils.requireStudentNo(studentNo));
        assertTrue(ex.getMessage().contains("6-30"), "提示应含区间: " + ex.getMessage());
    }

    static Stream<String> invalidStudentNos() {
        return Stream.of("12345", "9".repeat(31), "12345a6", "2024423 30101", null, "");
    }

    // ------------------------------------------------------------ 技能等级 1-5

    @ParameterizedTest(name = "[{index}] 技能等级 {0} → 通过")
    @ValueSource(ints = {1, 3, 5})
    void levelValidPasses(int level) {
        assertDoesNotThrow(() -> ValidationUtils.requireLevel(level));
    }

    @ParameterizedTest(name = "[{index}] 技能等级 {0} → 拒绝")
    @ValueSource(ints = {0, -1, 6, 100})
    void levelInvalidRejected(int level) {
        ValidationException ex = assertThrows(ValidationException.class,
                () -> ValidationUtils.requireLevel(level));
        assertTrue(ex.getMessage().contains("1-5"), "提示应含区间: " + ex.getMessage());
    }

    // ------------------------------------------------------------ 薪资 0-1000000 且 min<=max

    @ParameterizedTest(name = "[{index}] 薪资 {0}/{1} → 通过")
    @MethodSource("validSalaries")
    void salaryValidPasses(Integer min, Integer max) {
        assertDoesNotThrow(() -> ValidationUtils.requireSalaryRange(min, max));
    }

    static Stream<Arguments> validSalaries() {
        return Stream.of(
                Arguments.of((Integer) null, (Integer) null),
                Arguments.of(null, 100),
                Arguments.of(100, null),
                Arguments.of(0, 0),
                Arguments.of(0, 1_000_000),
                Arguments.of(1_000_000, 1_000_000),
                Arguments.of(5000, 7000));
    }

    @ParameterizedTest(name = "[{index}] 薪资 {0}/{1} → 拒绝")
    @MethodSource("invalidSalaries")
    void salaryInvalidRejected(Integer min, Integer max) {
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requireSalaryRange(min, max));
    }

    static Stream<Arguments> invalidSalaries() {
        return Stream.of(
                Arguments.of(-1, 100),
                Arguments.of(0, 1_000_001),
                Arguments.of(1_000_001, null),
                Arguments.of(-1, null),
                Arguments.of(7000, 5000));
    }

    // ------------------------------------------------------------ 毕业年份 2000-2100

    @ParameterizedTest(name = "[{index}] 毕业年份 {0} → 通过")
    @ValueSource(ints = {2000, 2028, 2100})
    void graduationYearValidPasses(Integer year) {
        assertDoesNotThrow(() -> ValidationUtils.requireGraduationYear(year));
    }

    @ParameterizedTest(name = "[{index}] 毕业年份 {0} → 拒绝")
    @ValueSource(ints = {1999, 2101, 0})
    void graduationYearInvalidRejected(Integer year) {
        ValidationException ex = assertThrows(ValidationException.class,
                () -> ValidationUtils.requireGraduationYear(year));
        assertTrue(ex.getMessage().contains("2000-2100"), "提示应含区间: " + ex.getMessage());
    }

    @Test
    @DisplayName("毕业年份 null → 容忍通过(可选字段)")
    void graduationYearNullTolerated() {
        assertDoesNotThrow(() -> ValidationUtils.requireGraduationYear(null));
    }

    // ------------------------------------------------------------ 通用长度校验

    @Test
    @DisplayName("requireLength 四边界 + trim 计长 + null 按空串")
    void requireLengthBoundaries() {
        assertDoesNotThrow(() -> ValidationUtils.requireLength("ab", "字段", 2, 50));
        assertDoesNotThrow(() -> ValidationUtils.requireLength("a".repeat(50), "字段", 2, 50));
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requireLength("a", "字段", 2, 50));
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requireLength("a".repeat(51), "字段", 2, 50));
        // trim 后计长:前后空格不计入
        assertDoesNotThrow(() -> ValidationUtils.requireLength("  ab  ", "字段", 2, 50));
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requireLength(" a ", "字段", 2, 50));
        // null 按空串:min=2 时长度 0 被拒
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requireLength(null, "字段", 2, 50));
    }

    @Test
    @DisplayName("requireRealName:trim 后 2-50")
    void realNameTruthTable() {
        assertDoesNotThrow(() -> ValidationUtils.requireRealName("张三"));
        assertDoesNotThrow(() -> ValidationUtils.requireRealName("  欧阳测试  "));
        assertDoesNotThrow(() -> ValidationUtils.requireRealName("张".repeat(50)));
        assertThrows(ValidationException.class, () -> ValidationUtils.requireRealName("张"));
        assertThrows(ValidationException.class, () -> ValidationUtils.requireRealName("  张  "));
        assertThrows(ValidationException.class, () -> ValidationUtils.requireRealName(null));
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requireRealName("张".repeat(51)));
    }

    @Test
    @DisplayName("requireMaxLength:max 边界 + null 按空串(恒过)")
    void requireMaxLengthBoundaries() {
        assertDoesNotThrow(() -> ValidationUtils.requireMaxLength(null, "字段", 200));
        assertDoesNotThrow(() -> ValidationUtils.requireMaxLength("a".repeat(200), "字段", 200));
        assertDoesNotThrow(() -> ValidationUtils.requireMaxLength("  ", "字段", 200));
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requireMaxLength("a".repeat(201), "字段", 200));
    }

    // ------------------------------------------------------------ P8-B P1-6 年级/简介上限

    @Test
    @DisplayName("P8-B P1-6:年级 <=20、个人简介 <=1000(GAP-12 对照表四边界)")
    void gradeAndBioMaxBoundaries() {
        int gradeMax = ValidationUtils.GRADE_MAX_LENGTH;
        int bioMax = ValidationUtils.BIO_MAX_LENGTH;
        // 上界通过(20 位年级 / 1000 字简介)
        assertDoesNotThrow(() -> ValidationUtils.requireMaxLength(
                "级".repeat(gradeMax), "年级", gradeMax));
        assertDoesNotThrow(() -> ValidationUtils.requireMaxLength(
                "简".repeat(bioMax), "个人简介", bioMax));
        // null 可选字段恒过
        assertDoesNotThrow(() -> ValidationUtils.requireMaxLength(null, "年级", gradeMax));
        assertDoesNotThrow(() -> ValidationUtils.requireMaxLength(null, "个人简介", bioMax));
        // 上界 +1 拒,提示指明上界数值
        ValidationException grade = assertThrows(ValidationException.class,
                () -> ValidationUtils.requireMaxLength(
                        "级".repeat(gradeMax + 1), "年级", gradeMax));
        assertTrue(grade.getMessage().contains("不能超过"),
                "年级提示应说明长度上界: " + grade.getMessage());
        ValidationException bio = assertThrows(ValidationException.class,
                () -> ValidationUtils.requireMaxLength(
                        "简".repeat(bioMax + 1), "个人简介", bioMax));
        assertTrue(bio.getMessage().contains("不能超过"),
                "简介提示应说明长度上界: " + bio.getMessage());
    }

    // ------------------------------------------------------------ LIKE 转义

    @Test
    @DisplayName("escapeLike:% _ 反斜杠全部转义,null 原样")
    void escapeLikeEscapesWildcards() {
        assertNull(ValidationUtils.escapeLike(null), "null 输入原样返回");
        assertEquals("a\\%b\\_c\\\\d", ValidationUtils.escapeLike("a%b_c\\d"),
                "% _ \\ 三个通配符都要加反斜杠");
        assertEquals("100\\%\\_", ValidationUtils.escapeLike("100%_"));
        assertEquals("普通词", ValidationUtils.escapeLike("普通词"),
                "无通配符不变");
    }

    // ------------------------------------------------------------ 排序字段白名单

    @ParameterizedTest(name = "[{index}] 白名单字段 {0} → 原样放行")
    @ValueSource(strings = {"published_at", "salary_min", "title", "city",
            "company_name", "id"})
    void sortFieldWhitelistPasses(String field) {
        assertEquals(field, ValidationUtils.safeSortField(field));
    }

    @Test
    @DisplayName("safeSortField:null → 默认 published_at;大小写/首尾空格归一;注入拒绝")
    void sortFieldDefaultAndInjection() {
        assertEquals("published_at", ValidationUtils.safeSortField(null));
        assertEquals("title", ValidationUtils.safeSortField(" TITLE "));
        ValidationException ex = assertThrows(ValidationException.class,
                () -> ValidationUtils.safeSortField("title; DROP TABLE users"));
        assertTrue(ex.getMessage().contains("排序字段"), "提示应指明排序字段: " + ex.getMessage());
        assertThrows(ValidationException.class,
                () -> ValidationUtils.safeSortField("password_hash"));
    }

    // ------------------------------------------------------------ 排序方向

    @Test
    @DisplayName("safeSortDirection:null→DESC;desc→DESC;其余一律 ASC(不拼接原文)")
    void sortDirectionTruthTable() {
        assertEquals("DESC", ValidationUtils.safeSortDirection(null));
        assertEquals("DESC", ValidationUtils.safeSortDirection("desc"));
        assertEquals("DESC", ValidationUtils.safeSortDirection("DESC"));
        assertEquals("DESC", ValidationUtils.safeSortDirection(" Desc "));
        assertEquals("ASC", ValidationUtils.safeSortDirection("asc"));
        assertEquals("ASC", ValidationUtils.safeSortDirection("ASC"));
        assertEquals("ASC", ValidationUtils.safeSortDirection("desc; DROP TABLE users"),
                "非 desc 一律 ASC,绝不让原文进 ORDER BY");
    }

    // ------------------------------------------------------------ 技术栈拆分

    @Test
    @DisplayName("splitTechStack:中英文分隔符、trim、空段过滤、null/空白 → 空数组")
    void splitTechStackMixedSeparators() {
        assertArrayEquals(new String[0], ValidationUtils.splitTechStack(null));
        assertArrayEquals(new String[0], ValidationUtils.splitTechStack("   "));
        assertArrayEquals(new String[]{"Java", "Spring", "Boot"},
                ValidationUtils.splitTechStack(" Java , Spring Boot "));
        assertArrayEquals(new String[]{"Java", "MySQL", "Redis", "Docker", "Git"},
                ValidationUtils.splitTechStack("Java，MySQL/Redis、Docker;Git"),
                "支持中英文逗号/斜杠/顿号/分号/空白");
        assertArrayEquals(new String[]{"Java", "MySQL"},
                ValidationUtils.splitTechStack(" Java ,, , MySQL "),
                "空片段应被过滤");
    }

    // ------------------------------------------------------------ ST-03 真值表汇总

    @Test
    @DisplayName("ST-03 真值表汇总(输出供交付报告第 6 部分引用,GAP-12)")
    void printTruthTable() {
        System.out.println("==== ValidationUtils 边界真值表(实际实现口径,GAP-12) ====");
        System.out.println("用户名 requireUsername: 长度 3-50,[A-Za-z0-9_];"
                + "null/空/2位/51位/非法字符拒");
        System.out.println("密码 requirePassword: 长度 8-64 + 至少一个英文字母和一个数字"
                + "(P8-B GAP-17,首尾空格拒);null/空/7位/65位按长度拒,"
                + "首尾空格拒,纯数字/纯字母/纯中文按复杂度拒");
        System.out.println("学号 requireStudentNo: 6-30 位纯数字;"
                + "null/空/5位/31位/含字母/含空格拒");
        System.out.println("技能等级 requireLevel: 整数 1-5;0/-1/6/100 拒");
        System.out.println("薪资 requireSalaryRange: 闭区间 0-1000000 且 min<=max,"
                + "null 三态容忍;-1/1000001/min>max 拒");
        System.out.println("毕业年份 requireGraduationYear: 闭区间 2000-2100,"
                + "null 容忍;1999/2101/0 拒");
        System.out.println("requireLength: trim 后 [min,max] 闭区间;null 按空串(min>0 即拒)");
        System.out.println("requireMaxLength: trim 后 <=max;null 按空串恒过");
        System.out.println("Service 层实际限值: 期望城市 20 / 工作城市 2-20 / 技能佐证 200 /"
                + " 项目描述 500 / 担任角色 30 / 技术栈 200 / 项目链接 200 / 成绩 30 /"
                + " 意向备注 200 / 岗位描述 2000 / 职责描述 2000 / 技能名 1-50 / 专业名 1-50 /"
                + " 专业门类 1-30 / 岗位类别名 1-50");
        System.out.println("P8-B(P1-6/GAP-12 同步): 年级 <=20(students.grade VARCHAR(20)) /"
                + " 个人简介 <=1000(bio 为 TEXT,应用层限 1000),注册与改档共用");
        System.out.println("GAP-12 差异: 技术设计 3933 写\"城市不超过 50 字\","
                + "实现为期望城市 20(JobService 工作城市 2-20);以实现为准,登记 GAP-12");
    }
}