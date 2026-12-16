# E1 离线复核：什么时候可以谈人工试点？

这一步只回答：用同一批学生、同一份岗位，在盲评后比较 v3 和 E1 的**两份完整排序**，证据够不够交给人复核？它不验证建议的因果效果、不读取业务库、不代替人工授权核验，也不改推荐策略。仅有评分区间或分区、没有两份实际全量排序时，不能补造顺序。

当前仓库只有合成演练数据。运行以下命令检查工具；第二条正常应输出 `INSUFFICIENT_EVIDENCE`、`rankings: null`、`auto_promote: false`，退出码 2。它不是构建失败，也不是评估通过。

```sh
python3 -B -m unittest discover -s scripts/blind -v
python3 -B scripts/blind/e1_gate.py
```

## 组织者如何操作

1. 按[事前登记](e1-preregistration.md)冻结两份代码、配置和参数。获得岗位使用、展示、评审和学生授权；隔离开发集，用稳定去标识码排除重复。只取冻结后某个时刻可见的完整岗位快照，至少有一个岗位在参数冻结后新发布。不同日期或候选范围不能并批。两臂对同一快照独立运行并保留原始输入、输出摘要；不要用未点击补负例。
2. 依照下方合同准备私有输入，按[人工盲评流程](human-review.md)运行原 `blind_review.py freeze`。**发卷前**把打印的批次摘要交给独立保管人登记，不能在看到结果后重算替换。A、B 分别评全部配对；原 `compare` 仍可出描述报告和仲裁包。只有分歧时才收 C，C 只改两人不同的字段。
3. 独立复核人核验身份、时间、授权范围、撤回情况、两臂运行记录及回收票，在仓库外提供复核凭据和**另外保管的文件摘要**。如有撤权，停止使用、报告退出数并按约删除，不可删人重算。运行前重查授权与撤回。复核时间必须处于本次运行的 UTC 日期内、且不晚于运行时间；跨 UTC 午夜要重新核查并签发凭据。时间不符时不读取私有画像或回收票。
4. 在隔离电脑运行（Python 3.10+ 标准库）。变量分别来自事前登记与独立复核，不是本地对待验包现算的值。有仲裁才追加 `--C ../review/C.json`。路径、文件名和命令历史中也不放真实身份。

```sh
python3 -B scripts/blind/e1_gate.py ../review/private.json ../review/A.json ../review/B.json \
  --frozen-run "$FROZEN_RUN" --approval ../review/approval.json \
  --approval-sha256 "$APPROVAL_SHA256"
```

只在标准输出写汇总 JSON，不输出路径、个人编号、理由、模型引用或原始投票。小组统计也可能识别个体，未经审核不要公开。**输入、回收票、凭据和报告均留在受控目录，不入库。** 摘要能核对文件是否一致，不能证明真人身份、真实授权、完整候选或确实运行过两个模型。若同一人可替换文件和独立摘要，校验失去意义。

## 私有数据合同

按原 [holdout 合同](human-review.md#冻结输入合同)填写 `mode=holdout`、`as_of`、`review_until`、`job_rights_ref`、`consent_ref`、`ranker_ref`、`attribution`、`jobs`、`profiles`，不得是预审模式。增加下述字段，不添加真实姓名、标签或其他透传列。所有时间戳严格为 UTC `YYYY-MM-DDTHH:MM:SSZ`；摘要为 64 位小写十六进制。结构化对象的摘要用 `blind_review.digest(value)`，即 UTF-8、键排序、非 ASCII 不转义、无多余空白的 JSON 的 SHA-256。

| 位置 | 字段与来源 |
|---|---|
| 每个岗位 | 原有 `id/title/tasks/credit`，加 `published_at` 和 `requirements_sha256`（当时完整结构化要求的摘要，含未评分岗位）。 |
| 每位学生 | 原有 `id/summary/baseline/alternative/guidance`，加 `sector`（预先选定一个：`internet`、`robotics`、`manufacturing`）与 `levels`（正整数技能 ID 的十进制字符串 → 整数 1–5；零项用 `{}`）。学生 ID 使用独立保管人生成、两集合共用的稳定伪名，如带保密密钥的 HMAC-SHA256；不得使用学号或公开无盐散列。 |
| 顶层 `e1` | `origin=human_holdout`、`parameters_frozen_at`、`snapshot_at`、`sealed_at`（两臂输出封存时间）、`baseline` 和 `alternative`。参数冻结 < 快照 ≤ 封存 ≤ 复核 ≤ 现在；快照日期必须等于 `as_of`。演练不得声明真人来源。 |
| 两臂分别记录 | `algorithm` 分别是 `v3` 和 `E1`；`artifact_sha256` 为代码与参数冻结包摘要；`snapshot_sha256` 和 `output_sha256` 来自各自运行记录，按下方规则复算。 |

- 快照摘要：`e1_gate.snapshot_digest(data)`，对象为 `{"snapshot_at": e1.snapshot_at, "jobs": 完整原序岗位数组, "profiles": {学生伪名: levels}}`，含岗位内容和要求摘要，不含盲评或名次。其余表单字段和排序由完整批次摘要绑定。
- 单臂输出摘要：`e1_gate.output_digest(data, name)`，对象为 `{学生伪名: 该臂的完整有序岗位 ID 数组}`。两臂均必须包含同一集合的每个岗位且只出现一次。
- 独立的 `approval.json` 使用以下字段。其外部摘要是**原始文件字节**的 SHA-256，不是结构化对象摘要。复核人应对照独立原始记录，不能把当前待验输入原样抄进凭据。

| 字段 | 内容 |
|---|---|
| `scope`、`reviewed_at`、`withdrawals` | `E1-human-holdout-v1`、最近人工复核时间、撤回人数（非零阻断）。 |
| `run`、`snapshot_sha256` | 事前固定的批次摘要、独立留存的输入快照摘要。 |
| `development_ids` | 同一伪名规则下完整开发集的去重非空数组，与本轮交集必须为空。 |
| `artifacts`、`ballots` | 前者按 `baseline/alternative` 映射独立冻结的制品摘要；后者按 `A/B` 及必要的 `C` 映射各回收 JSON 的结构化摘要。 |
| `verified` | 逐项人工确认且仅接受布尔真值：`job_rights`、`consent`、`deidentified`、`development_isolated`、`independent_human_reviewers`、`unseen_before_freeze`、`no_label_leakage`、`complete_visible_snapshot`、`actual_ranker_outputs`。任何一项不能证明就不签发。 |

## 读数与停止条件

- **证据不足**：日期、授权、独立摘要、输入完整性或全量保留失败即停。按[行业分组规定](decision-contract.md)，至少 200 人，已填 ≤2 项的稀疏组至少 50 人，三个行业各至少 40 人。未完成仲裁或最终任一相关性为 X，全批不报排名，不补零、不删人。初始拒评率为 A/B 的 X 票数除以两人的总票数；最终未知数与争议配对数另报。
- **完整时**：报告全体、稀疏、零技能（稀疏子集）、非稀疏和各行业表现。空组为 null。沿用原比较器：增益 2^等级−1，只有等级 2 为正例，无正增益和无正例的对应指标分别计 0 并单列人数。岗位不超过五个时，Recall@5 无法区分名次。
- **检验**：按伪名排序后，每人只贡献一个 E1−v3 的 nDCG@5 差值；用 Python `Random(20261213).choices` 按人有放回抽同样人数，10,000 次，取均值分布的 2.5% 与 97.5% 分位点（含端点线性插值）。下界必须严格大于 0，且全体与稀疏组的 Recall@5 均不得下降。未满足则 `CRITERIA_NOT_MET`，退出码 2。
- **最高仅 `MANUAL_REVIEW_ONLY`**（退出码 0）：只可讨论可撤销试点，不得接入自动发布。所有状态 `auto_promote=false`。任何合成演练都不是效果证据。
