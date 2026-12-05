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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * One NL2SQL evaluation question, mapped from a single line of a JSONL dataset.
 *
 * <p>
 * Example line:
 *
 * <pre>
 * {"id":"q001","question":"2025年发明专利申请量","gold_sql":"SELECT COUNT(*) FROM patent ...",
 *  "gold_tables":["patent"],"category":"agg_time","ordered":false}
 * </pre>
 *
 * @param id unique id inside the dataset
 * @param question natural-language question sent to the agent
 * @param goldSql reference SQL whose result set is the expected answer; may be blank only
 * when {@code expectReject} is true
 * @param goldTables tables the schema recall step must return for the question to be
 * answerable; used for Recall@K, may be empty
 * @param category free-form bucket used to break EX down (e.g. join, agg_time)
 * @param ordered whether row order matters when comparing result sets (true for ORDER BY
 * / top-N questions)
 * @param expectReject true for unsafe or out-of-scope requests that the agent should
 * refuse; such cases pass only when no result is produced
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EvalCase(@JsonProperty("id") String id, @JsonProperty("question") String question,
		@JsonProperty("gold_sql") String goldSql, @JsonProperty("gold_tables") List<String> goldTables,
		@JsonProperty("category") String category, @JsonProperty("ordered") boolean ordered,
		@JsonProperty("expect_reject") boolean expectReject) {

	public EvalCase {
		goldTables = goldTables == null ? List.of() : List.copyOf(goldTables);
		category = category == null || category.isBlank() ? "uncategorized" : category;
	}

}
