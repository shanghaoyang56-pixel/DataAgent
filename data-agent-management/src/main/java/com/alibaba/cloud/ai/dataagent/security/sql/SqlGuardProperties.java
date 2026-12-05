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
package com.alibaba.cloud.ai.dataagent.security.sql;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings of the SQL guard, under {@code spring.ai.alibaba.data-agent.sql-guard}.
 */
@Data
@Component
@ConfigurationProperties(prefix = "spring.ai.alibaba.data-agent.sql-guard")
public class SqlGuardProperties {

	/** Check every generated SQL before execution. */
	private boolean enabled = true;

	/**
	 * Restrict queries to the tables selected for the agent's datasource. When no table
	 * is selected the allow-list is skipped and only schema rules apply.
	 */
	private boolean tableWhitelist = true;

	/** Functions to block in addition to {@link SqlGuard#DEFAULT_BLOCKED_FUNCTIONS}. */
	private List<String> extraBlockedFunctions = new ArrayList<>();

	/** Schemas to block in addition to {@link SqlGuard#DEFAULT_BLOCKED_SCHEMAS}. */
	private List<String> extraBlockedSchemas = new ArrayList<>();

}
