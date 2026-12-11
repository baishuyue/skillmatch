# P9 A 轨（应用开发）只读评审记录与 PM 处置（2026-12-11）

> 评审对象：`main` 分支合入点 `a01a570`（合入 `feat/app` 13 个提交，对应 `e0ba564..a01a570`）。
> 评审代理：Opus 只读评审子代理（`ae46b12289544ee70`）。
> 评审结论：**有条件通过**（阻断 0 / 重要 3 / 次要 6 / 表述 2）。
> 红线核查：SQL 参数化、HTML/XSS 转义、无敏感字段泄露、`AiAdviceValidator` 未被触碰、迁移幂等一致、范围边界均通过。

## 1. 评审发现与 PM 处置总表

| 编号 | 级别 | 发现摘要 | 涉及位置 | PM 处置 | 落地位置 |
| --- | --- | --- | --- | --- | --- |
| F-01 | 重要 | D-10（竞争度口径文案）未在 A 轨实现，且 `p9-app.md` 未写明分工 | `JobDetailPage.java:292-306`、`JobCompetitionService.java:148-155` | **分工归属 C 轨（UI-0）**：PM 在任务书中已将 D-10 划归 UI-0 处理；A 轨整改仅在 `p9-app.md` 写明分工并澄清 `JobCompetitionService` Javadoc | UI-0 分支 + `fix/p9-a-review` 文档 |
| F-02 | 重要 | UI 层仍残留 18 处用户可见“公司”，造成与后端校验/CSV 表头短暂不一致 | `JobListPage` / `HistoryPage` / `HomePage` / `ExperiencesPage` / `InterestPage` / `JobAdminPage` / `RecommendationPage` | **分工归属 C 轨**：UI-0 处理 `JobAdminPage`/`InterestPage`/`ExperiencesPage`，合入后置 UI 处理其余页面，最终全 UI 核查“公司”归零后重截图；`LlmService.java:66` 为内部提示词不改 | UI-0 + 后置 UI 任务 |
| F-03 | 重要 | 仓库缺少 `.gitattributes`，`run.bat`/`run.sh`/`mvnw`/`scripts/*.sh` 索引均为 LF，`git archive` 在 `core.autocrlf=true` 下给 `run.sh` 输出 CRLF，LF 版 `run.bat` 在 `cmd.exe` 下易出错 | 仓库根目录 | **立即整改**：新增 `.gitattributes`（`*.bat`/`*.cmd` 为 `eol=crlf`，`*.sh`/`mvnw` 为 `eol=lf`），并用 `git archive` 实测归档产物原始字节 | `fix/p9-a-review` |
| F-04 | 次要 | `run.bat` 为 UTF-8 但未设 `chcp 65001`，默认 CP936 控制台中文提示乱码 | `run.bat` | **立即整改**：`@echo off` 后加 `chcp 65001 >nul`，保持 UTF-8 无 BOM | `fix/p9-a-review` |
| F-05 | 次要 | `run.bat` 未校验 `JAVA_HOME`/`PATH` 中的 JDK 主版本，可能落入非 21 版本导致 Maven 英文报错 | `run.bat` | **立即整改**：增加 JDK 21 主版本校验，全不满足时输出中文提示并 `exit /b 1`，在 `cmd.exe` 沙盒实测多场景 | `fix/p9-a-review` |
| F-06 | 次要 | `AuditQueryService.listAuditLogs` 查询后写 `AUDIT_LOG_VIEW`，默认全动作下翻页边界行重复 | `AuditQueryService.java:52-63` | **立即整改**：改为查询前写入且仅 `page == 1` 记录，并补回归测试 | `fix/p9-a-review` |
| F-07 | 次要 | 岗位订阅三点：无锁查插并发重复且按钮未禁用；关键词静默丢弃；首页新岗位数跨订阅简单相加重复计数 | `JobAlertService.java`、`JobAlertDao.java`、`JobListPage.java`、`HomePage.java` | **立即整改**：事务内锁用户行串行化 + 异步禁按钮；保存时显式告知关键词不纳入订阅；首页改为按 `job_id` 去重计数并补测试 | `fix/p9-a-review` |
| F-08 | 次要 | `JobListPage`/`HistoryPage`/`ResumeExportPage` 在 FX 线程同步写盘；且全部导出在写盘成功前就写导出审计 | 上述三页 + `AuditAdminPage.java`、`FileSaver.java` | **立即整改**：选文件后写盘移至 `UI.db` 后台线程，全部导出改为写盘成功后再记审计 | `fix/p9-a-review` |
| F-09 | 次要 | `CsvExporter.guardInjection` 仅查首字符，未防护前导空格/全角空格/控制空白变体 | `CsvExporter.java:68-78` | **立即整改**：原始前导 `\t \r \n` 直接转义；跳过前导空白（含 U+3000）后遇 `= + - @` 同样加单引号并补测试 | `fix/p9-a-review` |
| F-10 | 表述 | `p9-app.md` 与实际不符：审计导出提示缺命中总数；提交数 12 vs 13；测试名不符 | `AuditAdminPage.java`、`docs/pipeline/p9-app.md` | **立即整改**：`AuditAdminPage` 导出完成提示补命中总数；修正 `p9-app.md` 全部表述 | `fix/p9-a-review` |
| F-11 | 表述 | `RunScriptsTest` 对 `exit /b 1` 断言过弱；`ResumeExportService.displayName` 回退 `studentNo` 不可达且重复 Javadoc | `RunScriptsTest.java`、`ResumeExportService.java` | **立即整改**：加强脚本与 `.gitattributes` 断言；回退改为 `"未命名"` 并删除重复 Javadoc | `fix/p9-a-review` |

## 2. 评审时 AC 状态快照

- **已满足**：AC-A01、AC-A02、AC-A04、AC-A05、AC-A07、AC-A08、AC-A09、AC-A10
- **部分满足（待本轮整改/UI 合入后闭合）**：AC-A03（`run.bat` 版本校验与编码）、AC-A11（UI 层剩余“公司”文案）
- **待 UI 轨闭合**：AC-A06（D-10 竞争度展示口径，由 UI-0 负责）

## 3. 闭环跟踪

- 整改分支：`fix/p9-a-review`（基点 `a01a570`，已派发应用开发部门执行）
- 待整改合入与 UI-0 / 后置 UI 合入后，由 PM 在 `docs/pipeline/p9-requirements.md` §7 统一记入最终验收结果。
