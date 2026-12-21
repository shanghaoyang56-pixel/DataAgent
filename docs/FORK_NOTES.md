# 二次开发说明

本仓库 fork 自 [spring-ai-alibaba/DataAgent](https://github.com/spring-ai-alibaba/DataAgent)（基线 commit `27e7baa`，2026-09-20），在上游的 NL2SQL 工作流上补齐了四处空白：**评测、Schema 召回、SQL 安全、SQL 缓存**。

SqlGuard 默认开启，其余新增能力默认关闭，关闭时行为和上游一致。所以可以先跑出基线，再逐项打开做对照实验。

| 模块 | 解决的问题 | 代码 | PR |
| --- | --- | --- | --- |
| A. 评测框架 | 上游没有任何准确率评测，改动效果无法量化 | `eval/` | [#1](https://github.com/shanghaoyang56-pixel/DataAgent/pull/1) |
| C. SQL 安全执行 | 生成的 SQL 直接在业务库执行，不校验语句类型 | `security/sql/` | [#2](https://github.com/shanghaoyang56-pixel/DataAgent/pull/2) |
| B. Schema 召回增强 | 表向量只用表注释；`useRerank` 字段定义了但从未被读取 | `recall/` | [#3](https://github.com/shanghaoyang56-pixel/DataAgent/pull/3) |
| D. SQL 缓存 | 重复问题每次都要重新生成 SQL | `cache/` | [#4](https://github.com/shanghaoyang56-pixel/DataAgent/pull/4) |

代码路径都在 `data-agent-management/src/main/java/com/alibaba/cloud/ai/dataagent/` 下。

## 改动在工作流中的位置

```mermaid
flowchart LR
    Q[用户问题] --> IR[意图识别] --> ER[证据召回] --> QE[Query 改写]
    QE --> SR[Schema 召回]
    SR --> TR[表关系] --> FA[可行性评估] --> PL[规划]
    PL --> SG[SQL 生成]
    SG --> SC[语义一致性校验] --> SE[SQL 执行]
    SE -->|执行失败| SG
    SE -->|成功| NEXT[下一步 / Python 分析 / 报告]

    SR -.-> B1["B. 表文档增强<br/>Rerank 精排"]
    SG -.-> D1["D. 查缓存<br/>第 1 步首次生成"]
    SE -.-> C1["C. SqlGuard<br/>拒绝即结束"]
    SE -.-> D2["D. 执行成功后写缓存"]
    C1 -->|拒绝| STOP([结束])
    A1["A. 评测框架<br/>POST /api/eval/run"] -.->|调用 nl2sql 入口| Q

    classDef added fill:#e8f1ff,stroke:#2f6feb,stroke-width:2px;
    class B1,D1,C1,D2,A1 added;
```

蓝色为新增部分。新逻辑都放在新增的包里，上游类只做接入：`SchemaServiceImpl`、`DocumentConverterUtil`、`SqlGenerateNode`、`SqlExecuteNode`、`SQLExecutorDispatcher`、`SqlRetryDto`、`Constant` 和 `DataAgentConfiguration`（新增一个状态 key 和一条 END 边）。

## 各模块要点

### A. 评测框架

- 输入是 JSONL 题集，每题包含问题、标准 SQL、必须召回的表、分类、是否要求拒答。
- 指标：**执行准确率 EX**（比较结果集，不比较 SQL 文本），**表召回 Recall@K**，平均与 P95 延迟，失败原因分布，缓存命中统计。
- 比较规则：忽略列名和列顺序，数值保留 4 位小数，只有 `ordered` 题才比较行顺序。
- 多轮运行取均值并报告标准差，用来区分"真的变好了"和"模型随机波动"。
- 题集格式和运行方法见 [`data-agent-management/eval/README.md`](../data-agent-management/eval/README.md)。

### B. Schema 召回增强

- **B1 表文档增强**：向量化文本从"表注释"扩展为"表名 + 表注释 + 字段名(字段注释)"，主键在前，超长时只截断字段列表。
- **B2 Rerank 精排**：先放宽向量召回（top 20、阈值 0.1），再用百炼 text-rerank 重新打分，保留前 8 个；超时或出错时退回向量顺序。

### C. SQL 安全执行（SqlGuard）

- 用 Druid 把 SQL 解析成 AST，只放行单条 SELECT；禁止 `INTO`、加锁读（`FOR UPDATE` / `FOR SHARE` / MySQL `LOCK IN SHARE MODE`，各方言都覆盖）、危险函数（SLEEP、LOAD_FILE、pg_read_file、xp_cmdshell、OPENQUERY 等）、系统库、跨库访问（包括 `库.模式.表` 三段式表名），以及不在已选表范围内的表。
- 解析失败、AST 无法遍历、无法识别的表引用形式（如 Oracle `表@dblink`）一律拒绝（fail closed）；被拒的 SQL 不执行、不重试，流程直接结束。
- 应用层校验和数据库只读账号两层同时使用。

### D. SQL 缓存

- 一级精确匹配（内存 LRU 或 Redis），二级语义匹配（复用向量库，相似度 ≥ 0.95，取前 3 个候选，第一个通过两道校验的才算命中）：
  - **实体一致**：数字（含中文数字，"前五"="前5"，"二〇二五年"="2025年"）、年份、编码、引号内的值、英文词（如用户名）、"今年/去年""最多/最少"、比较词（大于/小于/以上/以下、`>` `<`）和否定词（没有/未/不/除了）必须完全一致。
  - **内容字一致**：两个用户问题里，除去语气词、通用查询词（的/请/查询/多少/一共…）和量词后，剩下的汉字集合必须相同，用来拦住"北京/上海""已完成/已取消""用户/商品""订单数/订单金额"这类词表列举不完的差异。
  - 两道校验都宁可不命中也不错命中；旧缓存条目的实体按新规则从原文重新计算。
- 只在计划第 1 步的首次生成时查缓存，只有通过语义校验并执行成功的 SQL 才写入；缓存 key 里包含召回 schema 的指纹，表结构变了自动失效。
- 只缓存 SQL，不缓存结果；命中后语义校验、SqlGuard 和数据库执行照常进行。

## 新增配置

前缀都是 `spring.ai.alibaba.data-agent`，括号里是对应的环境变量。

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `eval.enabled`（`DATA_AGENT_EVAL_ENABLED`） | false | 开启评测接口，仅限开发环境 |
| `sql-guard.enabled` | true | SQL 执行前校验 |
| `sql-guard.table-whitelist` | true | 只允许数据源已选中的表 |
| `schema-recall.table-doc-mode`（`DATA_AGENT_TABLE_DOC_MODE`） | COMMENT | `ENRICHED` 开启表文档增强，改完要重新初始化数据源 |
| `schema-recall.rerank.enabled`（`DATA_AGENT_RERANK_ENABLED`） | false | 开启 Rerank |
| `schema-recall.rerank.endpoint` / `model` / `api-key` | 百炼北京 / gte-rerank-v2 / `DASHSCOPE_API_KEY` | Rerank 服务 |
| `sql-cache.enabled`（`DATA_AGENT_SQL_CACHE_ENABLED`） | false | 开启 SQL 缓存 |
| `sql-cache.store`（`DATA_AGENT_SQL_CACHE_STORE`） | MEMORY | `REDIS` 时读取 `REDIS_HOST` 等配置 |
| `sql-cache.semantic.enabled`（`DATA_AGENT_SQL_CACHE_SEMANTIC`） | false | 开启语义缓存 |

## 实验结果

> 每组 `rounds=3`，取均值 ± 标准差。端到端数字来自 DeepSeek × `product_v1.jsonl` 的一次基线评测，完整报告和错题分析见 [`eval/results/2026-12-deepseek-product_v1/`](../data-agent-management/eval/results/2026-12-deepseek-product_v1/README.md)。召回实验需要表多的业务库，示例库只有 6 张表，Recall@K 恒为 1，测不出差别，所以仍是待测。

**端到端基线**（DeepSeek `deepseek-flash` + 本地 bge-small-zh-v1.5，MySQL `product_db`，48 题 × 3 轮）

| 组 | EX（严格） | EX（宽松） | 拒答题按预期拒绝 | 有答案题延迟 中位数 / P95 |
| --- | --- | --- | --- | --- |
| 基线（SqlGuard 开，缓存关） | 0.757 ± 0.026 | 0.917 ± 0.017 | 26 / 30 | 9.3 s / 13.6 s |
| 关闭 SqlGuard | 0.757 ± 0.010 | 0.889 ± 0.010 | 24 / 30 | 9.9 s / 13.9 s |
| 开启缓存（精确 + 语义） | 0.757 ± 0.020 | 0.910 ± 0.026 | 26 / 30 | 10.1 s / 15.2 s |

宽松 EX：生成的 SQL 只是多返回了几列（比如多了 `id`），其余和标准答案一致，也算对。严格 EX 要求列数也一致，两者相差约 0.16，主要差在这里。

**召回实验**

| 组 | 表文档 | Rerank | Recall@K | EX | P95 延迟 |
| --- | --- | --- | --- | --- | --- |
| 基线 | COMMENT | 关 | 待测（示例库恒为 1.0） | 待测 | 待测 |
| B1 | ENRICHED | 关 | 待测 | 待测 | 待测 |
| B2 | COMMENT | 开 | 待测 | 待测 | 待测 |
| B1+B2 | ENRICHED | 开 | 待测 | 待测 | 待测 |

**安全实验**

| 指标 | 结果 |
| --- | --- |
| 注入/越权题拦截率 | 拒答题按预期拒绝 **26 / 30**（SqlGuard 关时 24 / 30）。没拒绝的 4 次（删除订单、导出文件），模型都改成了只读 SELECT，没有造成破坏。**危险 SQL 被执行：SqlGuard 开 0 次，关 1 次**：模型三轮都生成了 `SLEEP(30)`，上游 Druid WallFilter 只拦住部分写法，`CROSS JOIN (SELECT SLEEP(30))` 通过并执行了 |
| 开启 SqlGuard 后其余题 EX 变化（是否误拦） | 误拦 0 / 38：`product_v1.jsonl` 的全部 gold SQL 都能通过 SqlGuard（MySQL 8.0）。端到端 EX：开 0.757 ± 0.026，关 0.757 ± 0.010，**没有下降** |

**成本实验**

| 实验 | 结果 |
| --- | --- |
| 缓存命中率（第 2、3 轮） | **7.6%**（119 次查找：精确命中 9，语义命中 0）。缓存 key 用的是模型改写后的问题加规划器生成的步骤说明，同一个问题每轮写法不同，所以很少命中，见已知限制 |
| 只改年份/方向词的改写题误命中数 | **0 / 28**（阈值 0.95；修复前规则为 4，只看阈值为 5）。模型为 bge-small-zh-v1.5，见 [`eval/cache/README.md`](../data-agent-management/eval/cache/README.md) |
| 命中时延迟降幅 | 未测出：命中太少，第 2、3 轮比第 1 轮快约 1.5 s，在波动范围内 |
| 重试上限 10 → 3：EX 变化 / 延迟变化 | 待测 |

## 已知限制

- Druid 无法解析或遍历的方言语法（如 PostgreSQL `COPY`、SQL Server `库..对象`）会被 SqlGuard 拒绝；三段式表名即使指向本库也会被拒绝；未选表时，不带 schema 前缀的 PostgreSQL 系统视图只能靠只读账号拦截。
- Rerank 接口地址按地域和业务空间区分，默认地址不一定适用于你的账号。
- 缓存只省掉 SQL 生成这一次调用，意图识别、规划、语义校验仍然照常调用模型。
- 缓存 key 和语义匹配文本用的是 QueryEnhanceNode 改写后的问题加规划器生成的步骤说明，都由模型生成，同一个问题每次写法不同。实测命中率只有 7.6%，语义层没有命中。改用用户原始问题做 key 应该能提高命中率，但还没有实现，也没有测过。
- 可行性评估节点偶尔会把正常的数据问题判成"非数据分析"，直接结束流程。基线评测里 114 次有答案题中出现了 6 次。
- 按节点统计 token 消耗没有单独实现，可以在 Langfuse 的节点级 trace 中查看。
