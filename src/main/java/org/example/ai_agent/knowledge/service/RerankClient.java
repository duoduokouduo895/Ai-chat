package org.example.ai_agent.knowledge.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.channel.ChannelOption;
import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.knowledge.service.HybridRetrievalService.RetrievalCandidate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
public class RerankClient {

    public record RerankResult(List<RetrievalCandidate> candidates,
                               org.example.ai_agent.knowledge.domain.RetrievalOutcome.Channel channel) { }

    /** Below this a rerank round trip cannot realistically finish, so it is not attempted. */
    static final long MIN_BUDGETED_TIMEOUT_MS = 100;

    private static final int CONNECT_TIMEOUT_MS = 2000;

    private final WebClient webClient;
    private final ObjectMapper objectMapper;

    @Value("${knowledge-base.rag.enable-reranking:false}")
    private boolean enabled;

    @Value("${knowledge-base.rag.rerank.base-url:}")
    private String baseUrl;

    @Value("${knowledge-base.rag.rerank.api-key:}")
    private String apiKey;

    @Value("${knowledge-base.rag.rerank.model:}")
    private String model;

    @Value("${knowledge-base.rag.rerank.timeout-ms:3000}")
    private int timeoutMs;

    @Value("${knowledge-base.rag.rerank.top-n:20}")
    private int topN;

    @Value("${knowledge-base.rag.rerank.min-score:0.0}")
    private double minScore = 0.0D;

    @Autowired
    public RerankClient(ObjectMapper objectMapper) {
        this(WebClient.builder(), objectMapper);
    }

    RerankClient(WebClient.Builder webClientBuilder, ObjectMapper objectMapper) {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MS);
        this.webClient = webClientBuilder
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
        this.objectMapper = objectMapper;
    }

    RerankClient() {
        this(WebClient.builder(), new ObjectMapper());
    }

    public Mono<List<RetrievalCandidate>> rerank(String query, List<RetrievalCandidate> candidates, int maxResults) {
        return rerankDetailed(query, candidates, maxResults).map(RerankResult::candidates);
    }

    public Mono<RerankResult> rerankDetailed(String query, List<RetrievalCandidate> candidates, int maxResults) {
        return rerankDetailed(query, candidates, maxResults, null);
    }

    /**
     * Reranks within {@code timeoutCap} when given: the call never outlives the caller's budget,
     * and a budget too small for a round trip degrades to the RRF order without calling out.
     */
    public Mono<RerankResult> rerankDetailed(String query, List<RetrievalCandidate> candidates, int maxResults,
                                             Duration timeoutCap) {
        long started = System.nanoTime();
        if (!enabled || candidates == null || candidates.isEmpty()) {
            return Mono.just(new RerankResult(limit(candidates, maxResults), channel(
                    org.example.ai_agent.knowledge.domain.RetrievalOutcome.ChannelStatus.DISABLED, started)));
        }
        if (!StringUtils.hasText(baseUrl) || !StringUtils.hasText(model)) {
            log.warn("Rerank 已启用但缺少调用配置，降级使用 RRF 结果");
            return Mono.just(new RerankResult(limit(candidates, maxResults), channel(
                    org.example.ai_agent.knowledge.domain.RetrievalOutcome.ChannelStatus.FAILED, started)));
        }

        long effectiveTimeoutMs = timeoutCap == null
                ? Math.max(1, timeoutMs) : Math.min(Math.max(1, timeoutMs), timeoutCap.toMillis());
        if (timeoutCap != null && effectiveTimeoutMs < MIN_BUDGETED_TIMEOUT_MS) {
            log.info("检索预算不足以完成 Rerank，降级使用 RRF 结果: remainingMs={}", effectiveTimeoutMs);
            return Mono.just(new RerankResult(limit(candidates, maxResults), channel(
                    org.example.ai_agent.knowledge.domain.RetrievalOutcome.ChannelStatus.FAILED, started)));
        }

        List<RetrievalCandidate> rerankCandidates = candidates.stream()
                .limit(Math.max(1, topN))
                .toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("query", query);
        payload.put("documents", rerankCandidates.stream().map(RetrievalCandidate::content).toList());

        WebClient.RequestBodySpec request = webClient
                .post()
                .uri(baseUrl)
                .contentType(MediaType.APPLICATION_JSON);

        if (StringUtils.hasText(apiKey)) {
            request = request.header("Authorization", "Bearer " + apiKey);
        }

        return request.bodyValue(payload)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofMillis(effectiveTimeoutMs))
                .map(body -> parseScores(rerankCandidates, body, maxResults))
                .map(parsed -> new RerankResult(parsed.candidates(), channel(
                        parsed.valid()
                                ? org.example.ai_agent.knowledge.domain.RetrievalOutcome.ChannelStatus.SUCCEEDED
                                : org.example.ai_agent.knowledge.domain.RetrievalOutcome.ChannelStatus.FAILED,
                        started)))
                .onErrorResume(error -> {
                    log.warn("Rerank 请求失败，降级使用 RRF 结果: errorType={}",
                            error.getClass().getSimpleName());
                    return Mono.just(new RerankResult(limit(candidates, maxResults), channel(
                            org.example.ai_agent.knowledge.domain.RetrievalOutcome.ChannelStatus.FAILED, started)));
                });
    }

    List<RetrievalCandidate> applyScores(List<RetrievalCandidate> candidates, String body, int maxResults) {
        return parseScores(candidates, body, maxResults).candidates();
    }

    private ParsedScores parseScores(List<RetrievalCandidate> candidates, String body, int maxResults) {
        if (candidates == null || candidates.isEmpty() || !StringUtils.hasText(body)) {
            return new ParsedScores(limit(candidates, maxResults), false);
        }

        JsonNode response;
        try {
            response = objectMapper.readTree(body);
        } catch (Exception error) {
            log.warn("Rerank 响应不是合法 JSON，降级使用 RRF 结果: errorType={}",
                    error.getClass().getSimpleName());
            return new ParsedScores(limit(candidates, maxResults), false);
        }
        if (response == null || !response.isObject()) {
            log.warn("Rerank 响应顶层结构为空或非对象，降级使用 RRF 结果");
            return new ParsedScores(limit(candidates, maxResults), false);
        }

        JsonNode results = response.get("results");
        if (results == null || results.isNull()) {
            results = response.get("data");
        }
        if (results == null || !results.isArray() || results.isEmpty()) {
            log.warn("Rerank 响应缺少有效结果，降级使用 RRF 结果");
            return new ParsedScores(limit(candidates, maxResults), false);
        }

        List<RetrievalCandidate> scoredCandidates = new ArrayList<>(results.size());
        Set<Integer> seenIndexes = new HashSet<>();
        for (JsonNode item : results) {
            if (item == null || !item.isObject()) {
                log.warn("Rerank 响应结果元素类型无效，降级使用 RRF 结果: valueType={}",
                        item == null ? "null" : item.getNodeType());
                return new ParsedScores(limit(candidates, maxResults), false);
            }

            JsonNode indexNode = item.get("index");
            if (indexNode == null || indexNode.isNull()) {
                indexNode = item.get("document_index");
            }
            JsonNode scoreNode = item.get("relevance_score");
            if (scoreNode == null || scoreNode.isNull()) {
                scoreNode = item.get("score");
            }
            if (indexNode == null || !indexNode.isIntegralNumber()
                    || scoreNode == null || !scoreNode.isNumber()) {
                log.warn("Rerank 响应结果字段类型无效，降级使用 RRF 结果");
                return new ParsedScores(limit(candidates, maxResults), false);
            }

            int index = indexNode.intValue();
            double score = scoreNode.doubleValue();
            if (index < 0 || index >= candidates.size()
                    || !seenIndexes.add(index)
                    || !Double.isFinite(score)) {
                log.warn("Rerank 响应索引或分数无效，降级使用 RRF 结果");
                return new ParsedScores(limit(candidates, maxResults), false);
            }
            RetrievalCandidate candidate = candidates.get(index);
            scoredCandidates.add(new RetrievalCandidate(
                    candidate.embeddingId(),
                    candidate.knowledgeBaseId(),
                    candidate.documentId(),
                    candidate.versionId(),
                    candidate.chunkId(),
                    candidate.content(),
                    candidate.documentTitle(),
                    candidate.knowledgeBaseName(),
                    candidate.chunkIndex(),
                    score));
        }

        double effectiveMinScore = Math.max(0.0D, minScore);
        return new ParsedScores(scoredCandidates.stream()
                .filter(candidate -> effectiveMinScore <= 0.0D || candidate.score() >= effectiveMinScore)
                .sorted(Comparator.comparing(RetrievalCandidate::score).reversed())
                .limit(Math.max(1, maxResults))
                .toList(), true);
    }

    private org.example.ai_agent.knowledge.domain.RetrievalOutcome.Channel channel(
            org.example.ai_agent.knowledge.domain.RetrievalOutcome.ChannelStatus status, long started) {
        return new org.example.ai_agent.knowledge.domain.RetrievalOutcome.Channel(
                "Rerank", status, (System.nanoTime() - started) / 1_000_000);
    }

    private record ParsedScores(List<RetrievalCandidate> candidates, boolean valid) { }

    private List<RetrievalCandidate> limit(List<RetrievalCandidate> candidates, int maxResults) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        return candidates.stream()
                .limit(Math.max(1, maxResults))
                .toList();
    }
}
