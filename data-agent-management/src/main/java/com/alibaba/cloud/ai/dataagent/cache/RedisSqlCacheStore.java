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

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Optional;

/**
 * Redis-backed store: shared by all instances and survives restarts. Expiry is handled by
 * Redis ({@code SET key value EX ttl}).
 */
public class RedisSqlCacheStore implements SqlCacheStore {

	private final StringRedisTemplate redis;

	private final String keyPrefix;

	public RedisSqlCacheStore(StringRedisTemplate redis, String keyPrefix) {
		this.redis = redis;
		this.keyPrefix = keyPrefix;
	}

	@Override
	public Optional<String> get(String key) {
		return Optional.ofNullable(redis.opsForValue().get(keyPrefix + key));
	}

	@Override
	public void put(String key, String sql, Duration ttl) {
		redis.opsForValue().set(keyPrefix + key, sql, ttl);
	}

}
