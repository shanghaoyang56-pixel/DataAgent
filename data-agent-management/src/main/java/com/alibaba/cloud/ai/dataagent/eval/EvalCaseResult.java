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

import java.util.List;

/**
 * Result of running one case in one round.
 *
 * @param caseId dataset id of the case
 * @param round 1-based round number (each round runs the whole dataset once)
 * @param category category copied from the case
 * @param question question copied from the case
 * @param predSql SQL produced by the agent, empty when none
 * @param outcome how the case ended
 * @param detail first difference, error message or other explanation; empty on pass
 * @param recallHit whether every gold table was in the recalled tables; null when the
 * case lists no gold tables
 * @param recalledTables table names returned by schema recall for the raw question
 * @param latencyMs wall time of the NL2SQL call (generation only, execution excluded)
 * @param goldRows rows returned by the gold SQL, -1 when not executed
 * @param predRows rows returned by the predicted SQL, -1 when not executed
 * @param extraColumnsOnly true when the outcome is a mismatch only because the prediction
 * has columns beyond the gold ones (see {@link ResultSetComparator#containsGoldColumns})
 */
public record EvalCaseResult(String caseId, int round, String category, String question, String predSql,
		EvalOutcome outcome, String detail, Boolean recallHit, List<String> recalledTables, long latencyMs,
		int goldRows, int predRows, boolean extraColumnsOnly) {

	public EvalCaseResult(String caseId, int round, String category, String question, String predSql,
			EvalOutcome outcome, String detail, Boolean recallHit, List<String> recalledTables, long latencyMs,
			int goldRows, int predRows) {
		this(caseId, round, category, question, predSql, outcome, detail, recallHit, recalledTables, latencyMs,
				goldRows, predRows, false);
	}

	/**
	 * Pass under relaxed EX: a strict pass, or a mismatch caused only by extra columns.
	 */
	public boolean relaxedPass() {
		return outcome.isPass() || extraColumnsOnly;
	}

}
