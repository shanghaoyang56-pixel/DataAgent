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
 * two checks a semantic candidate must pass before its SQL is reused: equal "entities"
 * (numbers, codes, quoted values, Latin words, answer-changing words) and equal content
 * characters (every Chinese character that is not grammar or a generic query word). Both
 * checks err towards a cache miss: a missed hit costs one SQL generation, a wrong hit
 * returns a wrong answer without any sign of it.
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

	/** Comparisons: "大于100" and "小于100" share the number but not the answer. */
	private static final Pattern OPERATOR = Pattern
		.compile("不超过|不少于|不低于|不高于|不足|不到|大于等于|小于等于|大于|小于|高于|低于|超过|多于|少于|至少|至多|以上|以下|以内"
				+ "|以前|以后|之前|之后|早于|晚于|不等于|等于|>=|<=|!=|<>|>|<|=|≥|≤|≠");

	/** Negation and exclusion: "有库存" vs "没有库存", "已完成" vs "未完成". */
	private static final Pattern NEGATION = Pattern.compile("没有|没|未|不|非|无|除了|除去|排除|以外|之外");

	/** Standalone Latin words such as user names; tokens with digits are CODEs. */
	private static final Pattern LATIN_WORD = Pattern.compile("(?<![A-Za-z0-9_])[A-Za-z][A-Za-z_]*(?![A-Za-z0-9_])");

	private static final Pattern CN_NUMERAL = Pattern.compile("[〇零一二两三四五六七八九十百千万]{1,16}");

	/** A single Chinese numeral followed by one of these is a number: 五个, 三月, 两年. */
	private static final String CN_COUNTER_AFTER = "年月日号天周个名位条项件笔次家季度倍万亿元块岁层级期届成";

	/** A single Chinese numeral preceded by one of these is a number: 前五, 第三, 近两. */
	private static final String CN_MARKER_BEFORE = "前后第近末";

	/**
	 * Characters ignored by the content check: grammar, politeness, generic query verbs,
	 * counting words and measure words. Anything else that differs (北京/上海, 完成/取消, 用户/商品,
	 * 数/金额) means a different question. Keep this list small: a character wrongly added
	 * here is a character whose change goes unnoticed.
	 */
	private static final String FUNCTION_CHARS = "的了吗呢吧啊呀么请帮我你给查询找看下一共总统计列出显示告诉是有多少几个些哪什和与及跟都所全部在里按把被对从这那"
			+ "数量件条笔项名位种";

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
		String s = arabicNumerals(normalizeDigits(text));
		collect(QUOTED.matcher(s), 1, found, "q:");
		collect(CODE.matcher(s), 0, found, "c:");
		collect(NUMBER.matcher(s), 0, found, "n:");
		collect(SENSITIVE_WORD.matcher(s), 0, found, "w:");
		collect(OPERATOR.matcher(s), 0, found, "op:");
		collect(NEGATION.matcher(s), 0, found, "neg:");
		collect(LATIN_WORD.matcher(s), 0, found, "t:");
		return found;
	}

	/**
	 * Whether two questions use the same content characters, ignoring order, repetition,
	 * grammar and generic query words. Compare the user's questions only, not
	 * model-written instructions.
	 */
	public static boolean sameContent(String a, String b) {
		return contentChars(a).equals(contentChars(b));
	}

	static Set<Character> contentChars(String text) {
		Set<Character> chars = new TreeSet<>();
		if (text == null) {
			return chars;
		}
		for (char c : arabicNumerals(normalizeDigits(text)).toCharArray()) {
			if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN && FUNCTION_CHARS.indexOf(c) < 0) {
				chars.add(c);
			}
		}
		return chars;
	}

	/**
	 * Replaces Chinese numerals that denote a number with Arabic digits: 前五 → 前5, 二〇二五年 →
	 * 2025年, 三十天 → 30天. A single numeral counts only next to a counter or a marker, so
	 * 一共, 统一 and 十分 are left alone.
	 */
	static String arabicNumerals(String text) {
		Matcher m = CN_NUMERAL.matcher(text);
		StringBuilder out = new StringBuilder(text.length());
		int last = 0;
		while (m.find()) {
			String run = m.group();
			char before = m.start() > 0 ? text.charAt(m.start() - 1) : ' ';
			char after = m.end() < text.length() ? text.charAt(m.end()) : ' ';
			boolean number = run.length() >= 2 || CN_COUNTER_AFTER.indexOf(after) >= 0
					|| CN_MARKER_BEFORE.indexOf(before) >= 0;
			// "5万" is already a number written with a Chinese multiplier: leave it
			if (number && !Character.isDigit(before)) {
				out.append(text, last, m.start()).append(parseChineseNumber(run));
				last = m.end();
			}
		}
		return out.append(text, last, text.length()).toString();
	}

	private static String parseChineseNumber(String run) {
		boolean positional = run.chars().anyMatch(c -> "十百千万".indexOf(c) >= 0);
		if (!positional) {
			StringBuilder digits = new StringBuilder(run.length());
			for (char c : run.toCharArray()) {
				digits.append(chineseDigit(c));
			}
			return digits.toString();
		}
		long total = 0;
		long section = 0;
		long num = 0;
		for (char c : run.toCharArray()) {
			int d = chineseDigit(c);
			if (d >= 0) {
				num = d;
			}
			else if (c == '万') {
				total = (total + section + num) * 10_000;
				section = 0;
				num = 0;
			}
			else {
				int unit = c == '十' ? 10 : c == '百' ? 100 : 1000;
				section += (num == 0 ? 1 : num) * unit;
				num = 0;
			}
		}
		return String.valueOf(total + section + num);
	}

	private static int chineseDigit(char c) {
		return switch (c) {
			case '〇', '零' -> 0;
			case '一' -> 1;
			case '二', '两' -> 2;
			case '三' -> 3;
			case '四' -> 4;
			case '五' -> 5;
			case '六' -> 6;
			case '七' -> 7;
			case '八' -> 8;
			case '九' -> 9;
			default -> -1;
		};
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
