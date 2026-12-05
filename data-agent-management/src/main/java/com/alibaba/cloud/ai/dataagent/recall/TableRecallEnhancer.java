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

import com.alibaba.cloud.ai.dataagent.bo.schema.TableInfoBO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The two table-recall improvements, kept in one place so that {@code SchemaServiceImpl}
 * only delegates:
 * <ol>
 * <li>which text of a table is embedded ({@link TableDocumentTextBuilder});</li>
 * <li>an optional rerank step: fetch a wider, lower-threshold candidate set from the
 * vector store, re-score it with a cross-encoder and keep the best {@code topN}.</li>
 * </ol>
 * Rerank failures never fail recall: the vector order is kept and cut to {@code topN}.
 */
@Slf4j
@Component
public class TableRecallEnhancer {

	private final SchemaRecallProperties properties;

	private final Reranker reranker;

	public TableRecallEnhancer(SchemaRecallProperties properties, Reranker reranker) {
		this.properties = properties;
		this.reranker = reranker;
	}

	public String tableText(TableInfoBO table) {
		return TableDocumentTextBuilder.build(table, properties.getTableDocMode(), properties.getTableDocMaxColumns(),
				properties.getTableDocMaxChars());
	}

	public boolean rerankEnabled() {
		return properties.getRerank().isEnabled();
	}

	/** Vector-search top-K to use: the candidate pool when rerank is on. */
	public int searchTopK(int defaultTopK) {
		return rerankEnabled() ? Math.max(properties.getRerank().getCandidateTopK(), defaultTopK) : defaultTopK;
	}

	/**
	 * Vector-search threshold to use: the looser candidate threshold when rerank is on.
	 */
	public double searchThreshold(double defaultThreshold) {
		return rerankEnabled() ? Math.min(properties.getRerank().getCandidateThreshold(), defaultThreshold)
				: defaultThreshold;
	}

	/** Number of tables finally returned, i.e. the K of Recall@K. */
	public int effectiveTopK(int defaultTopK) {
		return rerankEnabled() ? properties.getRerank().getTopN() : defaultTopK;
	}

	public List<Document> rerank(String query, List<Document> candidates) {
		if (!rerankEnabled() || candidates.isEmpty()) {
			return candidates;
		}
		int topN = properties.getRerank().getTopN();
		if (candidates.size() <= topN) {
			// nothing would be cut: skip the network call
			return candidates;
		}
		long start = System.nanoTime();
		try {
			List<String> texts = candidates.stream().map(d -> d.getText() == null ? "" : d.getText()).toList();
			List<Reranker.Scored> scored = reranker.rerank(query, texts, topN);
			List<Document> result = new ArrayList<>();
			for (Reranker.Scored s : scored) {
				if (result.size() >= topN) {
					break;
				}
				result.add(candidates.get(s.index()));
			}
			log.debug("Reranked {} table candidates to {} in {} ms", candidates.size(), result.size(),
					(System.nanoTime() - start) / 1_000_000);
			return result;
		}
		catch (Exception e) {
			log.warn("Table rerank failed, keeping vector order: {}", e.getMessage());
			return candidates.subList(0, Math.min(topN, candidates.size()));
		}
	}

}
