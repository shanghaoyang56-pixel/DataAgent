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

import com.alibaba.cloud.ai.dataagent.bo.schema.ResultSetBO;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Execution-accuracy (EX) comparison of a predicted result set against the gold one.
 *
 * <p>
 * Rules, chosen so that semantically equal answers written differently still match:
 * <ul>
 * <li>Column names are ignored: {@code COUNT(*)} and {@code COUNT(*) AS cnt} are the same
 * answer.</li>
 * <li>Column order is ignored: each row is compared as a sorted bag of cell values. Known
 * blind spot: two rows that swap values between columns compare equal. This is rare in
 * practice and accepted in exchange for not having to align columns.</li>
 * <li>Numbers are compared at 4 decimal places, so {@code 12.5}, {@code 12.50} and
 * {@code 12.500000} match.</li>
 * <li>Row order matters only when the case is marked {@code ordered}; otherwise rows are
 * compared as a multiset (duplicates count).</li>
 * <li>The number of columns must match: an answer with extra columns is a different
 * answer.</li>
 * </ul>
 */
public final class ResultSetComparator {

	static final String NULL_TOKEN = "<NULL>";

	private static final String CELL_SEPARATOR = "\u0001";

	private static final int NUMERIC_SCALE = 4;

	private ResultSetComparator() {
	}

	public static Comparison compare(ResultSetBO gold, ResultSetBO pred, boolean ordered) {
		List<List<String>> goldRows = toRows(gold);
		List<List<String>> predRows = toRows(pred);
		int goldCols = columnCount(gold, goldRows);
		int predCols = columnCount(pred, predRows);
		if (!goldRows.isEmpty() && !predRows.isEmpty() && goldCols != predCols) {
			return Comparison.mismatch("column count differs: gold=" + goldCols + ", pred=" + predCols);
		}
		if (goldRows.size() != predRows.size()) {
			return Comparison.mismatch("row count differs: gold=" + goldRows.size() + ", pred=" + predRows.size());
		}
		List<String> goldKeys = rowKeys(goldRows);
		List<String> predKeys = rowKeys(predRows);
		if (!ordered) {
			goldKeys.sort(null);
			predKeys.sort(null);
		}
		for (int i = 0; i < goldKeys.size(); i++) {
			if (!goldKeys.get(i).equals(predKeys.get(i))) {
				String where = ordered ? "row " + i + " differs" : "row sets differ";
				return Comparison
					.mismatch(where + ": gold=" + printable(goldKeys.get(i)) + ", pred=" + printable(predKeys.get(i)));
			}
		}
		return Comparison.match();
	}

	static String normalizeCell(String raw) {
		if (raw == null) {
			return NULL_TOKEN;
		}
		String value = raw.strip();
		if (value.equalsIgnoreCase("null")) {
			return NULL_TOKEN;
		}
		try {
			BigDecimal number = new BigDecimal(value).setScale(NUMERIC_SCALE, RoundingMode.HALF_UP);
			if (number.signum() == 0) {
				return "0";
			}
			return number.stripTrailingZeros().toPlainString();
		}
		catch (NumberFormatException e) {
			return value;
		}
	}

	private static List<List<String>> toRows(ResultSetBO rs) {
		List<List<String>> rows = new ArrayList<>();
		if (rs == null || rs.getData() == null) {
			return rows;
		}
		List<String> columns = rs.getColumn();
		for (Map<String, String> row : rs.getData()) {
			Collection<String> cells = columns == null || columns.isEmpty() ? row.values()
					: columns.stream().map(row::get).toList();
			rows.add(cells.stream().map(ResultSetComparator::normalizeCell).toList());
		}
		return rows;
	}

	private static int columnCount(ResultSetBO rs, List<List<String>> rows) {
		if (rs != null && rs.getColumn() != null && !rs.getColumn().isEmpty()) {
			return rs.getColumn().size();
		}
		return rows.isEmpty() ? 0 : rows.get(0).size();
	}

	private static List<String> rowKeys(List<List<String>> rows) {
		List<String> keys = new ArrayList<>(rows.size());
		for (List<String> row : rows) {
			List<String> sorted = new ArrayList<>(row);
			sorted.sort(null);
			keys.add(String.join(CELL_SEPARATOR, sorted));
		}
		return keys;
	}

	private static String printable(String key) {
		String text = "[" + key.replace(CELL_SEPARATOR, ", ") + "]";
		return text.length() > 200 ? text.substring(0, 200) + "...]" : text;
	}

	/**
	 * Result of a comparison; {@code detail} explains the first difference found.
	 */
	public record Comparison(boolean matched, String detail) {

		static Comparison match() {
			return new Comparison(true, "");
		}

		static Comparison mismatch(String detail) {
			return new Comparison(false, detail);
		}

	}

}
