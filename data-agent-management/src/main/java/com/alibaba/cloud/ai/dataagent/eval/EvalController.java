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

import com.alibaba.cloud.ai.dataagent.vo.ApiResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Development-only endpoints that run NL2SQL evaluation datasets. Registered only when
 * {@code spring.ai.alibaba.data-agent.eval.enabled=true}.
 *
 * <pre>
 * curl -X POST 'http://localhost:8065/api/eval/run?agentId=1&amp;dataset=patent_v1.jsonl&amp;rounds=3&amp;label=baseline'
 * </pre>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/eval")
@ConditionalOnProperty(prefix = "spring.ai.alibaba.data-agent.eval", name = "enabled", havingValue = "true")
public class EvalController {

	private static final Pattern DATASET_NAME = Pattern.compile("[A-Za-z0-9_-]+\\.jsonl");

	private final EvalRunner evalRunner;

	private final EvalProperties evalProperties;

	@GetMapping("/datasets")
	public ApiResponse<List<String>> datasets() throws IOException {
		Path dir = Path.of(evalProperties.getDatasetDir());
		if (!Files.isDirectory(dir)) {
			return ApiResponse.success("dataset directory not found: " + dir.toAbsolutePath(), List.of());
		}
		try (Stream<Path> files = Files.list(dir)) {
			List<String> names = files.map(p -> p.getFileName().toString())
				.filter(n -> DATASET_NAME.matcher(n).matches())
				.sorted()
				.toList();
			return ApiResponse.success("ok", names);
		}
	}

	@PostMapping("/run")
	public Mono<ApiResponse<EvalRunner.EvalRun>> run(@RequestParam("agentId") String agentId,
			@RequestParam("dataset") String dataset, @RequestParam(value = "rounds", defaultValue = "1") int rounds,
			@RequestParam(value = "label", defaultValue = "run") String label) {
		if (!agentId.matches("\\d+")) {
			return Mono.just(ApiResponse.error("agentId must be numeric"));
		}
		if (!DATASET_NAME.matcher(dataset).matches()) {
			return Mono.just(ApiResponse.error("dataset must be a file name like patent_v1.jsonl"));
		}
		if (rounds < 1 || rounds > evalProperties.getMaxRounds()) {
			return Mono.just(ApiResponse.error("rounds must be between 1 and " + evalProperties.getMaxRounds()));
		}
		Path file = Path.of(evalProperties.getDatasetDir()).resolve(dataset);
		if (!Files.isRegularFile(file)) {
			return Mono.just(ApiResponse.error("dataset not found: " + file.toAbsolutePath()));
		}
		return Mono.fromCallable(() -> evalRunner.run(agentId, file, rounds, label))
			.subscribeOn(Schedulers.boundedElastic())
			.map(run -> ApiResponse.success("evaluation finished", run))
			.onErrorResume(e -> {
				log.error("Evaluation failed", e);
				return Mono.just(ApiResponse.error("evaluation failed: " + e.getMessage()));
			});
	}

}
