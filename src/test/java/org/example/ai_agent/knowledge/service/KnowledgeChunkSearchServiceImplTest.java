package org.example.ai_agent.knowledge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.example.ai_agent.common.observability.KnowledgeSearchTelemetry;
import org.example.ai_agent.knowledge.dto.KnowledgeChunkIndexProjection;
import org.example.ai_agent.knowledge.entity.KnowledgeChunkDocument;
import org.junit.jupiter.api.Test;
import org.springframework.data.elasticsearch.core.ReactiveElasticsearchOperations;
import org.springframework.data.elasticsearch.core.ReactiveIndexOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.query.DeleteQuery;
import org.springframework.data.elasticsearch.core.query.Query;
import org.springframework.data.elasticsearch.core.query.StringQuery;
import org.springframework.data.relational.core.mapping.Column;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KnowledgeChunkSearchServiceImplTest {

    @Test
    void nonAdminQueryAddsPermissionStatusAndChunkFilters() {
        KnowledgeChunkSearchServiceImpl service = new KnowledgeChunkSearchServiceImpl(null, null, null, null);

        StringQuery query = service.buildSearchQuery(new KnowledgeChunkSearchService.SearchRequest(
                "退款流程",
                List.of(10L, 11L),
                99L,
                false,
                20), List.of(15L, 16L));

        String source = query.getSource();
        assertTrue(source.contains("\"knowledgeBaseStatus\":\"ACTIVE\""));
        assertTrue(source.contains("\"documentParseStatus\":\"COMPLETED\""));
        assertTrue(source.contains("\"knowledgeBaseId\":[10,11]"));
        assertTrue(source.contains("\"chunkId\":[15,16]"));
        assertTrue(source.contains("\"knowledgeBaseVisibilityScope\":\"TEAM_ALL\""));
        assertTrue(source.contains("\"knowledgeBaseIsPublic\":true"));
        assertTrue(source.contains("\"knowledgeBaseCreatorId\":99"));
        assertTrue(source.contains("\"must_not\":[{\"term\":{\"knowledgeBaseVisibilityScope\":\"MAINTAINER_ONLY\"}}]"));
        assertFalse(source.contains("\"documentUploaderId\":99"));
        assertTrue(source.contains("\"minimum_should_match\":1"));
    }

    @Test
    void adminQueryStillFiltersStatusButSkipsUserOwnershipFilter() {
        KnowledgeChunkSearchServiceImpl service = new KnowledgeChunkSearchServiceImpl(null, null, null, null);

        StringQuery query = service.buildSearchQuery(new KnowledgeChunkSearchService.SearchRequest(
                "监控告警",
                List.of(12L),
                null,
                true,
                10), List.of(15L));

        String source = query.getSource();
        assertTrue(source.contains("\"knowledgeBaseStatus\":\"ACTIVE\""));
        assertTrue(source.contains("\"documentParseStatus\":\"COMPLETED\""));
        assertTrue(source.contains("\"knowledgeBaseId\":[12]"));
        assertFalse(source.contains("knowledgeBaseCreatorId"));
        assertFalse(source.contains("documentUploaderId"));
        assertFalse(source.contains("knowledgeBaseIsPublic"));
    }

    @Test
    void bm25QueryDoesNotRequireChunkEmbeddingStatus() {
        KnowledgeChunkSearchServiceImpl service = new KnowledgeChunkSearchServiceImpl(null, null, null, null);

        StringQuery query = service.buildSearchQuery(new KnowledgeChunkSearchService.SearchRequest(
                "导入失败",
                List.of(13L),
                88L,
                false,
                10), List.of(15L));

        assertFalse(query.getSource().contains("chunkEmbeddingStatus"));
        assertFalse(query.getSource().contains("documentEmbeddingStatus"));
    }

    @Test
    void searchRechecksOnlyReturnedChunksInOneBatchAndKeepsScoreOrder() {
        var activeChunks = mock(ActiveKnowledgeChunks.class);
        var elasticsearch = mock(ReactiveElasticsearchOperations.class);
        var index = mock(ReactiveIndexOperations.class);
        var baseIds = List.of(10L);
        var ranking = List.of(19L, 12L, 15L);
        when(elasticsearch.indexOps(KnowledgeChunkDocument.class)).thenReturn(index);
        when(index.exists()).thenReturn(Mono.just(true));
        when(activeChunks.ids(baseIds, 99L, false, false)).thenReturn(Mono.just(List.of(12L, 15L, 19L, 20L)));
        var hits = Flux.just(hit(19L, 8.0F), hit(12L, 6.0F), hit(15L, 3.0F));
        when(elasticsearch.search(any(Query.class), eq(KnowledgeChunkDocument.class))).thenReturn(hits);
        when(activeChunks.visibleCandidateIds(baseIds, ranking, 99L, false, false)).thenReturn(Mono.just(Set.of(19L, 15L)));

        var telemetry = new KnowledgeSearchTelemetry(new SimpleMeterRegistry(), new ObjectMapper());
        var service = new KnowledgeChunkSearchServiceImpl(null, elasticsearch, telemetry, activeChunks);
        var request = new KnowledgeChunkSearchService.SearchRequest("退款流程", baseIds, 99L, false, 3);
        StepVerifier.create(service.searchAuthorizedChunks(request)
                        .map(result -> Map.entry(result.document().getChunkId(), result.score())))
                .expectNext(Map.entry(19L, 8.0D), Map.entry(15L, 3.0D))
                .verifyComplete();

        var calls = inOrder(activeChunks, elasticsearch);
        calls.verify(activeChunks).ids(baseIds, 99L, false, false);
        calls.verify(elasticsearch).search(any(Query.class), eq(KnowledgeChunkDocument.class));
        calls.verify(activeChunks).visibleCandidateIds(baseIds, ranking, 99L, false, false);
        calls.verifyNoMoreInteractions();
    }

    @SuppressWarnings("unchecked")
    private SearchHit<KnowledgeChunkDocument> hit(long id, float score) {
        var document = new KnowledgeChunkDocument();
        document.setChunkId(id);
        SearchHit<KnowledgeChunkDocument> hit = mock(SearchHit.class);
        when(hit.getContent()).thenReturn(document);
        when(hit.getScore()).thenReturn(score);
        return hit;
    }

    @Test
    void deleteQueryUsesTermFilterRequiredByCurrentSpringDataApi() {
        KnowledgeChunkSearchServiceImpl service = new KnowledgeChunkSearchServiceImpl(null, null, null, null);

        DeleteQuery query = service.termDeleteQuery("documentId", 42L);

        assertTrue(((StringQuery) query.getQuery()).getSource().contains("\"documentId\":42"));
    }

    @Test
    void indexProjectionUsesExplicitR2dbcColumnNames() throws NoSuchFieldException {
        Map<String, String> expectedColumns = Map.ofEntries(
                Map.entry("chunkId", "chunk_id"),
                Map.entry("documentId", "document_id"),
                Map.entry("knowledgeBaseId", "knowledge_base_id"),
                Map.entry("chunkIndex", "chunk_index"),
                Map.entry("documentTitle", "document_title"),
                Map.entry("knowledgeBaseName", "knowledge_base_name"),
                Map.entry("knowledgeBaseCreatorId", "knowledge_base_creator_id"),
                Map.entry("knowledgeBaseIsPublic", "knowledge_base_is_public"),
                Map.entry("documentUploaderId", "document_uploader_id"),
                Map.entry("knowledgeBaseStatus", "knowledge_base_status"),
                Map.entry("documentParseStatus", "document_parse_status"),
                Map.entry("documentEmbeddingStatus", "document_embedding_status"),
                Map.entry("chunkEmbeddingStatus", "chunk_embedding_status"),
                Map.entry("createdAt", "created_at"),
                Map.entry("updatedAt", "updated_at")
        );

        for (Map.Entry<String, String> entry : expectedColumns.entrySet()) {
            Field field = KnowledgeChunkIndexProjection.class.getDeclaredField(entry.getKey());
            Column column = field.getAnnotation(Column.class);
            assertEquals(entry.getValue(), column.value(), entry.getKey());
        }
    }
}
