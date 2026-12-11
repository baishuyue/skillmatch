package com.dgut.skillmatch.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动脚本结构回归(D-03/D-8,final-optimization-plan §1):
 * 脚本依赖本机解释器(cmd/bourne shell),JUnit 内不做进程级执行,
 * 断言回退链关键行存在、旧的硬依赖写法不存在。
 * 行为级验证(沙箱 stub mvn/mvnw + 真实 JDK/PATH)见提交说明与
 * docs/pipeline/p9-app.md。
 */
class RunScriptsTest {

    @Test
    @DisplayName("D-03:run.bat JDK 回退链 tools\\jdk-21 → JAVA_HOME → PATH 的 java,找不到时清晰中文提示 + exit /b 1")
    void runBatJdkFallbackChain() throws IOException {
        String bat = Files.readString(Path.of("run.bat"), StandardCharsets.UTF_8);

        assertTrue(bat.contains("if exist \"%TOOLS%\\jdk-21\\bin\\java.exe\" goto jdk_tools"),
                "第一优先:便携 JDK tools\\jdk-21");
        assertTrue(bat.contains("if defined JAVA_HOME"),
                "第二优先:环境变量 JAVA_HOME(存在才尝试)");
        assertTrue(bat.contains("where java"),
                "第三优先:系统 PATH 的 java");
        assertTrue(bat.contains("回退到环境变量 JAVA_HOME 的 JDK"),
                "JAVA_HOME 回退时打印回退来源");
        assertTrue(bat.contains("回退到系统 PATH 的 java"),
                "PATH 回退时打印回退来源");

        assertTrue(bat.contains("未找到 JDK 21:依次尝试以下位置均失败"),
                "三处均无时给清晰中文提示");
        assertTrue(bat.contains("请安装 JDK 21"),
                "提示里给出安装指引");
        assertTrue(bat.contains("exit /b 1"),
                "找不到 JDK 以非零码退出");
        assertFalse(bat.contains("未找到便携 JDK"),
                "旧的「tools\\jdk-21 缺失即整体失败」提示已被回退链取代(D-03)");

        assertTrue(bat.contains("mvnw.cmd"),
                "Maven 回退链保留:tools\\maven → mvnw.cmd");
    }

    @Test
    @DisplayName("D-08:run.sh Maven 两支都经 sh 调用,存在性用 -f 判断(不要求可执行位)")
    void runShMavenViaSh() throws IOException {
        String sh = Files.readString(Path.of("run.sh"), StandardCharsets.UTF_8);

        assertTrue(sh.contains("MVN_CMD=(sh \"$TOOLS/maven/bin/mvn\")"),
                "tools/maven 分支经 sh 调用(git 模式 100644 无执行位也可运行)");
        assertTrue(sh.contains("[ -f \"$TOOLS/maven/bin/mvn\" ]"),
                "存在性判断用 -f(执行位在检出后不可靠,D-8)");
        assertFalse(sh.contains("MVN_CMD=(\"$TOOLS/maven/bin/mvn\")"),
                "不再直接 exec tools/maven/bin/mvn(无执行位时 Permission denied)");
        assertTrue(sh.contains("sh \"$PWD/mvnw\""),
                "mvnw 分支保留经 sh 调用");

        assertTrue(sh.contains("tools/jdk-21") && sh.contains("JAVA_HOME"),
                "run.sh 原有 JDK 回退链保留(D-8 只改 Maven 调用方式)");
    }
}