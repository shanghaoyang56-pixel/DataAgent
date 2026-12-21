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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes an evaluation run as {@code <runId>.json} (summary + every result) and
 * {@code <runId>.csv} (one row per result, for sorting and badcase review in a
 * spreadsheet).
 */
public final class EvalReportWriter {

	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	private static final String[] CSV_HEADER = { "case_id", "round", "category", "outcome", "recall_hit", "latency_ms",
			"gold_rows", "pred_rows", "question", "pred_sql", "detail", "recalled_tables", "extra_columns_only" };

	private EvalReportWriter() {
	}

	public static Path writeJson(Path dir, EvalSummary summary, List<EvalCaseResult> results) throws IOException {
		return writeJson(dir, summary, null, results);
	}

	/**
	 * @param cache SQL cache counters of this run, omitted when null
	 */
	public static Path writeJson(Path dir, EvalSummary summary, Object cache, List<EvalCaseResult> results)
			throws IOException {
		Files.createDirectories(dir);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("summary", summary);
		if (cache != null) {
			body.put("sqlCache", cache);
		}
		body.put("results", results);
		Path file = dir.resolve(summary.runId() + ".json");
		MAPPER.writeValue(file.toFile(), body);
		return file;
	}

	public static Path writeCsv(Path dir, EvalSummary summary, List<EvalCaseResult> results) throws IOException {
		Files.createDirectories(dir);
		List<String> lines = new ArrayList<>();
		lines.add(String.join(",", CSV_HEADER));
		for (EvalCaseResult r : results) {
			lines.add(String.join(",", csv(r.caseId()), String.valueOf(r.round()), csv(r.category()),
					r.outcome().name(), r.recallHit() == null ? "" : r.recallHit().toString(),
					String.valueOf(r.latencyMs()), String.valueOf(r.goldRows()), String.valueOf(r.predRows()),
					csv(r.question()), csv(r.predSql()), csv(r.detail()), csv(String.join(" ", r.recalledTables())),
					String.valueOf(r.extraColumnsOnly())));
		}
		Path file = dir.resolve(summary.runId() + ".csv");
		// BOM so that Excel opens the UTF-8 Chinese text correctly
		Files.writeString(file, "﻿" + String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
		return file;
	}

	static String csv(String value) {
		if (value == null) {
			return "";
		}
		String flat = value.replace("\r", " ").replace("\n", " ");
		if (flat.contains(",") || flat.contains("\"")) {
			return "\"" + flat.replace("\"", "\"\"") + "\"";
		}
		return flat;
	}

}
