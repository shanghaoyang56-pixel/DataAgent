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

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * SQL cache settings, under {@code spring.ai.alibaba.data-agent.sql-cache}. Off by
 * default.
 */
@Data
@Component
@ConfigurationProperties(prefix = "spring.ai.alibaba.data-agent.sql-cache")
public class SqlCacheProperties {

	private boolean enabled = false;

	/** Where exact-match entries live. */
	private Store store = Store.MEMORY;

	/** Lifetime of an entry; schema changes invalidate entries independently of this. */
	private Duration ttl = Duration.ofDays(7);

	/** MEMORY store: maximum entries, least recently used evicted first. */
	private int memoryMaxEntries = 10_000;

	private Redis redis = new Redis();

	private Semantic semantic = new Semantic();

	public enum Store {

		MEMORY, REDIS

	}

	@Data
	public static class Redis {

		private String host = "localhost";

		private int port = 6379;

		private String password;

		private int database = 0;

		private String keyPrefix = "dataagent:sqlcache:";

	}

	@Data
	public static class Semantic {

		/** Second level: reuse SQL of a sufficiently similar earlier question. */
		private boolean enabled = false;

		/** Minimum vector similarity for a semantic candidate. */
		private double threshold = 0.95;

	}

}
