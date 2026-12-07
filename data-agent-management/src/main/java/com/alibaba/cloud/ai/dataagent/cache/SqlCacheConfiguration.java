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

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Builds the {@link SqlCacheStore}. Redis is wired here rather than through Spring Boot's
 * auto-configuration, so that the application never needs a Redis server unless
 * {@code sql-cache.store=REDIS} is chosen.
 */
@Slf4j
@Configuration
public class SqlCacheConfiguration {

	@Bean
	public SqlCacheStore sqlCacheStore(SqlCacheProperties properties) {
		if (properties.getStore() == SqlCacheProperties.Store.REDIS) {
			SqlCacheProperties.Redis cfg = properties.getRedis();
			RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration(cfg.getHost(), cfg.getPort());
			standalone.setDatabase(cfg.getDatabase());
			if (cfg.getPassword() != null && !cfg.getPassword().isBlank()) {
				standalone.setPassword(cfg.getPassword());
			}
			LettuceConnectionFactory factory = new LettuceConnectionFactory(standalone);
			factory.afterPropertiesSet();
			factory.start();
			log.info("SQL cache uses Redis at {}:{}/{}", cfg.getHost(), cfg.getPort(), cfg.getDatabase());
			return new RedisSqlCacheStore(new StringRedisTemplate(factory), cfg.getKeyPrefix());
		}
		return new MemorySqlCacheStore(properties.getMemoryMaxEntries());
	}

}
