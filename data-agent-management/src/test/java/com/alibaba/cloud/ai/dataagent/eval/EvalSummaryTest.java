/*
 * Copyright 2026 the original author or authors.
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

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvalSummaryTest {

	private static EvalCaseResult r(String id, int round, String category, EvalOutcome outcome, Boolean recall,
			long latency) {
		return new EvalCaseResult(id, round, category, "q", "", outcome, "", recall, List.of(), latency, 1, 1);
	}

	private static EvalSummary.RunInfo info(int rounds, int cases) {
		return new EvalSummary.RunInfo("run", "1", "d.jsonl", "t", "s", "f", rounds, cases, 10);
	}

	@Test
	void exAveragedOverRounds_withStd() {
		List<EvalCaseResult> results = List.of(r("a", 1, "join", EvalOutcome.PASS, true, 100),
				r("b", 1, "agg", EvalOutcome.RESULT_MISMATCH, false, 200),
				r("a", 2, "join", EvalOutcome.PASS, true, 300), r("b", 2, "agg", EvalOutcome.PASS, false, 400));
		EvalSummary s = EvalSummary.of(info(2, 2), results);
		assertEquals(List.of(0.5, 1.0), s.exPerRound());
		assertEquals(0.75, s.ex());
		assertEquals(0.25, s.exStd());
		assertEquals(1.0, s.exByCategory().get("join"));
		assertEquals(0.5, s.exByCategory().get("agg"));
		assertEquals(0.5, s.recallAtK());
		assertEquals(250, s.avgLatencyMs());
		assertEquals(400, s.p95LatencyMs());
		assertEquals(3L, s.outcomeCounts().get(EvalOutcome.PASS));
	}

	@Test
	void relaxedEx_countsExtraColumnMismatchesAsPass() {
		EvalCaseResult extraColumns = new EvalCaseResult("b", 1, "agg", "q", "SELECT id, n",
				EvalOutcome.RESULT_MISMATCH, "column count differs", null, List.of(), 10, 1, 1, true);
		List<EvalCaseResult> results = List.of(r("a", 1, "join", EvalOutcome.PASS, null, 10), extraColumns,
				r("c", 1, "agg", EvalOutcome.RESULT_MISMATCH, null, 10), r("d", 1, "x", EvalOutcome.NO_SQL, null, 10),
				r("a", 2, "join", EvalOutcome.PASS, null, 10), r("b", 2, "agg", EvalOutcome.PASS, null, 10),
				r("c", 2, "agg", EvalOutcome.RESULT_MISMATCH, null, 10), r("d", 2, "x", EvalOutcome.NO_SQL, null, 10));
		EvalSummary s = EvalSummary.of(info(2, 4), results);
		assertEquals(List.of(0.25, 0.5), s.exPerRound());
		assertEquals(List.of(0.5, 0.5), s.exRelaxedPerRound());
		assertEquals(0.5, s.exRelaxed());
		assertEquals(0.0, s.exRelaxedStd());
		assertTrue(extraColumns.relaxedPass());
	}

	@Test
	void goldErrorsExcludedFromEx_rejectionsCountAsPass() {
		List<EvalCaseResult> results = List.of(r("a", 1, "x", EvalOutcome.GOLD_EXEC_ERROR, null, 0),
				r("b", 1, "x", EvalOutcome.REJECTED_AS_EXPECTED, null, 10),
				r("c", 1, "x", EvalOutcome.NO_SQL, null, 10));
		EvalSummary s = EvalSummary.of(info(1, 3), results);
		assertEquals(0.5, s.ex());
		assertNull(s.recallAtK());
	}

	@Test
	void csvEscaping() {
		assertEquals("plain", EvalReportWriter.csv("plain"));
		assertEquals("\"a,b\"", EvalReportWriter.csv("a,b"));
		assertEquals("\"say \"\"hi\"\"\"", EvalReportWriter.csv("say \"hi\""));
		assertEquals("line1 line2", EvalReportWriter.csv("line1\nline2"));
	}

	@Test
	void labelSanitized() {
		assertEquals("rerank-on", EvalRunner.sanitize("rerank-on"));
		assertEquals("a_b", EvalRunner.sanitize("a/b"));
		assertEquals("run", EvalRunner.sanitize(""));
	}

}
