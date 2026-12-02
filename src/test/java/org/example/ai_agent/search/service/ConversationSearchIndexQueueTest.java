package org.example.ai_agent.search.service;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("minimal")
@Tag("high-risk")
class ConversationSearchIndexQueueTest {

    @Test
    void boundsPendingAndCoalescesRebuildUntilShutdown() {
        SearchService service = mock(SearchService.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ConversationSearchIndexQueue queue = new ConversationSearchIndexQueue(service, registry, 2, 10_000);
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        when(service.rebuildAllIndexes()).thenReturn(Mono.<Void>never().doOnCancel(() -> cancelled.set(true)));
        queue.enqueueUpsert(1L);
        queue.enqueueUpsert(2L);
        queue.enqueueUpsert(3L);
        queue.enqueueDelete(1L);
        org.junit.jupiter.api.Assertions.assertEquals(2, registry.get("search.index.queue.pending").gauge().value());
        org.junit.jupiter.api.Assertions.assertEquals(1, registry.counter("search.index.queue.overflow").count());
        queue.drainPendingTasks();
        queue.drainPendingTasks();
        verify(service).rebuildAllIndexes();
        queue.stop();
        org.junit.jupiter.api.Assertions.assertTrue(cancelled.get());
        queue.drainPendingTasks();
        verify(service).rebuildAllIndexes();
    }

    @Test
    void shouldCoalescePendingOperationsAndLetDeleteWin() {
        SearchService searchService = mock(SearchService.class);
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        ConversationSearchIndexQueue queue = new ConversationSearchIndexQueue(
                searchService, meterRegistry, 4, 10_000);

        when(searchService.deleteConversationIndex(9L)).thenReturn(Mono.empty());

        queue.enqueueUpsert(9L);
        queue.enqueueUpsert(9L);
        queue.enqueueDelete(9L);
        queue.start();

        verify(searchService).deleteConversationIndex(9L);
        verify(searchService, never()).indexConversation(9L);
        org.junit.jupiter.api.Assertions.assertEquals(
                2.0d, meterRegistry.counter("search.index.queue.coalesced").count());
        org.junit.jupiter.api.Assertions.assertEquals(
                0.0d, meterRegistry.get("search.index.queue.pending").gauge().value());

        queue.stop();
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisBackedModeSkipsStartupRebuildAndDrainsClaimedBatch() {
        SearchService searchService = mock(SearchService.class);
        ReactiveStringRedisTemplate redisTemplate = mock(ReactiveStringRedisTemplate.class);
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

        ConversationSearchIndexQueue queue = new ConversationSearchIndexQueue(
                searchService, meterRegistry, redisTemplate, 50, 10_000, true);

        org.junit.jupiter.api.Assertions.assertEquals(
                0.0d, meterRegistry.get("search.index.rebuild.required").gauge().value());

        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenAnswer(call -> call.getArgument(0, RedisScript.class).getResultType() == List.class
                        ? Flux.just(List.of("12", "UPSERT", "15", "DELETE")) : Flux.just(1L));
        when(searchService.indexConversation(12L)).thenReturn(Mono.empty());
        when(searchService.deleteConversationIndex(15L)).thenReturn(Mono.empty());

        StepVerifier.create(queue.drainRedisBatch()).verifyComplete();

        verify(searchService).indexConversation(12L);
        verify(searchService).deleteConversationIndex(15L);
        verify(searchService, never()).rebuildAllIndexes();
        org.junit.jupiter.api.Assertions.assertEquals(
                2.0d, meterRegistry.counter("search.index.queue.processed").count());
    }

    @Test
    @SuppressWarnings("unchecked")
    void finishesRedisClaimOnlyAfterIndexWriteSucceeds() {
        var searchService = mock(SearchService.class);
        var redisTemplate = mock(ReactiveStringRedisTemplate.class);
        var queue = new ConversationSearchIndexQueue(searchService, new SimpleMeterRegistry(), redisTemplate,
                50, 1000, true);
        var indexWrite = Sinks.<Void>empty();
        var claimToken = new AtomicReference<String>();
        stubSingleClaim(redisTemplate, claimToken);
        when(searchService.indexConversation(12L)).thenReturn(indexWrite.asMono());

        StepVerifier.create(queue.drainRedisBatch())
                .then(() -> {
                    verify(searchService).indexConversation(12L);
                    verify(redisTemplate).execute(any(RedisScript.class), anyList(), anyList());
                    assertTrue(indexWrite.tryEmitEmpty().isSuccess());
                })
                .verifyComplete();

        verify(redisTemplate).execute(any(RedisScript.class), anyList(),
                eq(List.of("12", claimToken.get() + ":UPSERT", "0")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void failedIndexWriteSchedulesRetryOfSameClaim() {
        var searchService = mock(SearchService.class);
        var redisTemplate = mock(ReactiveStringRedisTemplate.class);
        var meterRegistry = new SimpleMeterRegistry();
        var queue = new ConversationSearchIndexQueue(searchService, meterRegistry, redisTemplate, 50, 1000, true);
        var claimToken = new AtomicReference<String>();
        stubSingleClaim(redisTemplate, claimToken);
        when(searchService.indexConversation(12L)).thenReturn(Mono.error(new IllegalStateException("ES unavailable")));

        StepVerifier.create(queue.drainRedisBatch()).verifyComplete();

        verify(redisTemplate).execute(any(RedisScript.class), anyList(),
                eq(List.of("12", claimToken.get() + ":UPSERT", "1000")));
        assertEquals(1.0d, meterRegistry.counter("search.index.queue.failed").count());
        assertEquals(0.0d, meterRegistry.counter("search.index.queue.processed").count());
    }

    @SuppressWarnings("unchecked")
    private void stubSingleClaim(ReactiveStringRedisTemplate redisTemplate, AtomicReference<String> claimToken) {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList())).thenAnswer(call -> {
            RedisScript<?> script = call.getArgument(0);
            List<String> args = call.getArgument(2);
            if (script.getResultType() == List.class) {
                claimToken.set(args.get(1));
                return Flux.just(List.of("12", "UPSERT"));
            }
            return Flux.just(1L);
        });
    }
}
