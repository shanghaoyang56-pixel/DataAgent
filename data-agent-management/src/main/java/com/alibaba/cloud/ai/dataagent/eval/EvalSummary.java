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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Aggregated metrics of an evaluation run.
 *
 * @param runId run identifier, also the report file name
 * @param agentId evaluated agent
 * @param dataset dataset file name
 * @param label free-form tag given at run time, e.g. "baseline" or "rerank-on"
 * @param startedAt ISO-8601 start time
 * @param finishedAt ISO-8601 end time
 * @param rounds how many times the dataset was run
 * @param cases number of cases in the dataset
 * @param tableTopK top-K used by schema recall, i.e. the K in Recall@K
 * @param ex execution accuracy averaged over rounds, in [0, 1]
 * @param exStd population standard deviation of EX across rounds
 * @param exPerRound EX of each round
 * @param exByCategory EX per category, pooled over rounds
 * @param recallAtK share of (case, round) pairs with gold tables whose gold tables were
 * all recalled; null when no case lists gold tables
 * @param avgLatencyMs mean NL2SQL latency
 * @param p95LatencyMs 95th percentile NL2SQL latency (nearest rank)
 * @param outcomeCounts number of results per outcome, over all rounds
 */
public record EvalSummary(String runId, String agentId, String dataset, String label, String startedAt,
		String finishedAt, int rounds, int cases, int tableTopK, double ex, double exStd, List<Double> exPerRound,
		Map<String, Double> exByCategory, Double recallAtK, long avgLatencyMs, long p95LatencyMs,
		Map<EvalOutcome, Long> outcomeCounts) {

	/**
	 * Metadata of a run that is not derived from the results.
	 */
	public record RunInfo(String runId, String agentId, String dataset, String label, String startedAt,
			String finishedAt, int rounds, int cases, int tableTopK) {

	}

	public static EvalSummary of(RunInfo info, List<EvalCaseResult> results) {
		List<Double> exPerRound = new ArrayList<>();
		for (int round = 1; round <= info.rounds(); round++) {
			int r = round;
			exPerRound.add(passRate(results, res -> res.round() == r));
		}
		double ex = exPerRound.stream().mapToDouble(Double::doubleValue).average().orElse(0);
		double variance = exPerRound.stream().mapToDouble(v -> (v - ex) * (v - ex)).average().orElse(0);

		Map<String, Double> byCategory = new TreeMap<>();
		results.stream()
			.map(EvalCaseResult::category)
			.distinct()
			.forEach(c -> byCategory.put(c, passRate(results, res -> res.category().equals(c))));

		List<Boolean> recall = results.stream()
			.map(EvalCaseResult::recallHit)
			.filter(java.util.Objects::nonNull)
			.toList();
		Double recallAtK = recall.isEmpty() ? null
				: round4(recall.stream().filter(Boolean::booleanValue).count() / (double) recall.size());

		List<Long> latencies = results.stream()
			.map(EvalCaseResult::latencyMs)
			.sorted(Comparator.naturalOrder())
			.toList();
		long avgLatency = Math.round(latencies.stream().mapToLong(Long::longValue).average().orElse(0));
		long p95Latency = latencies.isEmpty() ? 0
				: latencies.get(Math.max(0, (int) Math.ceil(0.95 * latencies.size()) - 1));

		Map<EvalOutcome, Long> outcomes = new EnumMap<>(EvalOutcome.class);
		results.forEach(res -> outcomes.merge(res.outcome(), 1L, Long::sum));

		return new EvalSummary(info.runId(), info.agentId(), info.dataset(), info.label(), info.startedAt(),
				info.finishedAt(), info.rounds(), info.cases(), info.tableTopK(), round4(ex),
				round4(Math.sqrt(variance)), exPerRound.stream().map(EvalSummary::round4).toList(), byCategory,
				recallAtK, avgLatency, p95Latency, outcomes);
	}

	private static double passRate(List<EvalCaseResult> results, Predicate<EvalCaseResult> filter) {
		List<EvalCaseResult> scored = results.stream().filter(filter).filter(r -> r.outcome().isScored()).toList();
		if (scored.isEmpty()) {
			return 0;
		}
		return round4(scored.stream().filter(r -> r.outcome().isPass()).count() / (double) scored.size());
	}

	private static double round4(double v) {
		return Math.round(v * 10000) / 10000.0;
	}

}
