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

import com.alibaba.druid.DbType;
import com.alibaba.druid.sql.SQLUtils;
import com.alibaba.druid.sql.ast.SQLExpr;
import com.alibaba.druid.sql.ast.SQLStatement;
import com.alibaba.druid.sql.ast.expr.SQLIdentifierExpr;
import com.alibaba.druid.sql.ast.expr.SQLMethodInvokeExpr;
import com.alibaba.druid.sql.ast.expr.SQLPropertyExpr;
import com.alibaba.druid.sql.ast.statement.SQLExprTableSource;
import com.alibaba.druid.sql.ast.statement.SQLSelectQueryBlock;
import com.alibaba.druid.sql.ast.statement.SQLSelectStatement;
import com.alibaba.druid.sql.ast.statement.SQLWithSubqueryClause;
import com.alibaba.druid.sql.dialect.mysql.ast.statement.MySqlSelectQueryBlock;
import com.alibaba.druid.sql.dialect.postgresql.ast.stmt.PGSelectQueryBlock;
import com.alibaba.druid.sql.visitor.SQLASTVisitorAdapter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Application-level allow-list check run on model-generated SQL before it reaches the
 * business database. The SQL is parsed into a Druid AST and must satisfy every rule:
 * <ol>
 * <li>exactly one statement (no {@code ; DROP TABLE ...} piggy-backing);</li>
 * <li>the statement is a SELECT (no DML, DDL, SHOW, CALL, SET ...);</li>
 * <li>no {@code SELECT ... INTO} (file or table writes) and no locking read
 * ({@code FOR UPDATE}, {@code FOR SHARE}, {@code LOCK IN SHARE MODE}) on a business
 * database;</li>
 * <li>no blocked functions (time-based probing such as {@code SLEEP}, file and network
 * access such as {@code LOAD_FILE}, {@code xp_cmdshell});</li>
 * <li>no table in a system schema, no table qualified with a schema other than the
 * datasource's own, no three-part {@code catalog.schema.table} name, and, when an
 * allow-list is given, only tables on it;</li>
 * <li>every table reference has a recognised form (a name, a qualified name or a function
 * call); anything else, such as an Oracle {@code table@dblink}, is rejected.</li>
 * </ol>
 * Anything that cannot be parsed or walked is rejected: a safety check fails closed.
 *
 * <p>
 * This complements, and does not replace, a read-only database account: the AST check
 * explains rejections to the user and stops obviously bad statements early, while the
 * database privilege still holds if a parser gap lets something through.
 */
public class SqlGuard {

	/** Functions blocked in every dialect, compared case-insensitively. */
	public static final Set<String> DEFAULT_BLOCKED_FUNCTIONS = Set.of(
			// time-based probing / denial of service
			"sleep", "benchmark", "pg_sleep", "pg_sleep_for", "pg_sleep_until", "dbms_lock.sleep", "get_lock",
			// file system access
			"load_file", "pg_read_file", "pg_read_binary_file", "pg_ls_dir", "pg_stat_file", "lo_import", "lo_export",
			"utl_file.fopen",
			// network and command execution
			"dblink", "dblink_exec", "utl_http.request", "xp_cmdshell", "openrowset", "opendatasource", "openquery",
			"sys_exec", "sys_eval");

	/** Schemas that hold server metadata, credentials or configuration. */
	public static final Set<String> DEFAULT_BLOCKED_SCHEMAS = Set.of("information_schema", "mysql",
			"performance_schema", "sys", "pg_catalog", "master", "msdb", "sysibm");

	private final Set<String> blockedFunctions;

	private final Set<String> blockedSchemas;

	public SqlGuard() {
		this(DEFAULT_BLOCKED_FUNCTIONS, DEFAULT_BLOCKED_SCHEMAS);
	}

	public SqlGuard(Set<String> blockedFunctions, Set<String> blockedSchemas) {
		this.blockedFunctions = lower(blockedFunctions);
		this.blockedSchemas = lower(blockedSchemas);
	}

	/**
	 * Checks one SQL string.
	 * @param sql model-generated SQL
	 * @param dbType dialect used to parse it
	 * @param currentSchema schema (or database) the datasource is bound to; tables
	 * qualified with any other schema are rejected; may be null
	 * @param allowedTables tables the agent may read; empty means no table allow-list
	 * (system schemas and other schemas are still rejected)
	 * @return the verdict
	 */
	public SqlGuardResult check(String sql, DbType dbType, String currentSchema, Set<String> allowedTables) {
		if (sql == null || sql.isBlank()) {
			return SqlGuardResult.reject("empty", "SQL 为空");
		}
		List<SQLStatement> statements;
		try {
			statements = SQLUtils.parseStatements(sql, dbType);
		}
		catch (Exception e) {
			return SqlGuardResult.reject("parse_error", "SQL 无法解析，按安全策略拒绝执行：" + firstLine(e.getMessage()));
		}
		if (statements.size() != 1) {
			return SqlGuardResult.reject("multi_statement", "只允许执行单条语句，检测到 " + statements.size() + " 条");
		}
		SQLStatement statement = statements.get(0);
		if (!(statement instanceof SQLSelectStatement)) {
			return SqlGuardResult.reject("not_select", "只允许 SELECT 查询，检测到 " + statementKind(statement) + " 语句");
		}

		PolicyVisitor visitor = new PolicyVisitor();
		try {
			statement.accept(visitor);
		}
		catch (RuntimeException e) {
			// Some dialect-specific nodes only accept their own dialect's visitor (e.g.
			// SQL Server "db..table" throws ClassCastException). A statement the guard
			// cannot fully inspect is not executed.
			return SqlGuardResult.reject("unsupported_syntax",
					"SQL 包含安全校验无法检查的语法，按安全策略拒绝执行：" + firstLine(e.getMessage()));
		}
		if (visitor.violation != null) {
			return visitor.violation;
		}
		return checkTables(visitor.tables, visitor.cteNames, currentSchema, lower(allowedTables));
	}

	private SqlGuardResult checkTables(List<TableRef> tables, Set<String> cteNames, String currentSchema,
			Set<String> allowedTables) {
		String schema = currentSchema == null ? null : normalize(currentSchema);
		for (TableRef table : tables) {
			for (String part : table.qualifiers()) {
				if (blockedSchemas.contains(part)) {
					return SqlGuardResult.reject("system_schema", "禁止访问系统库 " + part);
				}
			}
			if (table.qualifiers().size() > 1) {
				// catalog.schema.table addresses another database on the same server; the
				// datasource is bound to one database, so such names are never needed.
				return SqlGuardResult.reject("cross_schema",
						"禁止跨库访问：不允许使用 库.模式.表 形式的三段式表名 " + String.join(".", table.qualifiers()) + "." + table.name());
			}
			if (table.schema() != null) {
				if (schema != null && !schema.equals(table.schema())) {
					return SqlGuardResult.reject("cross_schema",
							"禁止跨库访问：" + table.schema() + "." + table.name() + " 不属于当前数据源 " + schema);
				}
			}
			if (table.schema() == null && cteNames.contains(table.name())) {
				continue;
			}
			if (!allowedTables.isEmpty() && !allowedTables.contains(table.name())) {
				return SqlGuardResult.reject("table_not_allowed", "表 " + table.name() + " 不在该智能体的可用表范围内");
			}
		}
		return SqlGuardResult.allow();
	}

	private final class PolicyVisitor extends SQLASTVisitorAdapter {

		private final List<TableRef> tables = new ArrayList<>();

		private final Set<String> cteNames = new HashSet<>();

		private SqlGuardResult violation;

		@Override
		public boolean visit(SQLSelectQueryBlock x) {
			if (x.getInto() != null) {
				fail("select_into", "禁止 SELECT ... INTO（写文件或写表）");
			}
			if (isLockingRead(x)) {
				fail("locking_read", "禁止加锁读取（FOR UPDATE / FOR SHARE / LOCK IN SHARE MODE）");
			}
			return violation == null;
		}

		@Override
		public boolean visit(SQLWithSubqueryClause.Entry x) {
			if (x.getAlias() != null) {
				cteNames.add(normalize(x.getAlias()));
			}
			return violation == null;
		}

		@Override
		public boolean visit(SQLMethodInvokeExpr x) {
			String name = normalize(x.getMethodName());
			String qualified = x.getOwner() == null ? name : normalize(x.getOwner().toString()) + "." + name;
			if (blockedFunctions.contains(name) || blockedFunctions.contains(qualified)) {
				fail("blocked_function", "禁止调用函数 " + qualified);
			}
			return violation == null;
		}

		@Override
		public boolean visit(SQLExprTableSource x) {
			SQLExpr expr = x.getExpr();
			if (expr instanceof SQLPropertyExpr property) {
				List<String> qualifiers = nameParts(property.getOwner());
				if (qualifiers == null) {
					fail("unsupported_table_ref", "不支持的表引用形式：" + expr);
				}
				else {
					tables.add(new TableRef(qualifiers, normalizePart(property.getName())));
				}
			}
			else if (expr instanceof SQLIdentifierExpr identifier) {
				tables.add(new TableRef(List.of(), normalize(identifier.getName())));
			}
			else if (!(expr instanceof SQLMethodInvokeExpr)) {
				// Table functions are covered by the function rule. Anything else (Oracle
				// table@dblink, dialect-specific object references) would otherwise
				// escape
				// the schema and allow-list rules entirely.
				fail("unsupported_table_ref", "不支持的表引用形式：" + expr);
			}
			return violation == null;
		}

		private void fail(String rule, String reason) {
			if (violation == null) {
				violation = SqlGuardResult.reject(rule, reason);
			}
		}

	}

	/**
	 * @param qualifiers normalized name parts before the table name, outermost first:
	 * empty for {@code t}, {@code [s]} for {@code s.t}, {@code [db, s]} for
	 * {@code db.s.t}
	 */
	private record TableRef(List<String> qualifiers, String name) {

		String schema() {
			return qualifiers.isEmpty() ? null : qualifiers.get(qualifiers.size() - 1);
		}

	}

	private static boolean isLockingRead(SQLSelectQueryBlock x) {
		if (x.isForUpdate() || x.isForShare() || x.isNoWait() || x.getWaitTime() != null) {
			return true;
		}
		if (x instanceof MySqlSelectQueryBlock mysql && mysql.isLockInShareMode()) {
			return true;
		}
		// PostgreSQL keeps FOR UPDATE / FOR SHARE / FOR [NO] KEY ... in its own clause
		return x instanceof PGSelectQueryBlock pg && pg.getForClause() != null;
	}

	/**
	 * Splits a table owner such as {@code db.schema} into normalized parts, outermost
	 * first; null when the owner is not built from plain identifiers. An empty part (SQL
	 * Server {@code db..table}) is kept as an empty string.
	 */
	private static List<String> nameParts(SQLExpr owner) {
		if (owner instanceof SQLIdentifierExpr identifier) {
			List<String> parts = new ArrayList<>();
			parts.add(normalizePart(identifier.getName()));
			return parts;
		}
		if (owner instanceof SQLPropertyExpr property) {
			List<String> parts = nameParts(property.getOwner());
			if (parts != null) {
				parts.add(normalizePart(property.getName()));
			}
			return parts;
		}
		return null;
	}

	/** Normalizes one identifier without splitting on dots. */
	private static String normalizePart(String identifier) {
		if (identifier == null) {
			return "";
		}
		return SQLUtils.normalize(identifier.strip()).toLowerCase(Locale.ROOT);
	}

	static String normalize(String identifier) {
		if (identifier == null) {
			return null;
		}
		String name = SQLUtils.normalize(identifier.strip());
		int dot = name.lastIndexOf('.');
		// "db.schema" owners keep only the innermost part for schema comparison
		if (dot >= 0 && dot < name.length() - 1) {
			name = name.substring(dot + 1);
		}
		return SQLUtils.normalize(name).toLowerCase(Locale.ROOT);
	}

	private static Set<String> lower(Set<String> values) {
		if (values == null) {
			return Set.of();
		}
		return values.stream()
			.filter(v -> v != null && !v.isBlank())
			.map(v -> v.strip().toLowerCase(Locale.ROOT))
			.collect(Collectors.toUnmodifiableSet());
	}

	private static String statementKind(SQLStatement statement) {
		String name = statement.getClass().getSimpleName().replace("Statement", "");
		for (String prefix : new String[] { "MySql", "PG", "Oracle", "SQLServer", "DM", "Hive", "SQL" }) {
			if (name.startsWith(prefix) && name.length() > prefix.length()) {
				name = name.substring(prefix.length());
				break;
			}
		}
		return name.toUpperCase(Locale.ROOT);
	}

	private static String firstLine(String message) {
		if (message == null) {
			return "unknown";
		}
		String line = message.lines().findFirst().orElse(message);
		return line.length() > 160 ? line.substring(0, 160) + "..." : line;
	}

}
