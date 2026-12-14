# 台湾就业通 44062：单批研究样本（独立于大陆岗位库）

勞動部勞動力發展署（2026）[台灣就業通網站職缺清單，資料集 44062](https://data.gov.tw/en/datasets/44062)。
此開放資料依[政府資料開放授權條款 Open Government Data License 第1版](https://data.gov.tw/license)進行公眾釋出，
使用者於遵守本條款各項規定之前提下，得利用之。摘取並正規化部分欄位，非政府背書。

该脚本只接受已审阅的 2026-12-14 单次快照及其元数据，校验两者的 SHA-256。
原始文件不入 Git。只在独立研究实例运行，不连接应用库，不接入推荐、发布或每日抓取。
没有招聘联系人、候选人或投递数据。源数据存在不代表雇主仍在招聘。

在有这两个私有文件、已配置本地 MySQL 登录的环境执行（不要加 `--force`）：

```bash
set -o pipefail
python3 scripts/intake/tw-research.py "$PRIVATE/tw-metadata.json" "$PRIVATE/tw-jobs.json" |
  mysql --login-path=tw-research --host=127.0.0.1 --port=33743 --batch --default-character-set=utf8mb4
```

- 写入 `skillmatch_tw_research`。按 `hire_id` 去重，`detail_url` 保留原始两个查询参数。
  `source_batch` 保存本次观察时间、原始接口地址、分次观察时间、授权及署名，关联到每条观察。
- 输入的 `reportedAt` 是 TRANDATE（来源更新日），不是发布日期；`closesAt` 为 STOP_DATE。
  两者都是亚洲台北日历日期。观察时间另记为 UTC。不估计薪资、技能、投递概率或在招状态。
- 云端 MySQL 8.4.13 实测：首轮插入 13 条，6 家雇主，13 个不同详情链接；第二轮新增 0 条。
  每次提交前均核对整批字段和元数据，不一致则 SQL 校验失败并由批处理断连回滚。
  观察时间 2026-12-14 07:06:18 UTC；更新日期 2026-11-11 至 2026-12-14，
  截止日期 2026-12-22 至 2027-03-31。全部为台北市，状态 STILL_UNVERIFIED。
