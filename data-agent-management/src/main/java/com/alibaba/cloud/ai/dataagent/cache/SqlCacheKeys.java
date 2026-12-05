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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure functions behind the cache: text normalization, keys, schema fingerprint and the
 * "entities" two questions must share before one may reuse the other's SQL.
 */
public final class SqlCacheKeys {

	private static final ObjectMapper CANONICAL_JSON = new ObjectMapper()
		.configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

	private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");

	private static final Pattern QUOTED = Pattern.compile("[\"'“‘「『]([^\"'”’」』]{1,64})[\"'”’」』]");

	/** Codes such as CN202310001234.5, G06F, H04L29. */
	private static final Pattern CODE = Pattern.compile("[A-Za-z]{1,4}\\d[A-Za-z0-9.\\-]*");

	/**
	 * Words that change the answer while barely moving the embedding: relative time,
	 * direction and extremes. "去年申请量" and "今年申请量" are almost the same vector.
	 */
	private static final Pattern SENSITIVE_WORD = Pattern
		.compile("今年|去年|前年|明年|本月|上月|上个月|下个月|本周|上周|本季度|上季度|今天|昨天|最近|近[一二三四五六七八九十两\\d]+[年月周天日]"
				+ "|最多|最少|最高|最低|最大|最小|最早|最晚|最新|升序|降序|增长|下降|增加|减少|同比|环比|累计|平均|总计|总数|占比|排名");

	private SqlCacheKeys() {
	}

	/**
	 * Lower case, full-width to half-width punctuation, all whitespace and trailing
	 * punctuation removed.
	 */
	public static String normalize(String text) {
		if (text == null) {
			return "";
		}
		String s = text.strip().toLowerCase(Locale.ROOT);
		StringBuilder out = new StringBuilder(s.length());
		for (char c : s.toCharArray()) {
			if (c >= '！' && c <= '～') {
				c = (char) (c - 0xFEE0);
			}
			else if (c == '　') {
				c = ' ';
			}
			if (!Character.isWhitespace(c)) {
				out.append(c);
			}
		}
		String result = out.toString();
		return result.replaceAll("[?？.。!！,，;；]+$", "");
	}

	public static String sha256(String text) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Exact-match key. The schema fingerprint is part of it: the same question over a
	 * different recalled schema must not reuse the SQL.
	 */
	public static String exactKey(String agentId, String schemaFingerprint, String query, String instruction) {
		return sha256(agentId + "\u0001" + schemaFingerprint + "\u0001" + normalize(query) + "\u0001"
				+ normalize(instruction));
	}

	/**
	 * Fingerprint of the schema recalled for this question (tables, columns, foreign keys
	 * as given to the SQL prompt). Part of every key, so a re-initialized datasource or a
	 * different recall result invalidates entries without any explicit purge.
	 */
	public static String schemaFingerprint(Object schema) {
		if (schema == null) {
			return "none";
		}
		try {
			return sha256(CANONICAL_JSON.writeValueAsString(schema)).substring(0, 16);
		}
		catch (Exception e) {
			throw new IllegalStateException("cannot fingerprint schema", e);
		}
	}

	/** Text embedded for the semantic level. */
	public static String semanticText(String query, String instruction) {
		return (query == null ? "" : query.strip()) + "\n" + (instruction == null ? "" : instruction.strip());
	}

	/**
	 * Numbers, quoted values, codes and answer-changing words in the text. Two questions
	 * may share SQL only if these sets are equal.
	 */
	public static Set<String> entities(String text) {
		Set<String> found = new TreeSet<>();
		if (text == null) {
			return found;
		}
		String s = normalizeDigits(text);
		collect(QUOTED.matcher(s), 1, found, "q:");
		collect(CODE.matcher(s), 0, found, "c:");
		collect(NUMBER.matcher(s), 0, found, "n:");
		collect(SENSITIVE_WORD.matcher(s), 0, found, "w:");
		return found;
	}

	public static String joinEntities(Set<String> entities) {
		return String.join("|", entities);
	}

	private static void collect(Matcher m, int group, Set<String> into, String prefix) {
		while (m.find()) {
			into.add(prefix + m.group(group).toLowerCase(Locale.ROOT));
		}
	}

	private static String normalizeDigits(String text) {
		StringBuilder sb = new StringBuilder(text.length());
		for (char c : text.toCharArray()) {
			sb.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c);
		}
		return sb.toString();
	}

}
