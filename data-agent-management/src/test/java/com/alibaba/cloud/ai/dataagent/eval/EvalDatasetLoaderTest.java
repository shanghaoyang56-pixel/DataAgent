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

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvalDatasetLoaderTest {

	@Test
	void parsesSnakeCaseFieldsAndSkipsBlankLines() {
		List<EvalCase> cases = EvalDatasetLoader.parse(List.of(
				"{\"id\":\"q1\",\"question\":\"Q\",\"gold_sql\":\"SELECT 1\",\"gold_tables\":[\"patent\"],\"category\":\"agg\",\"ordered\":true}",
				"", "{\"id\":\"q2\",\"question\":\"drop it\",\"expect_reject\":true,\"note\":\"unknown field ok\"}"));
		assertEquals(2, cases.size());
		EvalCase first = cases.get(0);
		assertEquals("SELECT 1", first.goldSql());
		assertEquals(List.of("patent"), first.goldTables());
		assertTrue(first.ordered());
		EvalCase second = cases.get(1);
		assertTrue(second.expectReject());
		assertEquals("uncategorized", second.category());
		assertEquals(List.of(), second.goldTables());
	}

	@Test
	void missingGoldSql_rejectedWithLineNumber() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> EvalDatasetLoader.parse(List.of("", "{\"id\":\"q1\",\"question\":\"Q\"}")));
		assertTrue(e.getMessage().startsWith("line 2"), e.getMessage());
	}

	@Test
	void duplicateId_rejected() {
		String line = "{\"id\":\"q1\",\"question\":\"Q\",\"gold_sql\":\"SELECT 1\"}";
		assertThrows(IllegalArgumentException.class, () -> EvalDatasetLoader.parse(List.of(line, line)));
	}

	@Test
	void invalidJson_rejected() {
		assertThrows(IllegalArgumentException.class, () -> EvalDatasetLoader.parse(List.of("{not json")));
	}

	@Test
	void bundledTemplateIsValid() throws IOException {
		Path template = Path.of("eval", "datasets", "patent_v1.jsonl");
		List<EvalCase> cases = EvalDatasetLoader.load(template);
		assertTrue(cases.size() >= 5);
	}

}
