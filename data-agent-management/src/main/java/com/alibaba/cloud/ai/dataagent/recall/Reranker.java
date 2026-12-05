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

import java.util.List;

/**
 * Re-scores candidate documents against a query with a cross-encoder.
 */
public interface Reranker {

	/**
	 * @param query the user question
	 * @param documents candidate texts, in vector-search order
	 * @param topN how many results to return
	 * @return up to {@code topN} results, best first; each refers to a position in
	 * {@code documents}
	 * @throws Exception on any failure; callers fall back to the vector order
	 */
	List<Scored> rerank(String query, List<String> documents, int topN) throws Exception;

	/**
	 * @param index position in the input list
	 * @param score relevance score, higher is more relevant
	 */
	record Scored(int index, double score) {

	}

}
