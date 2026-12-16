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
package com.alibaba.cloud.ai.dataagent.cache;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Replays question pairs whose similarity was measured with a real Chinese embedding
 * model (BAAI/bge-small-zh-v1.5, see {@code eval/cache/README.md}). Without the entity
 * and content checks, 5 of the 28 "different answer" pairs reach the default 0.95
 * threshold; these tests keep that number at zero for every threshold down to 0.85.
 */
class SemanticCacheRealSimilarityTest {

	private static final String PAIRS = "/cache/semantic-pairs-bge-small-zh-v1.5.tsv";

	private record Pair(boolean sameAnswer, String a, String b, double similarity) {

		boolean reused(double threshold) {
			return similarity >= threshold && SqlCacheKeys.entities(a).equals(SqlCacheKeys.entities(b))
					&& SqlCacheKeys.sameContent(a, b);
		}

	}

	private static List<Pair> pairs() throws IOException {
		try (InputStream in = SemanticCacheRealSimilarityTest.class.getResourceAsStream(PAIRS)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
				.skip(1)
				.filter(line -> !line.isBlank())
				.map(line -> line.split("\t"))
				.map(f -> new Pair("pos".equals(f[0]), f[1], f[2], Double.parseDouble(f[3])))
				.toList();
		}
	}

	@Test
	void datasetShape() throws IOException {
		List<Pair> pairs = pairs();
		assertEquals(28, pairs.stream().filter(p -> !p.sameAnswer()).count());
		assertEquals(20, pairs.stream().filter(Pair::sameAnswer).count());
		// the threshold alone lets these through: the rules are what stops them
		assertEquals(5, pairs.stream().filter(p -> !p.sameAnswer() && p.similarity() >= 0.95).count());
	}

	@ParameterizedTest
	@ValueSource(doubles = { 0.95, 0.92, 0.90, 0.88, 0.85 })
	void differentAnswers_neverReuseSql(double threshold) throws IOException {
		List<String> wrong = pairs().stream()
			.filter(p -> !p.sameAnswer() && p.reused(threshold))
			.map(p -> p.a() + " | " + p.b())
			.toList();
		assertTrue(wrong.isEmpty(), () -> "wrong hits at " + threshold + ": " + wrong);
	}

	@Test
	void paraphrases_stillHitAtDefaultThreshold() throws IOException {
		long hits = pairs().stream().filter(p -> p.sameAnswer() && p.reused(0.95)).count();
		assertEquals(7, hits, "all 7 paraphrase pairs at or above 0.95 should hit");
	}

}
