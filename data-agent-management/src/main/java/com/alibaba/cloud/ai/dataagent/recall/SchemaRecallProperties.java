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

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Table recall settings, under {@code spring.ai.alibaba.data-agent.schema-recall}.
 *
 * <p>
 * Defaults reproduce the upstream behaviour exactly (comment-only table text, no rerank),
 * so a baseline can be measured before switching anything on.
 */
@Data
@Component
@ConfigurationProperties(prefix = "spring.ai.alibaba.data-agent.schema-recall")
public class SchemaRecallProperties {

	/**
	 * What text of a table is embedded. Changing it requires re-initializing the
	 * datasource.
	 */
	private TableDocMode tableDocMode = TableDocMode.COMMENT;

	/** ENRICHED mode: at most this many columns are listed (primary keys first). */
	private int tableDocMaxColumns = 30;

	/** ENRICHED mode: upper bound on the text length; the column list is cut first. */
	private int tableDocMaxChars = 1000;

	private Rerank rerank = new Rerank();

	public enum TableDocMode {

		/** Upstream: the table comment, or the table name when there is no comment. */
		COMMENT,
		/** Table name + comment + column names with their comments. */
		ENRICHED

	}

	@Data
	public static class Rerank {

		/** Re-score recalled tables with a cross-encoder before they reach the prompt. */
		private boolean enabled = false;

		/** Candidates fetched from the vector store before reranking. */
		private int candidateTopK = 20;

		/** Similarity threshold for candidates; lower than the normal one on purpose. */
		private double candidateThreshold = 0.1;

		/** Tables kept after reranking. */
		private int topN = 8;

		/** DashScope native text-rerank endpoint; depends on region and workspace. */
		private String endpoint = "https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank";

		/** gte-rerank-v2 (Beijing) or qwen3-rerank (Singapore). */
		private String model = "gte-rerank-v2";

		private String apiKey;

		/** Request timeout; on timeout or error the vector order is kept. */
		private int timeoutMs = 3000;

	}

}
