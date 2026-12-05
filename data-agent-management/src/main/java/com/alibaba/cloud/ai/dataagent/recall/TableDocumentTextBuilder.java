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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Builds the text that is embedded for a table.
 *
 * <p>
 * Upstream embeds only the table comment, or the bare table name when there is none. A
 * question like "去年缴了多少年费" then has to match "pat_fee" or a one-line comment. In ENRICHED
 * mode the text also carries the column names and their comments, which is where most of
 * the vocabulary of a question lives:
 *
 * <pre>
 * 表名: pat_fee
 * 表说明: 专利费用缴纳记录
 * 字段: id(主键), patent_id(专利ID), fee_type(费用类型), amount(金额), paid_date(缴费日期)
 * </pre>
 *
 * The table comment is never cut; when the text would exceed the length limit, whole
 * columns are dropped from the end of the list instead.
 */
public final class TableDocumentTextBuilder {

	private TableDocumentTextBuilder() {
	}

	public static String build(TableInfoBO table, SchemaRecallProperties.TableDocMode mode, int maxColumns,
			int maxChars) {
		boolean hasComment = table.getDescription() != null && !table.getDescription().isBlank();
		if (mode != SchemaRecallProperties.TableDocMode.ENRICHED) {
			return hasComment ? table.getDescription() : table.getName();
		}
		StringBuilder head = new StringBuilder("表名: ").append(table.getName());
		if (hasComment) {
			head.append("\n表说明: ").append(table.getDescription().strip());
		}
		List<String> columns = columnLabels(table, maxColumns);
		if (columns.isEmpty()) {
			return head.toString();
		}
		String prefix = head + "\n字段: ";
		StringBuilder text = new StringBuilder(prefix);
		for (int i = 0; i < columns.size(); i++) {
			String piece = (i == 0 ? "" : ", ") + columns.get(i);
			if (text.length() + piece.length() > maxChars && i > 0) {
				break;
			}
			text.append(piece);
		}
		return text.toString();
	}

	private static List<String> columnLabels(TableInfoBO table, int maxColumns) {
		if (table.getColumns() == null) {
			return List.of();
		}
		List<ColumnInfoBO> ordered = new ArrayList<>(table.getColumns());
		// primary keys first; stable sort keeps the database order otherwise
		ordered.sort(Comparator.comparing(c -> !c.isPrimary()));
		return ordered.stream().limit(Math.max(0, maxColumns)).map(TableDocumentTextBuilder::label).toList();
	}

	private static String label(ColumnInfoBO column) {
		String comment = column.getDescription();
		if (comment == null || comment.isBlank() || comment.strip().equalsIgnoreCase(column.getName())) {
			return column.getName();
		}
		return column.getName() + "(" + comment.strip().replaceAll("\\s+", " ") + ")";
	}

}
