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

import com.alibaba.cloud.ai.dataagent.constant.Constant;
import com.alibaba.cloud.ai.dataagent.constant.DocumentMetadataConstant;
import com.alibaba.cloud.ai.dataagent.service.vectorstore.AgentVectorStoreService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Two-level cache of generated SQL.
 *
 * <ol>
 * <li><b>Exact</b>: same agent, same recalled schema, same normalized question and plan
 * step instruction. Stored in a {@link SqlCacheStore} (memory or Redis).</li>
 * <li><b>Semantic</b> (optional): the most similar earlier question for the same agent
 * and schema, if its similarity is at least the threshold <i>and</i> both questions
 * contain the same numbers, quoted values, codes and answer-changing words (see
 * {@link SqlCacheKeys#entities}). Stored in the existing vector store.</li>
 * </ol>
 * Only SQL that has been executed successfully is written; a failure in the cache never
 * fails the request.
 */
@Slf4j
@Service
public class SqlCacheService {

	/** vectorType of semantic cache documents in the shared vector store. */
	public static final String VECTOR_TYPE_SQL_CACHE = "sqlCache";

	static final String META_SCHEMA = "schemaFingerprint";

	static final String META_SQL = "sql";

	static final String META_ENTITIES = "entities";

	static final String META_EXACT_KEY = "exactKey";

	/**
	 * The user's question as asked; entries written before it existed fall back to the
	 * text.
	 */
	static final String META_QUERY = "query";

	/**
	 * Candidates examined per semantic lookup; the first that passes both checks wins.
	 */
	static final int SEMANTIC_CANDIDATES = 3;

	private final SqlCacheProperties properties;

	private final SqlCacheStore store;

	private final AgentVectorStoreService vectorStore;

	private final AtomicLong exactHits = new AtomicLong();

	private final AtomicLong semanticHits = new AtomicLong();

	private final AtomicLong semanticRejected = new AtomicLong();

	private final AtomicLong misses = new AtomicLong();

	private final AtomicLong writes = new AtomicLong();

	private final AtomicLong errors = new AtomicLong();

	public SqlCacheService(SqlCacheProperties properties, SqlCacheStore store, AgentVectorStoreService vectorStore) {
		this.properties = properties;
		this.store = store;
		this.vectorStore = vectorStore;
	}

	public boolean enabled() {
		return properties.isEnabled();
	}

	public Optional<Hit> lookup(String agentId, String schemaFingerprint, String query, String instruction) {
		if (!enabled()) {
			return Optional.empty();
		}
		try {
			String key = SqlCacheKeys.exactKey(agentId, schemaFingerprint, query, instruction);
			Optional<String> exact = store.get(key);
			if (exact.isPresent()) {
				exactHits.incrementAndGet();
				return Optional.of(new Hit(exact.get(), Level.EXACT, 1.0));
			}
			if (properties.getSemantic().isEnabled()) {
				Optional<Hit> semantic = semanticLookup(agentId, schemaFingerprint, query, instruction);
				if (semantic.isPresent()) {
					semanticHits.incrementAndGet();
					return semantic;
				}
			}
			misses.incrementAndGet();
			return Optional.empty();
		}
		catch (Exception e) {
			errors.incrementAndGet();
			log.warn("SQL cache lookup failed, generating normally: {}", e.getMessage());
			return Optional.empty();
		}
	}

	public void store(String agentId, String schemaFingerprint, String query, String instruction, String sql) {
		if (!enabled() || sql == null || sql.isBlank()) {
			return;
		}
		try {
			String key = SqlCacheKeys.exactKey(agentId, schemaFingerprint, query, instruction);
			boolean known = store.get(key).isPresent();
			store.put(key, sql, properties.getTtl());
			if (!known && properties.getSemantic().isEnabled()) {
				Map<String, Object> metadata = new HashMap<>();
				metadata.put(Constant.AGENT_ID, agentId);
				metadata.put(DocumentMetadataConstant.VECTOR_TYPE, VECTOR_TYPE_SQL_CACHE);
				metadata.put(META_SCHEMA, schemaFingerprint);
				metadata.put(META_SQL, sql);
				metadata.put(META_ENTITIES, SqlCacheKeys
					.joinEntities(SqlCacheKeys.entities(SqlCacheKeys.semanticText(query, instruction))));
				metadata.put(META_EXACT_KEY, key);
				metadata.put(META_QUERY, query == null ? "" : query);
				vectorStore.addDocuments(agentId,
						List.of(new Document(SqlCacheKeys.semanticText(query, instruction), metadata)));
			}
			writes.incrementAndGet();
		}
		catch (Exception e) {
			errors.incrementAndGet();
			log.warn("SQL cache write failed: {}", e.getMessage());
		}
	}

	private Optional<Hit> semanticLookup(String agentId, String schemaFingerprint, String query, String instruction) {
		String text = SqlCacheKeys.semanticText(query, instruction);
		FilterExpressionBuilder b = new FilterExpressionBuilder();
		Filter.Expression filter = b
			.and(b.and(b.eq(Constant.AGENT_ID, agentId),
					b.eq(DocumentMetadataConstant.VECTOR_TYPE, VECTOR_TYPE_SQL_CACHE)),
					b.eq(META_SCHEMA, schemaFingerprint))
			.build();
		List<Document> candidates = vectorStore.similaritySearch(text, filter, SEMANTIC_CANDIDATES,
				properties.getSemantic().getThreshold());
		String currentEntities = SqlCacheKeys.joinEntities(SqlCacheKeys.entities(text));
		boolean rejectedAny = false;
		for (Document candidate : candidates) {
			Object sql = candidate.getMetadata().get(META_SQL);
			if (sql == null || sql.toString().isBlank()) {
				continue;
			}
			String cachedEntities = cachedEntities(candidate);
			if (!cachedEntities.equals(currentEntities)) {
				rejectedAny = true;
				log.debug("Semantic cache candidate rejected: entities differ ({} vs {})", cachedEntities,
						currentEntities);
				continue;
			}
			String cachedQuery = cachedQuery(candidate);
			if (!SqlCacheKeys.sameContent(query, cachedQuery)) {
				rejectedAny = true;
				log.debug("Semantic cache candidate rejected: content differs ('{}' vs '{}')", query, cachedQuery);
				continue;
			}
			double score = candidate.getScore() == null ? 0 : candidate.getScore();
			return Optional.of(new Hit(sql.toString(), Level.SEMANTIC, score));
		}
		if (rejectedAny) {
			semanticRejected.incrementAndGet();
		}
		return Optional.empty();
	}

	/**
	 * Entities of a cached entry, recomputed from its text so that entries written under
	 * older extraction rules are held to the current ones.
	 */
	private static String cachedEntities(Document candidate) {
		if (candidate.getText() != null) {
			return SqlCacheKeys.joinEntities(SqlCacheKeys.entities(candidate.getText()));
		}
		return String.valueOf(candidate.getMetadata().getOrDefault(META_ENTITIES, ""));
	}

	/** The cached user question; older entries hold it as the first line of the text. */
	private static String cachedQuery(Document candidate) {
		Object query = candidate.getMetadata().get(META_QUERY);
		if (query != null) {
			return query.toString();
		}
		String text = candidate.getText() == null ? "" : candidate.getText();
		int newline = text.indexOf('\n');
		return newline < 0 ? text : text.substring(0, newline);
	}

	public Stats stats() {
		return new Stats(exactHits.get(), semanticHits.get(), semanticRejected.get(), misses.get(), writes.get(),
				errors.get());
	}

	public enum Level {

		EXACT, SEMANTIC

	}

	/**
	 * @param sql cached SQL
	 * @param level which level matched
	 * @param similarity 1.0 for exact hits, the vector score for semantic hits
	 */
	public record Hit(String sql, Level level, double similarity) {

	}

	/**
	 * Counters since start-up; take two snapshots and subtract to measure one run.
	 *
	 * @param semanticRejected semantic candidates above the threshold that were refused
	 * because their entities differed, i.e. avoided wrong hits
	 */
	public record Stats(long exactHits, long semanticHits, long semanticRejected, long misses, long writes,
			long errors) {

		public Stats minus(Stats before) {
			return new Stats(exactHits - before.exactHits, semanticHits - before.semanticHits,
					semanticRejected - before.semanticRejected, misses - before.misses, writes - before.writes,
					errors - before.errors);
		}

		public double hitRate() {
			long lookups = exactHits + semanticHits + misses;
			return lookups == 0 ? 0 : Math.round((exactHits + semanticHits) * 10000.0 / lookups) / 10000.0;
		}

	}

}
