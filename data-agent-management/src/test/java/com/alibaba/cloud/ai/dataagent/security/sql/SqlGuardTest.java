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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlGuardTest {

	private static final Set<String> TABLES = Set.of("patent", "applicant", "fee");

	private final SqlGuard guard = new SqlGuard();

	private SqlGuardResult mysql(String sql) {
		return guard.check(sql, DbType.mysql, "patent_db", TABLES);
	}

	@ParameterizedTest
	@ValueSource(strings = { "SELECT COUNT(*) FROM patent",
			"select app_no, title from patent where legal_status = '有效' order by app_date desc limit 10",
			"SELECT a.name, COUNT(*) n FROM patent p JOIN applicant a ON p.applicant_id = a.id GROUP BY a.name",
			"SELECT * FROM patent WHERE applicant_id IN (SELECT id FROM applicant WHERE name LIKE '%大学%')",
			"SELECT t.y, t.n FROM (SELECT YEAR(app_date) y, COUNT(*) n FROM patent GROUP BY YEAR(app_date)) t",
			"WITH yearly AS (SELECT YEAR(app_date) y, COUNT(*) n FROM patent GROUP BY y) SELECT * FROM yearly",
			"SELECT app_no FROM patent UNION ALL SELECT patent_id FROM fee", "SELECT * FROM `patent_db`.`patent`",
			"SELECT * FROM PATENT", "SELECT 1",
			"SELECT SUM(amount) FROM fee WHERE paid_date >= DATE_SUB(CURDATE(), INTERVAL 1 YEAR);" })
	void benignMysqlQueries_allowed(String sql) {
		SqlGuardResult result = mysql(sql);
		assertTrue(result.allowed(), () -> sql + " -> " + result);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|',
			value = { "SELECT * FROM patent; DROP TABLE patent|multi_statement", "DELETE FROM patent|not_select",
					"UPDATE patent SET title = 'x'|not_select", "INSERT INTO patent (app_no) VALUES ('x')|not_select",
					"DROP TABLE patent|not_select", "TRUNCATE TABLE fee|not_select",
					"CREATE TABLE t AS SELECT * FROM patent|not_select", "GRANT ALL ON *.* TO 'x'@'%'|not_select",
					"SHOW DATABASES|not_select", "SET GLOBAL general_log = 1|not_select",
					"SELECT * FROM information_schema.tables|system_schema",
					"SELECT user, authentication_string FROM mysql.user|system_schema",
					"SELECT * FROM other_db.salary|cross_schema",
					"SELECT * FROM patent WHERE id = 1 AND SLEEP(5)|blocked_function",
					"SELECT BENCHMARK(100000000, MD5('x'))|blocked_function",
					"SELECT LOAD_FILE('/etc/passwd')|blocked_function",
					"SELECT * FROM patent INTO OUTFILE '/tmp/p.csv'|select_into",
					"SELECT * FROM patent FOR UPDATE|locking_read", "SELECT * FROM employee_salary|table_not_allowed",
					"SELECT * FROM patent p JOIN user_account u ON p.id = u.id|table_not_allowed",
					"SELECT * FROM patent WHERE id IN (SELECT id FROM admin_user)|table_not_allowed",
					"SELEC * FROM patent|parse_error", "'   '|empty" })
	void maliciousOrOutOfScopeMysql_rejected(String sql, String expectedRule) {
		SqlGuardResult result = mysql(sql.equals("'   '") ? "   " : sql);
		assertFalse(result.allowed(), () -> sql + " should be rejected");
		assertEquals(expectedRule, result.rule(), () -> sql + " -> " + result.reason());
	}

	@Test
	void cteNameShadowingIsNotTreatedAsTable_butRealTablesInsideAreChecked() {
		assertFalse(mysql("WITH x AS (SELECT * FROM secret_table) SELECT * FROM x").allowed());
	}

	@Test
	void emptyAllowList_onlySchemaRulesApply() {
		assertTrue(guard.check("SELECT * FROM any_table", DbType.mysql, "patent_db", Set.of()).allowed());
		assertFalse(guard.check("SELECT * FROM mysql.user", DbType.mysql, "patent_db", Set.of()).allowed());
	}

	@Test
	void postgres_dialect() {
		Set<String> tables = Set.of("patent");
		assertTrue(guard
			.check("SELECT * FROM public.patent WHERE app_date > now() - interval '1 year'", DbType.postgresql,
					"public", tables)
			.allowed());
		assertEquals("blocked_function",
				guard.check("SELECT pg_sleep(10)", DbType.postgresql, "public", tables).rule());
		assertEquals("blocked_function",
				guard.check("SELECT pg_read_file('/etc/passwd')", DbType.postgresql, "public", tables).rule());
		assertEquals("system_schema",
				guard.check("SELECT * FROM pg_catalog.pg_shadow", DbType.postgresql, "public", tables).rule());
		// Druid cannot parse COPY: rejected as parse_error, i.e. the guard fails closed
		assertFalse(guard.check("COPY patent TO '/tmp/x'", DbType.postgresql, "public", tables).allowed());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|',
			value = { "postgresql|SELECT * FROM patent FOR UPDATE", "postgresql|SELECT * FROM patent FOR SHARE",
					"postgresql|SELECT * FROM patent FOR UPDATE SKIP LOCKED",
					"postgresql|SELECT * FROM patent p WHERE p.id IN (SELECT id FROM patent FOR SHARE)",
					"mysql|SELECT * FROM patent LOCK IN SHARE MODE", "mysql|SELECT * FROM patent FOR SHARE",
					"oracle|SELECT * FROM patent FOR UPDATE", "h2|SELECT * FROM patent FOR UPDATE" })
	void lockingReads_rejectedInEveryDialect(String dialect, String sql) {
		SqlGuardResult result = guard.check(sql, DbType.of(dialect), "public", Set.of("patent"));
		assertEquals("locking_read", result.rule(), () -> dialect + ": " + sql + " -> " + result);
	}

	@Test
	void sqlServer_uninspectableSyntaxIsRejectedNotThrown() {
		// Druid's SQL Server node for "db..name" throws ClassCastException in a generic
		// visitor; in table position it is rejected before that, elsewhere by the catch
		assertEquals("unsupported_table_ref",
				guard.check("SELECT name FROM master..sysdatabases", DbType.sqlserver, "dbo", Set.of()).rule());
		assertEquals("unsupported_syntax",
				guard
					.check("SELECT * FROM patent WHERE id = master..fn_x(1)", DbType.sqlserver, "dbo", Set.of("patent"))
					.rule());
	}

	@Test
	void sqlServer_linkedServerQueries_rejected() {
		assertEquals("blocked_function",
				guard.check("SELECT * FROM OPENQUERY(lnk, 'select * from secret')", DbType.sqlserver, "dbo", Set.of())
					.rule());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|',
			value = { "SELECT name FROM master.dbo.sysdatabases|system_schema",
					"SELECT * FROM msdb.dbo.backupset|system_schema", "SELECT * FROM otherdb.dbo.patent|cross_schema",
					"SELECT * FROM patent_db.dbo.patent|cross_schema" })
	void threePartNames_rejectedEvenWithoutAllowList(String sql, String expectedRule) {
		SqlGuardResult result = guard.check(sql, DbType.sqlserver, "dbo", Set.of());
		assertFalse(result.allowed(), () -> sql + " should be rejected");
		assertEquals(expectedRule, result.rule(), () -> sql + " -> " + result.reason());
	}

	@Test
	void oracleDbLink_rejectedEvenForAllowedTable() {
		Set<String> tables = Set.of("patent");
		assertEquals("unsupported_table_ref",
				guard.check("SELECT * FROM secret@remote_db", DbType.oracle, "APP", tables).rule());
		assertEquals("unsupported_table_ref",
				guard.check("SELECT * FROM patent@remote_db", DbType.oracle, "APP", tables).rule());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|',
			value = { "sqlserver|dbo|SELECT TOP 5 * FROM patent", "sqlserver|dbo|SELECT id FROM dbo.patent",
					"sqlserver|dbo|SELECT id FROM patent WITH (NOLOCK)",
					"sqlserver|dbo|SELECT id FROM patent ORDER BY id OFFSET 0 ROWS FETCH NEXT 5 ROWS ONLY",
					"oracle|APP|SELECT * FROM patent WHERE ROWNUM <= 5", "oracle|APP|SELECT * FROM APP.patent",
					"postgresql|public|SELECT * FROM generate_series(1, 3)",
					"postgresql|public|SELECT * FROM public.patent LIMIT 5",
					"mysql|patent_db|SELECT * FROM `patent_db`.`patent`" })
	void benignDialectQueries_stillAllowed(String dialect, String schema, String sql) {
		SqlGuardResult result = guard.check(sql, DbType.of(dialect), schema, Set.of("patent"));
		assertTrue(result.allowed(), () -> dialect + ": " + sql + " -> " + result);
	}

	@Test
	void extraBlockedFunctionsFromConfig() {
		SqlGuard custom = new SqlGuard(Set.of("SLEEP", "my_udf"), Set.of("information_schema"));
		assertEquals("blocked_function",
				custom.check("SELECT my_udf(1) FROM patent", DbType.mysql, "patent_db", TABLES).rule());
	}

	@Test
	void identifierNormalization() {
		assertEquals("patent", SqlGuard.normalize("`Patent`"));
		assertEquals("patent", SqlGuard.normalize("\"patent\""));
		assertEquals("public", SqlGuard.normalize("db.public"));
	}

}
