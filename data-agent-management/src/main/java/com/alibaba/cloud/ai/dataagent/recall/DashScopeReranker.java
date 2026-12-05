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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@link Reranker} backed by the DashScope (Model Studio) native text-rerank API.
 *
 * <pre>
 * POST {endpoint}
 * {"model":"gte-rerank-v2","input":{"query":"...","documents":["...","..."]},
 *  "parameters":{"top_n":8,"return_documents":false}}
 * -&gt; {"output":{"results":[{"index":0,"relevance_score":0.93}, ...]}, "usage":{...}}
 * </pre>
 */
@Component
public class DashScopeReranker implements Reranker {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final SchemaRecallProperties properties;

	public DashScopeReranker(SchemaRecallProperties properties) {
		this.properties = properties;
	}

	@Override
	public List<Scored> rerank(String query, List<String> documents, int topN) throws Exception {
		SchemaRecallProperties.Rerank cfg = properties.getRerank();
		if (cfg.getApiKey() == null || cfg.getApiKey().isBlank()) {
			throw new IllegalStateException("schema-recall.rerank.api-key is not set");
		}
		Map<String, Object> body = Map.of("model", cfg.getModel(), "input",
				Map.of("query", query, "documents", documents), "parameters",
				Map.of("top_n", Math.min(topN, documents.size()), "return_documents", false));
		String response = client(cfg).post()
			.uri(cfg.getEndpoint())
			.header("Authorization", "Bearer " + cfg.getApiKey())
			.contentType(MediaType.APPLICATION_JSON)
			.body(MAPPER.writeValueAsString(body))
			.retrieve()
			.body(String.class);
		return parse(response, documents.size());
	}

	static List<Scored> parse(String response, int documentCount) throws Exception {
		JsonNode root = MAPPER.readTree(response);
		JsonNode results = root.path("output").path("results");
		if (!results.isArray()) {
			String code = root.path("code").asText("");
			String message = root.path("message").asText(response);
			throw new IllegalStateException("rerank failed: " + code + " " + message);
		}
		List<Scored> scored = new ArrayList<>();
		for (JsonNode r : results) {
			int index = r.path("index").asInt(-1);
			if (index < 0 || index >= documentCount) {
				throw new IllegalStateException("rerank returned index out of range: " + index);
			}
			scored.add(new Scored(index, r.path("relevance_score").asDouble()));
		}
		scored.sort((a, b) -> Double.compare(b.score(), a.score()));
		return scored;
	}

	private RestClient client(SchemaRecallProperties.Rerank cfg) {
		Duration timeout = Duration.ofMillis(cfg.getTimeoutMs());
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().connectTimeout(timeout).build());
		factory.setReadTimeout(timeout);
		return RestClient.builder().requestFactory(factory).build();
	}

}
