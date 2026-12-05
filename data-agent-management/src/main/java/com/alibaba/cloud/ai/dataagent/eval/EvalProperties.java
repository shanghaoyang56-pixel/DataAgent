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
package com.alibaba.cloud.ai.dataagent.eval;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Settings of the evaluation module, under {@code spring.ai.alibaba.data-agent.eval}.
 *
 * <p>
 * The endpoint is off by default: it executes the gold SQL in dataset files against the
 * agent's business database, so it should only be switched on in a development
 * environment.
 */
@Data
@Component
@ConfigurationProperties(prefix = "spring.ai.alibaba.data-agent.eval")
public class EvalProperties {

	/** Expose POST /api/eval/run. */
	private boolean enabled = false;

	/** Directory holding *.jsonl datasets; only files directly inside it can be run. */
	private String datasetDir = "eval/datasets";

	/** Directory where JSON and CSV reports are written. */
	private String reportDir = "eval/reports";

	/** Upper bound on rounds per request, to cap model cost. */
	private int maxRounds = 5;

}
