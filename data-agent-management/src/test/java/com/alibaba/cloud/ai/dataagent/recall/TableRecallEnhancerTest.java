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
package com.alibaba.cloud.ai.dataagent.recall;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TableRecallEnhancerTest {

	private static List<Document> docs(String... names) {
		return java.util.Arrays.stream(names).map(n -> new Document("text of " + n, Map.of("name", n))).toList();
	}

	private static List<Object> names(List<Document> docs) {
		return docs.stream().map(d -> d.getMetadata().get("name")).toList();
	}

	private static SchemaRecallProperties enabled(int topN) {
		SchemaRecallProperties p = new SchemaRecallProperties();
		p.getRerank().setEnabled(true);
		p.getRerank().setTopN(topN);
		return p;
	}

	@Test
	void disabled_isPassThroughWithUpstreamSearchParameters() {
		TableRecallEnhancer e = new TableRecallEnhancer(new SchemaRecallProperties(), (q, d, n) -> {
			throw new AssertionError("must not be called");
		});
		List<Document> in = docs("a", "b", "c");
		assertEquals(in, e.rerank("q", in));
		assertEquals(10, e.searchTopK(10));
		assertEquals(0.2, e.searchThreshold(0.2));
		assertEquals(10, e.effectiveTopK(10));
	}

	@Test
	void enabled_widensSearchAndReportsTopNAsK() {
		TableRecallEnhancer e = new TableRecallEnhancer(enabled(8), (q, d, n) -> List.of());
		assertEquals(20, e.searchTopK(10));
		assertEquals(0.1, e.searchThreshold(0.2));
		assertEquals(8, e.effectiveTopK(10));
	}

	@Test
	void enabled_reordersAndCutsToTopN() {
		Reranker reranker = (q, d, n) -> List.of(new Reranker.Scored(2, 0.9), new Reranker.Scored(0, 0.7),
				new Reranker.Scored(1, 0.1));
		TableRecallEnhancer e = new TableRecallEnhancer(enabled(2), reranker);
		assertEquals(List.of("c", "a"), names(e.rerank("q", docs("a", "b", "c"))));
	}

	@Test
	void rerankFailure_fallsBackToVectorOrderCutToTopN() {
		TableRecallEnhancer e = new TableRecallEnhancer(enabled(2), (q, d, n) -> {
			throw new IllegalStateException("timeout");
		});
		assertEquals(List.of("a", "b"), names(e.rerank("q", docs("a", "b", "c"))));
	}

	@Test
	void fewerCandidatesThanTopN_skipsNetworkCall() {
		AtomicInteger calls = new AtomicInteger();
		TableRecallEnhancer e = new TableRecallEnhancer(enabled(8), (q, d, n) -> {
			calls.incrementAndGet();
			return List.of();
		});
		e.rerank("q", docs("a", "b"));
		assertEquals(0, calls.get());
	}

	@Test
	void dashScopeResponseParsing() throws Exception {
		String ok = "{\"output\":{\"results\":[{\"index\":2,\"relevance_score\":0.34},{\"index\":0,\"relevance_score\":0.93}]},"
				+ "\"usage\":{\"total_tokens\":79},\"request_id\":\"x\"}";
		List<Reranker.Scored> scored = DashScopeReranker.parse(ok, 3);
		assertEquals(0, scored.get(0).index());
		assertEquals(2, scored.get(1).index());
	}

	@Test
	void dashScopeErrorAndBadIndex_throw() {
		org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> DashScopeReranker
			.parse("{\"code\":\"InvalidApiKey\",\"message\":\"Invalid API-key\",\"request_id\":\"x\"}", 3));
		org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
				() -> DashScopeReranker.parse("{\"output\":{\"results\":[{\"index\":5,\"relevance_score\":0.9}]}}", 3));
	}

	@Test
	void dashScopeWithoutApiKey_throwsSoCallerFallsBack() {
		SchemaRecallProperties p = enabled(2);
		p.getRerank().setApiKey("");
		org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
				() -> new DashScopeReranker(p).rerank("q", List.of("a", "b"), 2));
	}

}
