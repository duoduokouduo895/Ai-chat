package org.example.ai_agent.knowledge.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.document.domain.DocumentProcessingConstants;
import org.example.ai_agent.knowledge.domain.KnowledgeVisibilityScope;
import org.example.ai_agent.knowledge.entity.KnowledgeChunkDocument;
import org.example.ai_agent.knowledge.dto.KnowledgeChunkIndexProjection;
import org.example.ai_agent.knowledge.repository.KnowledgeDocumentChunkRepository;
import org.example.ai_agent.common.observability.KnowledgeSearchTelemetry;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.core.ReactiveElasticsearchOperations;
import org.springframework.data.elasticsearch.core.query.DeleteQuery;
import org.springframework.data.elasticsearch.core.query.StringQuery;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Service
public class KnowledgeChunkSearchServiceImpl implements KnowledgeChunkSearchService {

    private static final String KNOWLEDGE_BASE_STATUS_ACTIVE = "ACTIVE";
    private static final ObjectMapper QUERY_MAPPER = new ObjectMapper();

    private final KnowledgeDocumentChunkRepository chunkRepository;
    private final ReactiveElasticsearchOperations elasticsearchOperations;
    private final KnowledgeSearchTelemetry searchTelemetry;
    private final ActiveKnowledgeChunks activeChunks;
    private final AtomicBoolean indexChecked = new AtomicBoolean(false);

    public KnowledgeChunkSearchServiceImpl(KnowledgeDocumentChunkRepository chunkRepository,
                                           ReactiveElasticsearchOperations elasticsearchOperations,
                                           KnowledgeSearchTelemetry searchTelemetry, ActiveKnowledgeChunks activeChunks) {
        this.chunkRepository = chunkRepository;
        this.elasticsearchOperations = elasticsearchOperations;
        this.searchTelemetry = searchTelemetry;
        this.activeChunks = activeChunks;
    }

    @Override
    public Flux<KnowledgeChunkSearchHit> searchAuthorizedChunks(SearchRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()
                || request.authorizedKnowledgeBaseIds() == null
                || request.authorizedKnowledgeBaseIds().isEmpty()) {
            return Flux.empty();
        }
        int queryLength = request.query().length();

        return searchTelemetry.observe(ensureIndex()
                .then(activeChunks.ids(request.authorizedKnowledgeBaseIds(),
                        request.requesterUserId(), request.admin(), request.maintainer()))
                .flatMapMany(ids -> ids.isEmpty() ? Flux.empty()
                        : elasticsearchOperations.search(buildSearchQuery(request, ids), KnowledgeChunkDocument.class))
                .filter(hit -> hit.getContent().getChunkId() != null)
                .map(hit -> new KnowledgeChunkSearchHit(hit.getContent(), hit.getScore()))
                .collectList()
                .flatMapMany(hits -> activeChunks.visibleCandidateIds(request.authorizedKnowledgeBaseIds(),
                                hits.stream().map(hit -> hit.document().getChunkId()).toList(),
                                request.requesterUserId(), request.admin(), request.maintainer())
                        .flatMapMany(visibleIds -> Flux.fromIterable(hits)
                                .filter(hit -> visibleIds.contains(hit.document().getChunkId()))))
                .doOnComplete(() -> log.info("知识库 BM25 检索完成: queryLength={}, knowledgeBaseCount={}, maxResults={}",
                        queryLength, request.authorizedKnowledgeBaseIds().size(), request.maxResults()))
                .onErrorResume(error -> {
                    if (isIndexMissing(error)) {
                        log.warn("知识库 BM25 索引不存在，返回空结果: errorType={}",
                                error.getClass().getSimpleName());
                        return Flux.empty();
                    }
                    log.error("知识库 BM25 检索失败: queryLength={}, errorType={}",
                            queryLength, error.getClass().getSimpleName());
                    return Flux.error(error);
                }));
    }

    @Override
    public Mono<Void> deleteVersionChunks(List<Long> chunkIds) {
        if (chunkIds.isEmpty()) return Mono.empty();
        StringQuery query = new StringQuery(toJson(Map.of("terms", Map.of("chunkId", chunkIds))));
        return elasticsearchOperations.delete(DeleteQuery.builder(query).build(), KnowledgeChunkDocument.class)
                .then().onErrorResume(error -> isIndexMissing(error) ? Mono.empty() : Mono.error(error));
    }

    @Override
    public Mono<Void> indexVersionChunks(Long documentId, Long versionId) {
        return ensureIndex()
                        .thenMany(chunkRepository.findIndexRowsByVersionId(versionId)
                                .map(row -> {
                                    row.setDocumentParseStatus("COMPLETED");
                                    return toDocument(row);
                                }).buffer(100).concatMap(this::saveBatch))
                        .then(elasticsearchOperations.indexOps(KnowledgeChunkDocument.class).refresh())
                        .then();
    }

    @Override
    public Mono<Void> indexDocumentChunks(Long documentId) {
        if (documentId == null || documentId <= 0) {
            return Mono.empty();
        }
        return ensureIndex()
                .then(deleteDocumentChunks(documentId))
                .thenMany(chunkRepository.findIndexRowsByDocumentId(documentId)
                        .map(this::toDocument)
                        .buffer(100)
                        .concatMap(this::saveBatch))
                .then()
                .doOnSuccess(unused -> log.info("知识库 BM25 文档块索引刷新完成: documentId={}", documentId));
    }

    @Override
    public Mono<Void> refreshKnowledgeBaseChunks(Long knowledgeBaseId) {
        if (knowledgeBaseId == null || knowledgeBaseId <= 0) {
            return Mono.empty();
        }
        return ensureIndex()
                .then(deleteKnowledgeBaseChunks(knowledgeBaseId))
                .thenMany(chunkRepository.findIndexRowsByKnowledgeBaseId(knowledgeBaseId)
                        .map(this::toDocument)
                        .buffer(100)
                        .concatMap(this::saveBatch))
                .then()
                .doOnSuccess(unused -> log.info("知识库 BM25 索引按知识库刷新完成: knowledgeBaseId={}", knowledgeBaseId));
    }

    @Override
    public Mono<Void> deleteDocumentChunks(Long documentId) {
        if (documentId == null || documentId <= 0) {
            return Mono.empty();
        }
        return ensureIndex()
                .then(elasticsearchOperations.delete(termDeleteQuery("documentId", documentId), KnowledgeChunkDocument.class))
                .doOnSuccess(deleted -> log.info("知识库 BM25 文档索引删除完成: documentId={}, deleted={}", documentId, deleted))
                .then()
                .onErrorResume(error -> isIndexMissing(error) ? Mono.empty() : Mono.error(error));
    }

    @Override
    public Mono<Void> deleteKnowledgeBaseChunks(Long knowledgeBaseId) {
        if (knowledgeBaseId == null || knowledgeBaseId <= 0) {
            return Mono.empty();
        }
        return ensureIndex()
                .then(elasticsearchOperations.delete(termDeleteQuery("knowledgeBaseId", knowledgeBaseId), KnowledgeChunkDocument.class))
                .doOnSuccess(deleted -> log.info("知识库 BM25 知识库索引删除完成: knowledgeBaseId={}, deleted={}",
                        knowledgeBaseId, deleted))
                .then()
                .onErrorResume(error -> isIndexMissing(error) ? Mono.empty() : Mono.error(error));
    }

    @Override
    public Mono<Void> rebuildAllChunks() {
        return ensureIndex()
                .then(elasticsearchOperations.indexOps(KnowledgeChunkDocument.class).delete())
                .then(elasticsearchOperations.indexOps(KnowledgeChunkDocument.class).createWithMapping())
                .thenMany(chunkRepository.findAllIndexRows()
                        .map(this::toDocument)
                        .buffer(100)
                        .concatMap(this::saveBatch))
                .then()
                .doOnSuccess(unused -> log.info("知识库 BM25 索引全量重建完成"));
    }

    private Mono<Void> ensureIndex() {
        if (indexChecked.get()) {
            return Mono.empty();
        }
        return elasticsearchOperations.indexOps(KnowledgeChunkDocument.class)
                .exists()
                .flatMap(exists -> exists
                        ? Mono.just(true)
                        : elasticsearchOperations.indexOps(KnowledgeChunkDocument.class).createWithMapping())
                .doOnSuccess(unused -> indexChecked.set(true))
                .then();
    }

    private Flux<KnowledgeChunkDocument> saveBatch(List<KnowledgeChunkDocument> documents) {
        return Flux.fromIterable(documents)
                .flatMap(elasticsearchOperations::save);
    }

    StringQuery buildSearchQuery(SearchRequest request, List<Long> visibleChunkIds) {
        Map<String, Object> boolClause = new LinkedHashMap<>();
        List<Map<String, Object>> mustClauses = new ArrayList<>();
        List<Map<String, Object>> filterClauses = new ArrayList<>();

        mustClauses.add(Map.of("match", Map.of("content", request.query())));
        filterClauses.add(Map.of("terms", Map.of("chunkId", visibleChunkIds)));

        filterClauses.add(Map.of("term", Map.of("knowledgeBaseStatus", KNOWLEDGE_BASE_STATUS_ACTIVE)));
        filterClauses.add(Map.of("term", Map.of("documentParseStatus", DocumentProcessingConstants.Status.COMPLETED)));
        filterClauses.add(Map.of("terms", Map.of("knowledgeBaseId", request.authorizedKnowledgeBaseIds())));

        if (!request.admin()) {
            List<Map<String, Object>> permissionShould = new ArrayList<>();
            permissionShould.add(Map.of("term", Map.of("knowledgeBaseVisibilityScope", KnowledgeVisibilityScope.TEAM_ALL.name())));
            permissionShould.add(Map.of("term", Map.of("knowledgeBaseIsPublic", true)));
            if (request.maintainer()) {
                permissionShould.add(Map.of("term", Map.of("knowledgeBaseVisibilityScope", KnowledgeVisibilityScope.MAINTAINER_ONLY.name())));
            }
            if (request.requesterUserId() != null && request.requesterUserId() > 0) {
                Map<String, Object> privateOwnerFilter = new LinkedHashMap<>();
                privateOwnerFilter.put("must", List.of(
                        Map.of("term", Map.of("knowledgeBaseCreatorId", request.requesterUserId()))
                ));
                privateOwnerFilter.put("must_not", List.of(
                        Map.of("term", Map.of("knowledgeBaseVisibilityScope", KnowledgeVisibilityScope.MAINTAINER_ONLY.name()))
                ));
                permissionShould.add(Map.of("bool", privateOwnerFilter));
            }
            Map<String, Object> permissionBool = new LinkedHashMap<>();
            permissionBool.put("should", permissionShould);
            permissionBool.put("minimum_should_match", 1);
            filterClauses.add(Map.of("bool", permissionBool));
        }

        boolClause.put("must", mustClauses);
        boolClause.put("filter", filterClauses);

        StringQuery query = new StringQuery(toJson(Map.of("bool", boolClause)));
        query.setPageable(PageRequest.of(0, Math.max(1, request.maxResults())));
        return query;
    }

    DeleteQuery termDeleteQuery(String field, Object value) {
        StringQuery query = new StringQuery(toJson(Map.of("term", Map.of(field, value))));
        return DeleteQuery.builder(query).build();
    }

    private String toJson(Object value) {
        try {
            return QUERY_MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("序列化 Elasticsearch 查询失败", error);
        }
    }

    private KnowledgeChunkDocument toDocument(KnowledgeChunkIndexProjection row) {
        KnowledgeVisibilityScope scope = KnowledgeVisibilityScope.resolve(
                row.getKnowledgeBaseVisibilityScope(), row.getKnowledgeBaseIsPublic());
        return new KnowledgeChunkDocument(
                row.getChunkId().toString(),
                row.getChunkId(),
                row.getDocumentId(),
                row.getVersionId(),
                row.getGeneration(),
                row.getKnowledgeBaseId(),
                row.getChunkIndex(),
                row.getContent(),
                defaultText(row.getDocumentTitle(), "未知文档"),
                defaultText(row.getKnowledgeBaseName(), "未知知识库"),
                row.getKnowledgeBaseCreatorId(),
                scope.toLegacyPublicFlag(),
                scope.name(),
                row.getDocumentUploaderId(),
                row.getKnowledgeBaseStatus(),
                row.getDocumentParseStatus(),
                row.getDocumentEmbeddingStatus(),
                row.getChunkEmbeddingStatus(),
                row.getCreatedAt(),
                row.getUpdatedAt()
        );
    }

    private String defaultText(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private boolean isIndexMissing(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains("index_not_found_exception")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
