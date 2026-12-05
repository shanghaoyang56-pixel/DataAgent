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

/**
 * Verdict of {@link SqlGuard}: whether a statement may be executed and, if not, why.
 *
 * @param allowed true when the statement passed every rule
 * @param rule short machine-readable id of the rule that rejected it, empty when allowed
 * @param reason human-readable explanation shown to the user, empty when allowed
 */
public record SqlGuardResult(boolean allowed, String rule, String reason) {

	public static SqlGuardResult allow() {
		return new SqlGuardResult(true, "", "");
	}

	public static SqlGuardResult reject(String rule, String reason) {
		return new SqlGuardResult(false, rule, reason);
	}

}
