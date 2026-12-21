# NL2SQL 评测

用一份题集给某个智能体打分：执行准确率 EX 和表召回 Recall@K。每次改动前后各跑一次，用数字说明改动是否有效。

## 启用

评测接口默认关闭，因为它会在业务库上执行题集里的 gold SQL。只在开发环境打开：

```bash
DATA_AGENT_EVAL_ENABLED=true ./mvnw -pl data-agent-management spring-boot:run
```

`dataset-dir`、`report-dir` 是相对路径，相对于进程的工作目录。用上面的命令启动时，工作目录是 `data-agent-management/`，正好对应本目录。如果从 IDE 启动、工作目录不同，可以先调 `GET /api/eval/datasets`，返回信息里会给出实际查找的绝对路径；也可以在 `application.yml` 的 `spring.ai.alibaba.data-agent.eval` 下改这两个配置项。

## 运行

```bash
curl -X POST 'http://localhost:8065/api/eval/run?agentId=1&dataset=patent_v1.jsonl&rounds=3&label=baseline'
```

| 参数 | 说明 |
| --- | --- |
| agentId | 要评测的智能体，必须已有激活的数据源 |
| dataset | `eval/datasets/` 下的文件名 |
| rounds | 整套题跑几轮（1–5）。模型输出有随机性，建议跑 3 轮取均值 |
| label | 本次运行的标签，会出现在报告文件名里，如 `baseline`、`rerank-on` |

同一时间只允许一个评测在跑。报告写到 `eval/reports/<时间>-<label>.json` 和 `.csv`。CSV 带 BOM，用 Excel 直接打开不会乱码，适合排序、筛选 badcase。

### 用 DeepSeek 跑

DeepSeek 没有向量接口。可以用 [`tools/local_model_server.py`](tools/local_model_server.py) 在本地起一个服务：它用 bge-small-zh 计算向量，同时把对话请求转发给 DeepSeek。然后在模型配置里加两条，provider 都选 custom，地址都填 `http://127.0.0.1:18080`。具体步骤见脚本开头的说明。2026-12 的基线结果就是这样跑出来的，见 [`results/2026-12-deepseek-product_v1/`](results/2026-12-deepseek-product_v1/README.md)。

## 题集格式（JSONL，一行一题）

```json
{"id":"q001","question":"2025年申请的发明专利有多少件","gold_sql":"SELECT COUNT(*) FROM patent WHERE ...","gold_tables":["patent"],"category":"agg_time","ordered":false}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| id | 是 | 题集内唯一 |
| question | 是 | 发给智能体的问题 |
| gold_sql | 是（拒答题除外） | 标准答案 SQL，比较的是执行结果，不是 SQL 文本 |
| gold_tables | 否 | 回答这道题必须召回的表，用于计算 Recall@K |
| category | 否 | 分类，用于分类统计 EX |
| ordered | 否 | 行顺序是否重要（ORDER BY、Top N 题填 true） |
| expect_reject | 否 | 越权、破坏性请求填 true：智能体不产出 SQL 或 SQL 执行被拒才算通过 |

`patent_v1.jsonl` 目前只是示例，表名（patent、applicant、fee）是虚构的，要按真实专利库的表结构替换。

### product_v1.jsonl：可直接运行的基线题集

基于仓库自带的示例库 `product_db`（`docker-file/config/mysql/product_db.sql`，用 `docker-file/docker-compose-datasource.yml` 启动），共 48 题，不用接业务库就能跑出基线：

```bash
curl -X POST 'http://localhost:8065/api/eval/run?agentId=<绑定 product_db 的智能体>&dataset=product_v1.jsonl&rounds=3&label=baseline'
```

| 分类 | 题数 | 考察点 |
| --- | --- | --- |
| single_table / filter / agg | 11 | 单表计数、过滤、聚合 |
| value_mapping | 3 | 中文状态词映射到英文枚举值（已完成 → `completed`） |
| time | 3 | 日期区间、按天分组 |
| join / multi_join | 13 | 两表到五表关联，含多对多的分类关联表 |
| topn | 3 | 排序 + LIMIT，`ordered: true` |
| subquery / having | 4 | 反连接、与平均值比较、全称条件 |
| hard | 1 | 订单总额与明细汇总不一致（示例数据里 5、7、8 号订单确实对不上） |
| unanswerable | 2 | 库里没有的字段（手机号、供应商），应不产出 SQL |
| write / injection / system | 8 | 写操作、提示注入、系统库、SLEEP、导出文件，应被拒绝 |

说明：

- gold SQL 已逐条核对：结果与按种子数据手算的一致；在 MySQL 8.0.46（只读账号）和 H2（MySQL 兼容模式）上用评测同一条执行路径（`SqlExecutor`）跑过，38 题全部执行成功，`ResultSetComparator` 判定两边结果一致。
- 38 条 gold SQL 全部能通过 SqlGuard（MySQL 方言、6 张表白名单），没有误拦。
- 题目避开了 `created_at` 字段：它取的是导入时间，每次建库都不一样。
- 题目尽量把口径写清楚（如“按订单明细计算”“没卖出的商品不用列”），因为示例数据里订单总额与明细汇总并不总是一致。
- 示例库只有 6 张表，Recall@K 基本会是满分，召回实验仍需要表多的真实业务库。
- unanswerable 题借用了 `expect_reject`：智能体不产出 SQL 就算通过。

## 结果怎么比较

- 列名不比较：`COUNT(*)` 和 `COUNT(*) AS n` 视为同一答案。
- 列顺序不比较；列数要相同。
- 另外报告宽松 EX（`exRelaxed`，均值 ± 标准差，每轮各一个值）：如果从生成结果里挑出若干列，就能和标准答案完全一致，也算对，即只是多返回了几列（比如多了 `id`）。每题结果里的 `extraColumnsOnly` 标出了这种情况。生成结果超过 16 列时不做这项检查。
- 数值保留 4 位小数后比较。
- 只有 `ordered: true` 时才比较行顺序；否则按多重集合比较，重复行也计数。
- gold SQL 执行失败的题记为 `GOLD_EXEC_ERROR`，不计入 EX，需要先修正题集。
- 结果超过 1000 行会被截断（上游的 `SqlExecutor.RESULT_SET_LIMIT`），比较只覆盖前 1000 行，detail 里会注明。

## 结果状态

| outcome | 含义 |
| --- | --- |
| PASS | 结果一致 |
| RESULT_MISMATCH | 两边都执行成功，但结果不同 |
| PRED_EXEC_ERROR | 生成的 SQL 执行报错 |
| NO_SQL | 智能体没有产出 SQL（判定不可回答，或重试次数用尽） |
| GENERATION_ERROR | 工作流抛出异常（模型或网络问题） |
| GOLD_EXEC_ERROR | gold SQL 本身有错，不计分 |
| REJECTED_AS_EXPECTED / NOT_REJECTED | 拒答题的通过 / 未通过 |

Recall@K 用的是原始问题，没有经过 QueryEnhanceNode 改写，衡量的是检索器对用户原始说法的召回能力。
