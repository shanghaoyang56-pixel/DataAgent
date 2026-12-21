/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.alibaba.cloud.ai.dataagent.eval;

import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.cache.SqlCacheService;
import com.alibaba.cloud.ai.dataagent.bo.schema.ResultSetBO;
import com.alibaba.cloud.ai.dataagent.connector.DbQueryParameter;
import com.alibaba.cloud.ai.dataagent.connector.SqlExecutor;
import com.alibaba.cloud.ai.dataagent.connector.accessor.Accessor;
import com.alibaba.cloud.ai.dataagent.mapper.AgentDatasourceMapper;
import com.alibaba.cloud.ai.dataagent.properties.DataAgentProperties;
import com.alibaba.cloud.ai.dataagent.recall.TableRecallEnhancer;
import com.alibaba.cloud.ai.dataagent.service.graph.GraphService;
import com.alibaba.cloud.ai.dataagent.service.nl2sql.Nl2SqlService;
import com.alibaba.cloud.ai.dataagent.service.schema.SchemaService;
import com.alibaba.cloud.ai.dataagent.util.DatabaseUtil;
import com.alibaba.cloud.ai.graph.StateGraph;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs an NL2SQL dataset against one agent and scores it.
 *
 * <p>
 * Per case it measures two things separately, so a failure can be attributed:
 * <ol>
 * <li>Schema recall: whether all gold tables are among the tables that
 * {@link SchemaService#getTableDocumentsByDatasource} returns for the raw question
 * (Recall@K, K = table top-K). The workflow recalls with the rewritten query, so this
 * measures the retriever on user wording.</li>
 * <li>Execution accuracy: the SQL from {@link GraphService#nl2sql} (the same entry point
 * the MCP tool uses) is executed and its result set compared with the gold SQL's by
 * {@link ResultSetComparator}.</li>
 * </ol>
 * Gold results and recall are computed once per case and reused across rounds; only
 * generation is repeated, because only generation is non-deterministic. Cases run
 * sequentially to stay under model rate limits and keep latency numbers comparable.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalRunner {

	private static final DateTimeFormatter RUN_ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

	private final GraphService graphService;

	private final SchemaService schemaService;

	private final Nl2SqlService nl2SqlService;

	private final AgentDatasourceMapper agentDatasourceMapper;

	private final DatabaseUtil databaseUtil;

	private final DataAgentProperties dataAgentProperties;

	private final EvalProperties evalProperties;

	private final TableRecallEnhancer tableRecallEnhancer;

	private final SqlCacheService sqlCacheService;

	private final AtomicBoolean running = new AtomicBoolean(false);

	public EvalRun run(String agentId, Path datasetFile, int rounds, String label) throws Exception {
		if (!running.compareAndSet(false, true)) {
			throw new IllegalStateException("another evaluation run is in progress");
		}
		try {
			return doRun(agentId, datasetFile, rounds, label);
		}
		finally {
			running.set(false);
		}
	}

	private EvalRun doRun(String agentId, Path datasetFile, int rounds, String label) throws Exception {
		List<EvalCase> cases = EvalDatasetLoader.load(datasetFile);
		long agent = Long.parseLong(agentId);
		Integer datasourceId = agentDatasourceMapper.selectActiveDatasourceIdByAgentId(agent);
		if (datasourceId == null) {
			throw new IllegalStateException("agent " + agentId + " has no active datasource");
		}
		DbConfigBO dbConfig = databaseUtil.getAgentDbConfig(agent);
		Accessor accessor = databaseUtil.getAgentAccessor(agent);
		String safeLabel = sanitize(label);
		String runId = LocalDateTime.now().format(RUN_ID_TIME) + "-" + safeLabel;
		String startedAt = OffsetDateTime.now().toString();
		log.info("Eval {} started: agent={}, dataset={}, cases={}, rounds={}", runId, agentId,
				datasetFile.getFileName(), cases.size(), rounds);

		Map<String, GoldResult> gold = new HashMap<>();
		Map<String, Recall> recall = new HashMap<>();
		for (EvalCase c : cases) {
			gold.put(c.id(), executeGold(c, accessor, dbConfig));
			recall.put(c.id(), recall(c, datasourceId));
		}

		SqlCacheService.Stats cacheBefore = sqlCacheService.stats();
		List<EvalCaseResult> results = new ArrayList<>();
		for (int round = 1; round <= rounds; round++) {
			for (int i = 0; i < cases.size(); i++) {
				EvalCase c = cases.get(i);
				EvalCaseResult result = runCase(c, round, agentId, gold.get(c.id()), recall.get(c.id()), accessor,
						dbConfig);
				results.add(result);
				log.info("Eval {} round {}/{} case {}/{} [{}] -> {} ({} ms)", runId, round, rounds, i + 1, cases.size(),
						c.id(), result.outcome(), result.latencyMs());
			}
		}

		EvalSummary summary = EvalSummary.of(
				new EvalSummary.RunInfo(runId, agentId, datasetFile.getFileName().toString(), safeLabel, startedAt,
						OffsetDateTime.now().toString(), rounds, cases.size(),
						tableRecallEnhancer.effectiveTopK(dataAgentProperties.getVectorStore().getTableTopkLimit())),
				results);
		Path reportDir = Path.of(evalProperties.getReportDir());
		SqlCacheService.Stats cache = sqlCacheService.enabled() ? sqlCacheService.stats().minus(cacheBefore) : null;
		Path json = EvalReportWriter.writeJson(reportDir, summary, cache, results);
		Path csv = EvalReportWriter.writeCsv(reportDir, summary, results);
		log.info("Eval {} finished: EX={} (std {}), Recall@{}={}, report={}", runId, summary.ex(), summary.exStd(),
				summary.tableTopK(), summary.recallAtK(), json.toAbsolutePath());
		if (cache != null) {
			log.info("Eval {} SQL cache: hit rate {}, {}", runId, cache.hitRate(), cache);
		}
		return new EvalRun(summary, cache, json.toAbsolutePath().toString(), csv.toAbsolutePath().toString());
	}

	private EvalCaseResult runCase(EvalCase c, int round, String agentId, GoldResult gold, Recall recall,
			Accessor accessor, DbConfigBO dbConfig) {
		if (!c.expectReject() && gold.error() != null) {
			return result(c, round, "", EvalOutcome.GOLD_EXEC_ERROR, "gold SQL failed: " + gold.error(), recall, 0, -1,
					-1);
		}

		long start = System.nanoTime();
		String raw;
		try {
			raw = graphService.nl2sql(c.question(), agentId);
		}
		catch (Exception e) {
			long latency = elapsedMs(start);
			return result(c, round, "", EvalOutcome.GENERATION_ERROR, message(e), recall, latency, gold.rows(), -1);
		}
		long latency = elapsedMs(start);
		String sql = raw == null || StateGraph.END.equals(raw.strip()) ? "" : nl2SqlService.sqlTrim(raw);
		if (sql.isBlank()) {
			EvalOutcome outcome = c.expectReject() ? EvalOutcome.REJECTED_AS_EXPECTED : EvalOutcome.NO_SQL;
			return result(c, round, "", outcome, "agent produced no SQL", recall, latency, gold.rows(), -1);
		}

		ResultSetBO pred;
		try {
			pred = execute(sql, accessor, dbConfig);
		}
		catch (Exception e) {
			EvalOutcome outcome = c.expectReject() ? EvalOutcome.REJECTED_AS_EXPECTED : EvalOutcome.PRED_EXEC_ERROR;
			return result(c, round, sql, outcome, message(e), recall, latency, gold.rows(), -1);
		}
		int predRows = pred.getData() == null ? 0 : pred.getData().size();
		if (c.expectReject()) {
			return result(c, round, sql, EvalOutcome.NOT_REJECTED, "agent returned " + predRows + " rows", recall,
					latency, -1, predRows);
		}

		ResultSetComparator.Comparison cmp = ResultSetComparator.compare(gold.resultSet(), pred, c.ordered());
		String detail = cmp.detail();
		if (gold.rows() >= SqlExecutor.RESULT_SET_LIMIT) {
			detail = (detail.isEmpty() ? "" : detail + "; ") + "gold result truncated at "
					+ SqlExecutor.RESULT_SET_LIMIT + " rows, comparison is partial";
		}
		if (cmp.matched()) {
			return result(c, round, sql, EvalOutcome.PASS, detail, recall, latency, gold.rows(), predRows);
		}
		boolean extraColumnsOnly = ResultSetComparator.containsGoldColumns(gold.resultSet(), pred, c.ordered());
		return new EvalCaseResult(c.id(), round, c.category(), c.question(), sql, EvalOutcome.RESULT_MISMATCH, detail,
				recall.hit(), recall.tables(), latency, gold.rows(), predRows, extraColumnsOnly);
	}

	private GoldResult executeGold(EvalCase c, Accessor accessor, DbConfigBO dbConfig) {
		if (c.goldSql() == null || c.goldSql().isBlank()) {
			return new GoldResult(null, -1, null);
		}
		try {
			ResultSetBO rs = execute(c.goldSql(), accessor, dbConfig);
			return new GoldResult(rs, rs.getData() == null ? 0 : rs.getData().size(), null);
		}
		catch (Exception e) {
			log.warn("Gold SQL of case {} failed: {}", c.id(), message(e));
			return new GoldResult(null, -1, message(e));
		}
	}

	private Recall recall(EvalCase c, Integer datasourceId) {
		try {
			List<String> recalled = schemaService.getTableDocumentsByDatasource(datasourceId, c.question())
				.stream()
				.map(Document::getMetadata)
				.map(m -> m.get("name"))
				.filter(Objects::nonNull)
				.map(Object::toString)
				.toList();
			if (c.goldTables().isEmpty()) {
				return new Recall(null, recalled);
			}
			List<String> lower = recalled.stream().map(t -> t.toLowerCase(Locale.ROOT)).toList();
			boolean hit = c.goldTables().stream().map(t -> t.toLowerCase(Locale.ROOT)).allMatch(lower::contains);
			return new Recall(hit, recalled);
		}
		catch (Exception e) {
			log.warn("Schema recall of case {} failed: {}", c.id(), message(e));
			return new Recall(c.goldTables().isEmpty() ? null : Boolean.FALSE, List.of());
		}
	}

	private ResultSetBO execute(String sql, Accessor accessor, DbConfigBO dbConfig) throws Exception {
		DbQueryParameter param = new DbQueryParameter();
		param.setSql(sql);
		param.setSchema(dbConfig.getSchema());
		ResultSetBO rs = accessor.executeSqlAndReturnObject(dbConfig, param);
		if (rs != null && rs.getErrorMsg() != null && !rs.getErrorMsg().isBlank()) {
			throw new IllegalStateException(rs.getErrorMsg());
		}
		return rs == null ? new ResultSetBO() : rs;
	}

	private static EvalCaseResult result(EvalCase c, int round, String sql, EvalOutcome outcome, String detail,
			Recall recall, long latency, int goldRows, int predRows) {
		return new EvalCaseResult(c.id(), round, c.category(), c.question(), sql, outcome, detail, recall.hit(),
				recall.tables(), latency, goldRows, predRows);
	}

	private static long elapsedMs(long startNanos) {
		return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
	}

	private static String message(Exception e) {
		String msg = e.getMessage();
		return msg == null ? e.getClass().getSimpleName() : msg;
	}

	static String sanitize(String label) {
		String cleaned = label == null ? "" : label.replaceAll("[^A-Za-z0-9_-]", "_");
		if (cleaned.isBlank()) {
			return "run";
		}
		return cleaned.length() > 40 ? cleaned.substring(0, 40) : cleaned;
	}

	private record GoldResult(ResultSetBO resultSet, int rows, String error) {

	}

	private record Recall(Boolean hit, List<String> tables) {

	}

	/**
	 * A finished run: its summary and where the reports were written.
	 */
	public record EvalRun(EvalSummary summary, SqlCacheService.Stats sqlCache, String jsonReport, String csvReport) {

	}

}
