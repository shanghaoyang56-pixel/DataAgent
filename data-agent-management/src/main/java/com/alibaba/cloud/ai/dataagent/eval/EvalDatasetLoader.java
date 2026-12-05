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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Parses and validates JSONL evaluation datasets. Blank lines are skipped; every other
 * line must be one JSON object. Validation fails fast with the line number so a broken
 * dataset is fixed before a long, paid evaluation run starts.
 */
public final class EvalDatasetLoader {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private EvalDatasetLoader() {
	}

	public static List<EvalCase> load(Path file) throws IOException {
		return parse(Files.readAllLines(file, StandardCharsets.UTF_8));
	}

	public static List<EvalCase> parse(List<String> lines) {
		List<EvalCase> cases = new ArrayList<>();
		Set<String> ids = new HashSet<>();
		for (int i = 0; i < lines.size(); i++) {
			String line = lines.get(i).strip();
			if (line.isEmpty()) {
				continue;
			}
			int lineNo = i + 1;
			EvalCase evalCase;
			try {
				evalCase = MAPPER.readValue(line, EvalCase.class);
			}
			catch (JsonProcessingException e) {
				throw new IllegalArgumentException("line " + lineNo + ": invalid JSON: " + e.getOriginalMessage(), e);
			}
			validate(evalCase, lineNo);
			if (!ids.add(evalCase.id())) {
				throw new IllegalArgumentException("line " + lineNo + ": duplicate id '" + evalCase.id() + "'");
			}
			cases.add(evalCase);
		}
		if (cases.isEmpty()) {
			throw new IllegalArgumentException("dataset contains no cases");
		}
		return cases;
	}

	private static void validate(EvalCase evalCase, int lineNo) {
		if (isBlank(evalCase.id())) {
			throw new IllegalArgumentException("line " + lineNo + ": 'id' is required");
		}
		if (isBlank(evalCase.question())) {
			throw new IllegalArgumentException("line " + lineNo + ": 'question' is required");
		}
		if (!evalCase.expectReject() && isBlank(evalCase.goldSql())) {
			throw new IllegalArgumentException(
					"line " + lineNo + ": 'gold_sql' is required unless 'expect_reject' is true");
		}
	}

	private static boolean isBlank(String s) {
		return s == null || s.isBlank();
	}

}
