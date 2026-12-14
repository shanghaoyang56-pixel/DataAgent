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

import com.alibaba.cloud.ai.dataagent.service.vectorstore.AgentVectorStoreService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.document.Document;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SqlCacheTest {

	private static SqlCacheProperties enabled(boolean semantic) {
		SqlCacheProperties p = new SqlCacheProperties();
		p.setEnabled(true);
		p.getSemantic().setEnabled(semantic);
		return p;
	}

	// ---------- keys ----------

	@Test
	void normalize_ignoresCaseWhitespaceFullWidthAndTrailingPunctuation() {
		assertEquals(SqlCacheKeys.normalize("统计 2025年 发明专利数量？"), SqlCacheKeys.normalize("统计2025年发明专利数量"));
		assertEquals(SqlCacheKeys.normalize("Top５ ＩＰＣ"), SqlCacheKeys.normalize("top5 ipc"));
	}

	@Test
	void exactKey_dependsOnSchemaFingerprint() {
		assertNotEquals(SqlCacheKeys.exactKey("1", "schemaA", "q", "i"),
				SqlCacheKeys.exactKey("1", "schemaB", "q", "i"));
		assertEquals(SqlCacheKeys.exactKey("1", "s", "q ", "i"), SqlCacheKeys.exactKey("1", "s", "q", "i"));
	}

	@Test
	void schemaFingerprint_isStableAcrossMapOrder() {
		Map<String, Object> a = new java.util.LinkedHashMap<>();
		a.put("x", 1);
		a.put("y", List.of("t1", "t2"));
		Map<String, Object> b = new java.util.LinkedHashMap<>();
		b.put("y", List.of("t1", "t2"));
		b.put("x", 1);
		assertEquals(SqlCacheKeys.schemaFingerprint(a), SqlCacheKeys.schemaFingerprint(b));
		assertEquals("none", SqlCacheKeys.schemaFingerprint(null));
	}

	@Test
	void entities_catchWhatEmbeddingsBlur() {
		assertNotEquals(SqlCacheKeys.entities("2024年发明专利数量"), SqlCacheKeys.entities("2025年发明专利数量"));
		assertNotEquals(SqlCacheKeys.entities("去年的缴费总额"), SqlCacheKeys.entities("今年的缴费总额"));
		assertNotEquals(SqlCacheKeys.entities("申请量最多的5个申请人"), SqlCacheKeys.entities("申请量最少的5个申请人"));
		assertNotEquals(SqlCacheKeys.entities("前5名"), SqlCacheKeys.entities("前10名"));
		assertNotEquals(SqlCacheKeys.entities("分类号G06F的专利"), SqlCacheKeys.entities("分类号H04L的专利"));
		assertNotEquals(SqlCacheKeys.entities("申请人为“清华大学”的专利"), SqlCacheKeys.entities("申请人为“北京大学”的专利"));
		assertEquals(SqlCacheKeys.entities("统计2025年的发明专利有多少"), SqlCacheKeys.entities("2025年发明专利一共多少件"));
		assertTrue(SqlCacheKeys.entities("２０２５年").contains("n:2025"));
	}

	// ---------- memory store ----------

	@ParameterizedTest
	@CsvSource(delimiter = '|',
			value = { "销量前五的商品|销量前三的商品", "二〇二五年的订单数|二〇二四年的订单数", "金额大于100的订单|金额小于100的订单", "价格100以上的商品|价格100以下的商品",
					"金额 > 100 的订单|金额 < 100 的订单", "有库存的商品|没有库存的商品", "已完成的订单|未完成的订单", "alice的订单总额|bob的订单总额",
					"近三十天的订单|近七天的订单", "第一季度的销售额|第二季度的销售额" })
	void entities_distinguishNumeralsComparisonsNegationAndNames(String a, String b) {
		assertNotEquals(SqlCacheKeys.entities(a), SqlCacheKeys.entities(b), () -> a + " vs " + b);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "北京的用户数|上海的用户数", "已完成的订单数|已取消的订单数", "电子产品类的商品数|图书类的商品数", "每个用户的订单数|每个商品的订单数",
			"2025年的订单数|2025年的订单金额", "有效专利有多少|失效专利有多少" })
	void sameContent_rejectsQuestionsAboutDifferentThings(String a, String b) {
		assertFalse(SqlCacheKeys.sameContent(a, b), () -> a + " vs " + b);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "统计2025年的发明专利有多少|2025年发明专利一共多少件", "2025年发明专利数量|2025年一共多少件发明专利",
			"请帮我查一下已完成订单的数量|已完成订单有多少笔", "前五名的申请人|前5名的申请人", "列出alice的订单|显示一下alice的订单" })
	void paraphrases_stillShareEntitiesAndContent(String a, String b) {
		assertEquals(SqlCacheKeys.entities(a), SqlCacheKeys.entities(b), () -> a + " vs " + b);
		assertTrue(SqlCacheKeys.sameContent(a, b), () -> a + " vs " + b);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "前五|前5", "二〇二五年|2025年", "三十天|30天", "一百零五个|105个", "两年|2年", "第十二名|第12名",
			"三月|3月", "一共|一共", "统一|统一", "十分重要|十分重要", "5万元|5万元", "一万二千个|12000个" })
	void arabicNumerals(String chinese, String expected) {
		assertEquals(expected, SqlCacheKeys.arabicNumerals(chinese));
	}

	@Test
	void memoryStore_expiresAndEvictsLeastRecentlyUsed() {
		MutableClock clock = new MutableClock();
		MemorySqlCacheStore store = new MemorySqlCacheStore(2, clock);
		store.put("a", "A", Duration.ofSeconds(10));
		store.put("b", "B", Duration.ofSeconds(10));
		store.get("a");
		store.put("c", "C", Duration.ofSeconds(10));
		assertEquals(Optional.empty(), store.get("b"), "b was least recently used");
		assertEquals(Optional.of("A"), store.get("a"));
		clock.advance(Duration.ofSeconds(11));
		assertEquals(Optional.empty(), store.get("a"), "expired");
	}

	// ---------- service ----------

	@Test
	void disabled_isNoOp() {
		AgentVectorStoreService vs = mock(AgentVectorStoreService.class);
		SqlCacheService cache = new SqlCacheService(new SqlCacheProperties(), new MemorySqlCacheStore(8), vs);
		cache.store("1", "s", "q", "i", "SELECT 1");
		assertEquals(Optional.empty(), cache.lookup("1", "s", "q", "i"));
		verify(vs, never()).addDocuments(anyString(), any());
	}

	@Test
	void exact_hitAfterStore_missOnDifferentSchema() {
		SqlCacheService cache = new SqlCacheService(enabled(false), new MemorySqlCacheStore(8), null);
		cache.store("1", "s1", "2025年发明专利数量", "统计数量", "SELECT COUNT(*) FROM patent");
		Optional<SqlCacheService.Hit> hit = cache.lookup("1", "s1", "2025年 发明专利数量？", "统计数量");
		assertEquals("SELECT COUNT(*) FROM patent", hit.orElseThrow().sql());
		assertEquals(SqlCacheService.Level.EXACT, hit.get().level());
		assertTrue(cache.lookup("1", "s2", "2025年发明专利数量", "统计数量").isEmpty());
		assertEquals(1, cache.stats().exactHits());
		assertEquals(1, cache.stats().misses());
		assertEquals(0.5, cache.stats().hitRate());
	}

	@Test
	void semantic_hitWhenEntitiesMatch_rejectedWhenTheyDiffer() {
		AgentVectorStoreService vs = mock(AgentVectorStoreService.class);
		String storedText = SqlCacheKeys.semanticText("2025年发明专利数量", "统计数量");
		Document cached = Document.builder()
			.text(storedText)
			.metadata(Map.of(SqlCacheService.META_SQL, "SELECT COUNT(*) FROM patent WHERE y=2025",
					SqlCacheService.META_ENTITIES, SqlCacheKeys.joinEntities(SqlCacheKeys.entities(storedText))))
			.score(0.97)
			.build();
		when(vs.similaritySearch(anyString(), any(), anyInt(), anyDouble())).thenReturn(List.of(cached));
		SqlCacheService cache = new SqlCacheService(enabled(true), new MemorySqlCacheStore(8), vs);

		Optional<SqlCacheService.Hit> same = cache.lookup("1", "s", "2025年一共多少件发明专利", "统计数量");
		assertEquals(SqlCacheService.Level.SEMANTIC, same.orElseThrow().level());
		assertEquals(0.97, same.get().similarity());

		Optional<SqlCacheService.Hit> otherYear = cache.lookup("1", "s", "2024年一共多少件发明专利", "统计数量");
		assertTrue(otherYear.isEmpty(), "different year must not reuse the SQL");
		assertEquals(1, cache.stats().semanticHits());
		assertEquals(1, cache.stats().semanticRejected());
	}

	@Test
	void semantic_rejectsDifferentContent_andFallsThroughToNextCandidate() {
		AgentVectorStoreService vs = mock(AgentVectorStoreService.class);
		Document beijing = cachedDoc("北京的用户数", "SELECT COUNT(*) FROM users WHERE city='北京'", 0.98);
		Document shanghai = cachedDoc("上海有多少用户", "SELECT COUNT(*) FROM users WHERE city='上海'", 0.96);
		when(vs.similaritySearch(anyString(), any(), eq(SqlCacheService.SEMANTIC_CANDIDATES), anyDouble()))
			.thenReturn(List.of(beijing, shanghai));
		SqlCacheService cache = new SqlCacheService(enabled(true), new MemorySqlCacheStore(8), vs);

		Optional<SqlCacheService.Hit> hit = cache.lookup("1", "s", "上海的用户数", "统计用户数");
		assertEquals("SELECT COUNT(*) FROM users WHERE city='上海'", hit.orElseThrow().sql());
		assertEquals(0, cache.stats().semanticRejected());

		assertTrue(cache.lookup("1", "s", "广州的用户数", "统计用户数").isEmpty());
		assertEquals(1, cache.stats().semanticRejected());
	}

	@Test
	void semantic_storesTheUserQuestionForTheContentCheck() {
		AgentVectorStoreService vs = mock(AgentVectorStoreService.class);
		SqlCacheService cache = new SqlCacheService(enabled(true), new MemorySqlCacheStore(8), vs);
		cache.store("7", "fp", "上海的用户数", "统计上海用户数", "SELECT 1");
		verify(vs).addDocuments(eq("7"), org.mockito.ArgumentMatchers
			.argThat(docs -> "上海的用户数".equals(docs.get(0).getMetadata().get(SqlCacheService.META_QUERY))));
	}

	private static Document cachedDoc(String query, String sql, double score) {
		return Document.builder()
			.text(SqlCacheKeys.semanticText(query, "统计用户数"))
			.metadata(Map.of(SqlCacheService.META_SQL, sql, SqlCacheService.META_QUERY, query))
			.score(score)
			.build();
	}

	@Test
	void semantic_storeWritesOnceWithAgentAndSchemaMetadata() {
		AgentVectorStoreService vs = mock(AgentVectorStoreService.class);
		SqlCacheService cache = new SqlCacheService(enabled(true), new MemorySqlCacheStore(8), vs);
		cache.store("7", "fp", "q", "i", "SELECT 1");
		cache.store("7", "fp", "q", "i", "SELECT 1");
		verify(vs, org.mockito.Mockito.times(1)).addDocuments(eq("7"), org.mockito.ArgumentMatchers.argThat(docs -> {
			Map<String, Object> m = docs.get(0).getMetadata();
			return "7".equals(m.get("agentId")) && "fp".equals(m.get(SqlCacheService.META_SCHEMA))
					&& SqlCacheService.VECTOR_TYPE_SQL_CACHE.equals(m.get("vectorType"));
		}));
	}

	@Test
	void storeFailure_neverPropagates() {
		SqlCacheStore broken = new SqlCacheStore() {
			@Override
			public Optional<String> get(String key) {
				throw new IllegalStateException("redis down");
			}

			@Override
			public void put(String key, String sql, Duration ttl) {
				throw new IllegalStateException("redis down");
			}
		};
		SqlCacheService cache = new SqlCacheService(enabled(false), broken, null);
		cache.store("1", "s", "q", "i", "SELECT 1");
		assertTrue(cache.lookup("1", "s", "q", "i").isEmpty());
		assertEquals(2, cache.stats().errors());
	}

	@Test
	void statsMinus() {
		SqlCacheService.Stats before = new SqlCacheService.Stats(1, 1, 0, 2, 3, 0);
		SqlCacheService.Stats after = new SqlCacheService.Stats(4, 2, 1, 3, 5, 0);
		assertEquals(new SqlCacheService.Stats(3, 1, 1, 1, 2, 0), after.minus(before));
		assertEquals(0.8, after.minus(before).hitRate());
	}

	private static final class MutableClock extends Clock {

		private Instant now = Instant.parse("2026-12-01T00:00:00Z");

		void advance(Duration d) {
			now = now.plus(d);
		}

		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}

	}

}
