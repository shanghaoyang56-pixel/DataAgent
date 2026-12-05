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

import com.alibaba.cloud.ai.dataagent.bo.DbConfigBO;
import com.alibaba.cloud.ai.dataagent.mapper.AgentDatasourceMapper;
import com.alibaba.cloud.ai.dataagent.mapper.AgentDatasourceTablesMapper;
import com.alibaba.druid.DbType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Resolves the agent-specific context (dialect, schema, selected tables) and runs
 * {@link SqlGuard} on a generated statement.
 */
@Slf4j
@Service
public class SqlGuardService {

	private final SqlGuardProperties properties;

	private final AgentDatasourceMapper agentDatasourceMapper;

	private final AgentDatasourceTablesMapper agentDatasourceTablesMapper;

	private final SqlGuard guard;

	public SqlGuardService(SqlGuardProperties properties, AgentDatasourceMapper agentDatasourceMapper,
			AgentDatasourceTablesMapper agentDatasourceTablesMapper) {
		this.properties = properties;
		this.agentDatasourceMapper = agentDatasourceMapper;
		this.agentDatasourceTablesMapper = agentDatasourceTablesMapper;
		Set<String> functions = new HashSet<>(SqlGuard.DEFAULT_BLOCKED_FUNCTIONS);
		functions.addAll(properties.getExtraBlockedFunctions());
		Set<String> schemas = new HashSet<>(SqlGuard.DEFAULT_BLOCKED_SCHEMAS);
		schemas.addAll(properties.getExtraBlockedSchemas());
		this.guard = new SqlGuard(functions, schemas);
	}

	public SqlGuardResult check(String sql, Long agentId, DbConfigBO dbConfig) {
		if (!properties.isEnabled()) {
			return SqlGuardResult.allow();
		}
		DbType dbType = toDbType(dbConfig);
		Set<String> allowedTables = properties.isTableWhitelist() ? selectedTables(agentId) : Set.of();
		SqlGuardResult result = guard.check(sql, dbType, dbConfig.getSchema(), allowedTables);
		if (!result.allowed()) {
			log.warn("SQL rejected by guard: agent={}, rule={}, reason={}, sql={}", agentId, result.rule(),
					result.reason(), sql);
		}
		return result;
	}

	private Set<String> selectedTables(Long agentId) {
		Integer datasourceId = agentDatasourceMapper.selectActiveDatasourceIdByAgentId(agentId);
		if (datasourceId == null) {
			return Set.of();
		}
		List<String> tables = agentDatasourceTablesMapper.getSelectedTablesByDatasourceId(datasourceId);
		if (tables == null || tables.isEmpty()) {
			log.debug("No tables selected for datasource {}, table allow-list skipped", datasourceId);
			return Set.of();
		}
		return new HashSet<>(tables);
	}

	static DbType toDbType(DbConfigBO dbConfig) {
		String dialect = dbConfig.getDialectType() == null ? "" : dbConfig.getDialectType().toLowerCase(Locale.ROOT);
		return switch (dialect) {
			case "mysql" -> DbType.mysql;
			case "postgresql" -> DbType.postgresql;
			case "h2" -> DbType.h2;
			case "dameng" -> DbType.dm;
			case "sqlserver" -> DbType.sqlserver;
			case "oracle" -> DbType.oracle;
			case "hive" -> DbType.hive;
			default -> {
				log.warn("Unknown dialect '{}', parsing SQL as MySQL", dbConfig.getDialectType());
				yield DbType.mysql;
			}
		};
	}

}
