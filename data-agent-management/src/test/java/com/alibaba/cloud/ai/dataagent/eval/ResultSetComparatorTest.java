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

import com.alibaba.cloud.ai.dataagent.bo.schema.ResultSetBO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResultSetComparatorTest {

	private static ResultSetBO rs(List<String> columns, String[]... rows) {
		List<Map<String, String>> data = new ArrayList<>();
		for (String[] row : rows) {
			Map<String, String> m = new HashMap<>();
			for (int i = 0; i < columns.size(); i++) {
				m.put(columns.get(i), row[i]);
			}
			data.add(m);
		}
		return ResultSetBO.builder().column(columns).data(data).build();
	}

	@Test
	void sameRows_differentColumnNames_match() {
		ResultSetBO gold = rs(List.of("cnt"), new String[] { "42" });
		ResultSetBO pred = rs(List.of("COUNT(*)"), new String[] { "42" });
		assertTrue(ResultSetComparator.compare(gold, pred, false).matched());
	}

	@Test
	void columnOrderIgnored() {
		ResultSetBO gold = rs(List.of("ipc", "n"), new String[] { "G06F", "10" }, new String[] { "H04L", "7" });
		ResultSetBO pred = rs(List.of("n", "ipc"), new String[] { "10", "G06F" }, new String[] { "7", "H04L" });
		assertTrue(ResultSetComparator.compare(gold, pred, false).matched());
	}

	@Test
	void unorderedCase_rowOrderIgnored() {
		ResultSetBO gold = rs(List.of("a"), new String[] { "1" }, new String[] { "2" });
		ResultSetBO pred = rs(List.of("a"), new String[] { "2" }, new String[] { "1" });
		assertTrue(ResultSetComparator.compare(gold, pred, false).matched());
	}

	@Test
	void orderedCase_rowOrderMatters() {
		ResultSetBO gold = rs(List.of("a"), new String[] { "1" }, new String[] { "2" });
		ResultSetBO pred = rs(List.of("a"), new String[] { "2" }, new String[] { "1" });
		ResultSetComparator.Comparison cmp = ResultSetComparator.compare(gold, pred, true);
		assertFalse(cmp.matched());
		assertTrue(cmp.detail().startsWith("row 0 differs"), cmp.detail());
	}

	@Test
	void duplicatesCount() {
		ResultSetBO gold = rs(List.of("a"), new String[] { "1" }, new String[] { "1" });
		ResultSetBO pred = rs(List.of("a"), new String[] { "1" }, new String[] { "2" });
		assertFalse(ResultSetComparator.compare(gold, pred, false).matched());
	}

	@Test
	void numericFormattingNormalized() {
		ResultSetBO gold = rs(List.of("avg"), new String[] { "12.5" });
		ResultSetBO pred = rs(List.of("avg"), new String[] { "12.500000" });
		assertTrue(ResultSetComparator.compare(gold, pred, false).matched());
	}

	@Test
	void numericDifferenceBeyondFourDecimals_ignored_butWithin_detected() {
		assertTrue(ResultSetComparator
			.compare(rs(List.of("x"), new String[] { "0.33333" }), rs(List.of("x"), new String[] { "0.333333" }), false)
			.matched());
		assertFalse(ResultSetComparator
			.compare(rs(List.of("x"), new String[] { "0.3333" }), rs(List.of("x"), new String[] { "0.3334" }), false)
			.matched());
	}

	@Test
	void extraColumn_mismatch() {
		ResultSetBO gold = rs(List.of("n"), new String[] { "5" });
		ResultSetBO pred = rs(List.of("ipc", "n"), new String[] { "G06F", "5" });
		ResultSetComparator.Comparison cmp = ResultSetComparator.compare(gold, pred, false);
		assertFalse(cmp.matched());
		assertTrue(cmp.detail().contains("column count"), cmp.detail());
	}

	@Test
	void relaxed_extraColumnsAccepted() {
		ResultSetBO gold = rs(List.of("name"), new String[] { "alice" }, new String[] { "bob" });
		ResultSetBO pred = rs(List.of("id", "name", "email"), new String[] { "2", "bob", "b@x" },
				new String[] { "1", "alice", "a@x" });
		assertFalse(ResultSetComparator.compare(gold, pred, false).matched());
		assertTrue(ResultSetComparator.containsGoldColumns(gold, pred, false));
	}

	@Test
	void relaxed_goldColumnsMustComeFromTheSamePredictedColumns() {
		// gold (name, amount); pred has both values, but never in one column pair across
		// all rows
		ResultSetBO gold = rs(List.of("name", "amt"), new String[] { "alice", "10" }, new String[] { "bob", "20" });
		ResultSetBO pred = rs(List.of("name", "amt", "other"), new String[] { "alice", "20", "10" },
				new String[] { "bob", "10", "30" });
		assertFalse(ResultSetComparator.containsGoldColumns(gold, pred, false));
		ResultSetBO good = rs(List.of("id", "amt", "name"), new String[] { "1", "10", "alice" },
				new String[] { "2", "20", "bob" });
		assertTrue(ResultSetComparator.containsGoldColumns(gold, good, false));
	}

	@Test
	void relaxed_wrongValuesOrRowCount_rejected() {
		ResultSetBO gold = rs(List.of("name"), new String[] { "alice" });
		assertFalse(ResultSetComparator.containsGoldColumns(gold,
				rs(List.of("id", "name"), new String[] { "1", "bob" }), false));
		assertFalse(ResultSetComparator.containsGoldColumns(gold,
				rs(List.of("id", "name"), new String[] { "1", "alice" }, new String[] { "2", "bob" }), false));
		// fewer columns than gold is never a relaxed pass
		assertFalse(ResultSetComparator.containsGoldColumns(rs(List.of("name", "n"), new String[] { "alice", "1" }),
				rs(List.of("name"), new String[] { "alice" }), false));
	}

	@Test
	void relaxed_orderedCaseKeepsRowOrder() {
		ResultSetBO gold = rs(List.of("name"), new String[] { "alice" }, new String[] { "bob" });
		ResultSetBO swapped = rs(List.of("id", "name"), new String[] { "2", "bob" }, new String[] { "1", "alice" });
		assertTrue(ResultSetComparator.containsGoldColumns(gold, swapped, false));
		assertFalse(ResultSetComparator.containsGoldColumns(gold, swapped, true));
	}

	@Test
	void relaxed_strictMatchIsAlsoRelaxedMatch() {
		ResultSetBO gold = rs(List.of("cnt"), new String[] { "42" });
		assertTrue(ResultSetComparator.containsGoldColumns(gold, rs(List.of("c"), new String[] { "42.00" }), false));
	}

	@Test
	void rowCountDiffers_mismatch() {
		ResultSetBO gold = rs(List.of("a"), new String[] { "1" });
		ResultSetBO pred = rs(List.of("a"), new String[] { "1" }, new String[] { "2" });
		assertTrue(ResultSetComparator.compare(gold, pred, false).detail().contains("row count"));
	}

	@Test
	void bothEmpty_match() {
		assertTrue(ResultSetComparator.compare(rs(List.of("a")), rs(List.of("a", "b")), false).matched());
	}

	@Test
	void nullHandling() {
		assertEquals(ResultSetComparator.NULL_TOKEN, ResultSetComparator.normalizeCell(null));
		assertEquals(ResultSetComparator.NULL_TOKEN, ResultSetComparator.normalizeCell("NULL"));
		assertEquals("0", ResultSetComparator.normalizeCell("-0.00"));
		assertEquals("G06F", ResultSetComparator.normalizeCell(" G06F "));
	}

}
