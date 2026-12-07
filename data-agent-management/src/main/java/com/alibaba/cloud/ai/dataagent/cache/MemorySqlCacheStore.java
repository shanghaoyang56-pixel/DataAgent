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

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * In-process LRU store with per-entry expiry. Good for a single instance and for
 * evaluation; entries are lost on restart and not shared between instances.
 */
public class MemorySqlCacheStore implements SqlCacheStore {

	private final Map<String, CachedSql> entries;

	private final Clock clock;

	public MemorySqlCacheStore(int maxEntries) {
		this(maxEntries, Clock.systemUTC());
	}

	MemorySqlCacheStore(int maxEntries, Clock clock) {
		this.clock = clock;
		this.entries = new LinkedHashMap<>(16, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, CachedSql> eldest) {
				return size() > maxEntries;
			}
		};
	}

	@Override
	public synchronized Optional<String> get(String key) {
		CachedSql entry = entries.get(key);
		if (entry == null) {
			return Optional.empty();
		}
		if (clock.millis() >= entry.expiresAtMillis()) {
			entries.remove(key);
			return Optional.empty();
		}
		return Optional.of(entry.sql());
	}

	@Override
	public synchronized void put(String key, String sql, Duration ttl) {
		entries.put(key, new CachedSql(sql, clock.millis() + ttl.toMillis()));
	}

	synchronized int size() {
		return entries.size();
	}

	private record CachedSql(String sql, long expiresAtMillis) {

	}

}
