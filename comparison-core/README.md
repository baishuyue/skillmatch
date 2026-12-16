# 岗位对比计算库

给定一份学生自评和一批岗位，计算技能达成区间与排序。这个独立 Java 21 模块只依赖 `java.base`，**不负责证明用户身份或授予数据访问权**。没有启动类、HTTP 入口、数据库连接、JavaFX、Spring 或第三方运行时依赖。不要把它当作在线服务。

## 怎样使用

调用方使用具名模块 `requires com.dgut.skillmatch.comparison;`，把构建出的薄 JAR 放在模块路径上。可运行的最小消费示例见 [RankCheck](consumer/RankCheck.java)。传入 `EvidenceRanker.rank` 的必须是**同一时点完整、已获准参与计算的岗位集合**，不能只传当前页或选中的岗位。选择哪些结果对用户展示是另一道授权检查。

例如 A 和 B 都要求技能 11、12 达到 2 级，权重为 1；学生分别自评 2、1。D 只要求技能 11，E 没有技能要求。把 D、E 依次加入，岗位总数和技能出现频率变化，A/B 的分数随之由 67.1 变成 65.0、65.4。D 得 100；E 计入总量，却没有区间。公开方法返回**排序** D、A、B、E，并不保留请求顺序。未填不是不达标；恰好一半必需项未填仍有区间，超过一半则不打分。这些是合成数据的计算结果，不是录用概率或推荐效果。

JPMS 导出 `com.dgut.skillmatch.model` 和 `com.dgut.skillmatch.recommendation` 两个包，包括现有公开模型、评分类型和方法。没有开放反射包或声明服务。`SelectedMatchPreview` 及其请求、授权上下文仍为包内实现，外部模块不能直接调用。包的可见性不等于身份认证。

## 离线复核

使用完整 JDK 21（含 `lib/ct.sym`、`javac`、`jdeps`）、Maven 3.9.9、Python 3.9+。确保 Maven 与 PATH 使用同一 JDK，构建插件和测试依赖已从可信来源预取、核验。仓库根目录执行：

```sh
mvn -o -C -B -ntp -f comparison-core/pom.xml -DfailIfNoTests=true clean verify
python3 comparison-core/verify_boundary.py
```

1. Maven 直接编译模块描述符和根目录的 `JobMajor`、`JobSkill`、`RequirementType`、`Role`、`EvidenceRanker`、`SelectedMatchPreview`，没有第二份业务源。测试用类路径复用原来的 7 项评分测试和 15 项合成对比测试，另编译 5 个辅助源，不重编业务类。22 项须全部通过，不能跳过。
2. 编译器的 `includes` 限定显式输入；`-implicit:none` 不能阻止解析额外源。复核脚本另用空类路径、不指定额外源路径的 javac 仅编译上述 7 个文件，对比 25 个业务类的字节。成品只能再有模块描述符和 3 个 Maven/清单文件。打包可能补写模块元数据，单独核查描述符语义。
3. 脚本在新临时目录只放入该 JAR 和独立消费者源码，检查 `jdeps`、具名模块和加载来源，运行上面的例子，并验证正常导入包内门面会被编译器拒绝。无须桌面 JAR、测试夹具或数据库。

## 尚未接入

根项目不聚合本模块，桌面发行包仍包含原类并直连数据库。两者有同名包，不能把两个 JAR 一起放上模块路径。[server-preview](../server-preview/README.md) 仍是独立验证，未改为调用此成品。接入真实数据前还需核验身份、组织与本人授权、候选及展示许可、撤权与一致性；本模块通过不能代替这些验证。
