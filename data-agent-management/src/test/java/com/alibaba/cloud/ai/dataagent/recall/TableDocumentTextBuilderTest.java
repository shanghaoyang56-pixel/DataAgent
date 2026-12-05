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
package com.alibaba.cloud.ai.dataagent.recall;

import com.alibaba.cloud.ai.dataagent.bo.schema.ColumnInfoBO;
import com.alibaba.cloud.ai.dataagent.bo.schema.TableInfoBO;
import com.alibaba.cloud.ai.dataagent.recall.SchemaRecallProperties.TableDocMode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TableDocumentTextBuilderTest {

	private static ColumnInfoBO col(String name, String comment, boolean primary) {
		return ColumnInfoBO.builder().name(name).description(comment).primary(primary).build();
	}

	private static TableInfoBO feeTable() {
		return TableInfoBO.builder()
			.name("pat_fee")
			.description("专利费用缴纳记录")
			.columns(List.of(col("patent_id", "专利ID", false), col("fee_type", "费用类型", false), col("id", "主键", true),
					col("amount", "金额", false), col("memo", null, false), col("paid_date", "paid_date", false)))
			.build();
	}

	@Test
	void commentMode_reproducesUpstream() {
		assertEquals("专利费用缴纳记录", TableDocumentTextBuilder.build(feeTable(), TableDocMode.COMMENT, 30, 1000));
		TableInfoBO noComment = TableInfoBO.builder().name("pat_fee").build();
		assertEquals("pat_fee", TableDocumentTextBuilder.build(noComment, TableDocMode.COMMENT, 30, 1000));
	}

	@Test
	void enrichedMode_listsColumnsPrimaryKeyFirst_skipsUselessComments() {
		String text = TableDocumentTextBuilder.build(feeTable(), TableDocMode.ENRICHED, 30, 1000);
		assertEquals("表名: pat_fee\n表说明: 专利费用缴纳记录\n"
				+ "字段: id(主键), patent_id(专利ID), fee_type(费用类型), amount(金额), memo, paid_date", text);
	}

	@Test
	void enrichedMode_withoutComment_stillHasTableName() {
		TableInfoBO table = TableInfoBO.builder().name("t1").columns(List.of(col("a", "甲", false))).build();
		assertEquals("表名: t1\n字段: a(甲)", TableDocumentTextBuilder.build(table, TableDocMode.ENRICHED, 30, 1000));
	}

	@Test
	void maxColumns_respected() {
		String text = TableDocumentTextBuilder.build(feeTable(), TableDocMode.ENRICHED, 2, 1000);
		assertTrue(text.endsWith("字段: id(主键), patent_id(专利ID)"), text);
	}

	@Test
	void maxChars_cutsWholeColumns_neverTheTableComment() {
		List<ColumnInfoBO> columns = new ArrayList<>();
		for (int i = 0; i < 200; i++) {
			columns.add(col("col_" + i, "字段说明" + i, false));
		}
		String longComment = "很长的表说明".repeat(30);
		TableInfoBO table = TableInfoBO.builder().name("wide").description(longComment).columns(columns).build();
		String text = TableDocumentTextBuilder.build(table, TableDocMode.ENRICHED, 500, 300);
		assertTrue(text.contains(longComment), "table comment must be kept whole");
		assertTrue(text.contains("col_0(字段说明0)"), "at least one column is kept");
		assertFalse(text.endsWith(", "));
		assertFalse(text.contains("col_199"));
	}

}
