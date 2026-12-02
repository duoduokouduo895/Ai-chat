package org.example.ai_agent.knowledge.service;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.example.ai_agent.llm.AiModelRegistry;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class EmbeddingServiceImplTest {
    @Test
    @SuppressWarnings("unchecked")
    void searchKeepsScopeFiltersAndRechecksOnlyReturnedChunks() {
        var registry = mock(EmbeddingStoreRegistry.class);
        var activeChunks = mock(ActiveKnowledgeChunks.class);
        EmbeddingStore<TextSegment> store = mock(EmbeddingStore.class);
        var profile = new EmbeddingStoreRegistry.EmbeddingProfile("model", "v1", 2, "test-index", true);
        var baseIds = List.of(1L, 2L);
        var embedding = Embedding.from(new float[]{1, 0});
        var current = TextSegment.from("current", Metadata.from(Map.of(
                "knowledge_base_id", "1", "document_id", "8", "chunk_id", "10")));
        var stale = TextSegment.from("stale", Metadata.from(Map.of(
                "knowledge_base_id", "2", "document_id", "9", "chunk_id", "11")));
        when(registry.requireProfile("model", "test-index")).thenReturn(profile);
        when(registry.getStore(profile)).thenReturn(store);
        when(activeChunks.ids(baseIds)).thenReturn(Mono.just(List.of(10L, 11L, 12L)));
        when(store.search(any())).thenAnswer(invocation -> {
            dev.langchain4j.store.embedding.EmbeddingSearchRequest request = invocation.getArgument(0);
            assertTrue(request.filter().test(current.metadata()));
            assertTrue(request.filter().test(stale.metadata()));
            assertFalse(request.filter().test(Metadata.from(Map.of("knowledge_base_id", "3", "chunk_id", "10"))));
            assertFalse(request.filter().test(Metadata.from(Map.of("knowledge_base_id", "1", "chunk_id", "99"))));
            return new EmbeddingSearchResult<>(List.of(
                    new EmbeddingMatch<>(0.95D, "stale", embedding, stale),
                    new EmbeddingMatch<>(0.90D, "current", embedding, current)));
        });
        when(activeChunks.visibleCandidateIds(baseIds, List.of(11L, 10L))).thenReturn(Mono.just(Set.of(10L)));

        var service = new EmbeddingServiceImpl(mock(AiModelRegistry.class), registry, activeChunks);
        StepVerifier.create(service.searchSimilarEmbeddings(embedding, baseIds, 5, 0.7D, "model", "test-index"))
                .assertNext(results -> assertEquals(List.of(10L), results.stream()
                        .map(EmbeddingService.EmbeddingSearchResult::chunkId).toList()))
                .verifyComplete();
        verify(activeChunks).ids(baseIds);
        verify(activeChunks).visibleCandidateIds(baseIds, List.of(11L, 10L));
        verifyNoMoreInteractions(activeChunks);
    }

    @Test
    @SuppressWarnings("unchecked")
    void retryAfterPartialExternalWriteReusesIdsAndPreservesSegments() {
        var registry = mock(EmbeddingStoreRegistry.class);
        EmbeddingStore<TextSegment> store = mock(EmbeddingStore.class);
        var profile = new EmbeddingStoreRegistry.EmbeddingProfile("model", "v1", 2, "test-index", true);
        when(registry.requireProfile("model", "test-index")).thenReturn(profile);
        when(registry.getWritableStore(profile)).thenReturn(store);
        Map<String, TextSegment> persisted = new HashMap<>();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(invocation -> {
            List<String> ids = invocation.getArgument(0);
            List<TextSegment> segments = invocation.getArgument(2);
            persisted.put(ids.getFirst(), segments.getFirst());
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("simulated connection loss");
            for (int i = 0; i < ids.size(); i++) persisted.put(ids.get(i), segments.get(i));
            return null;
        }).when(store).addAll(anyList(), anyList(), anyList());
        var service = new EmbeddingServiceImpl(mock(AiModelRegistry.class), registry, mock(ActiveKnowledgeChunks.class));
        var operation = service.storeEmbeddings(1L, 2L, List.of(3L, 4L),
                List.of(Embedding.from(new float[]{1, 0}), Embedding.from(new float[]{0, 1})),
                List.of(TextSegment.from("first"), TextSegment.from("second")), "model", "test-index");
        StepVerifier.create(operation).expectError().verify();
        StepVerifier.create(operation).assertNext(ids -> assertEquals(2, ids.size())).verifyComplete();
        assertEquals(2, persisted.size());
        assertEquals("first", persisted.get(EmbeddingServiceImpl.stableEmbeddingId(profile, 2L, 3L)).text());
        assertNotEquals(EmbeddingServiceImpl.stableEmbeddingId(profile, 2L, 3L),
                EmbeddingServiceImpl.stableEmbeddingId(profile, 2L, 4L));
    }
}
