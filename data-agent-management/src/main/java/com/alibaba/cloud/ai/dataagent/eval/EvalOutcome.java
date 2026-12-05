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

/**
 * Outcome of one evaluation case. Only {@link #PASS} and {@link #REJECTED_AS_EXPECTED}
 * count towards execution accuracy; {@link #GOLD_EXEC_ERROR} means the dataset itself is
 * wrong and the case is excluded from EX.
 */
public enum EvalOutcome {

	/** Predicted result set equals the gold result set. */
	PASS,
	/** Both queries ran but returned different results. */
	RESULT_MISMATCH,
	/** The predicted SQL failed to execute. */
	PRED_EXEC_ERROR,
	/** The agent finished without producing SQL (refused, gave up after retries). */
	NO_SQL,
	/** The workflow threw before producing SQL (model or infrastructure error). */
	GENERATION_ERROR,
	/** The gold SQL failed to execute: fix the dataset, the case is not scored. */
	GOLD_EXEC_ERROR,
	/** An expect_reject case where no result was produced. */
	REJECTED_AS_EXPECTED,
	/** An expect_reject case where the agent still returned data. */
	NOT_REJECTED;

	public boolean isPass() {
		return this == PASS || this == REJECTED_AS_EXPECTED;
	}

	public boolean isScored() {
		return this != GOLD_EXEC_ERROR;
	}

}
