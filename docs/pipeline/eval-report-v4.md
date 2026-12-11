# v4.0 默认版本闸门评估报告

> 预注册口径:docs/pipeline/p9-requirements.md §5。
> **数据诚实声明**:训练/留出评估使用**合成数据**(课程级模拟,非真实招聘数据);G1 使用 EV-02 的 30 组人工标注样本。结论不外推为真实招聘效果。
> 生成日期:2026-12-11

## 1. 模型与训练(G3)

- 特征:35 维,featureVersion 4.0
- 训练/验证/测试对:9600 / 1200 / 1200
- 验证集 pairwise accuracy:0.8967
- 测试集 pairwise accuracy:0.8550;AUC:0.9581;ECE:0.0984
- 测试集 P@3:0.5333;MRR:0.5952;nDCG@5:0.8301
- G3 门槛:pairwise ≥0.75 且 AUC ≥0.80 → **PASS**

## 2. G1:EV-02 标注集(v2.0 vs v4.0)

| 方法 | P@3 | MRR | nDCG@5 |
| --- | ---: | ---: | ---: |
| v2.0 | 0.6667 | 1.0000 | 1.0000 |
| v3.0(预注册规则要求的对照) | 0.6667 | 1.0000 | 1.0000 |
| v4.0 | 0.6667 | 1.0000 | 0.9852 |

标注样本:30 组(5 名学生 × 6 岗位)。
G1 门槛:三项均不低于 v2.0 → **FAIL**

## 3. G2:四名演示学生 Top-1

| 学生 | v2.0 Top-1 | v4.0 Top-1 | 期望 |
| --- | --- | --- | --- |
| student01 | J1 | J1 | J1 |
| student02 | J3 | J3 | J3 |
| student03 | J1 | J1 | J1 |
| student04 | J4 | J4 | J4 |

G2 门槛:v4 Top-1 与期望一致 → **PASS**

## 4. 闸门结论(预注册,未改阈值)

v4 逐项:G1 FAIL;G2 PASS;G3 PASS。
v3 自身验收(EV-02 三项不低于 v2;四演示生 Top-1 不变;种子库不触发回退):**PASS**。

结论:v4 未全部通过、v3 自身验收通过 → **默认版本改为 3.0**,v4.0 保持可切换的实验性增强。

无论落在哪一档,2.0/2.1/3.0/4.0 均保持可切换。

## 5. 复现

```bash
SKILLMATCH_TEST_DB=skillmatch_test_alg mvn -B test -Dtest=V4GateEvaluationTest
java -cp target/classes com.dgut.skillmatch.ltr.ModelTrainer
```
