package org.example.ai_agent.search.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 将 Elasticsearch 索引更新从会话写入主链中解耦。
 * <p>Redis 队列在 Elasticsearch 写入成功后确认任务，过期租约可由其他实例接管。
 * Redis 写入失败时使用本地有界队列及全量重建兜底。</p>
 */
@Slf4j
@Service
public class ConversationSearchIndexQueue {

    static final String REDIS_PENDING_KEY = "search:index:pending";
    // Hash tags keep the new keys in the same Redis Cluster slot as the existing pending hash.
    static final String REDIS_IN_FLIGHT_KEY = "{" + REDIS_PENDING_KEY + "}:in-flight";
    static final String REDIS_LEASES_KEY = "{" + REDIS_PENDING_KEY + "}:leases";
    private static final List<String> REDIS_QUEUE_KEYS = List.of(REDIS_PENDING_KEY, REDIS_IN_FLIGHT_KEY, REDIS_LEASES_KEY);
    private static final int REDIS_CLAIM_BATCH_SIZE = 20;
    private static final Duration REDIS_LEASE = Duration.ofMinutes(2);
    private static final Duration REDIS_DRAIN_TIMEOUT = REDIS_LEASE.minusSeconds(30);

    /**
     * 原子写入并合并同一会话的操作（DELETE 优先覆盖 UPSERT）。
     * 返回 1 表示命中合并，0 表示新增任务。
     */
    private static final DefaultRedisScript<Long> REDIS_ENQUEUE_COALESCE = new DefaultRedisScript<>("""
            local existing = redis.call('HGET', KEYS[1], ARGV[1])
            local incoming = ARGV[2]
            local merged = incoming
            if existing == 'DELETE' or incoming == 'DELETE' then
                merged = 'DELETE'
            end
            redis.call('HSET', KEYS[1], ARGV[1], merged)
            redis.call('PERSIST', KEYS[1])
            if existing then
                return 1
            end
            return 0
            """, Long.class);

    /**
     * 原子接管过期租约和认领新任务。同一会话在有效租约内只交给一个实例。
     * 待处理 Hash 保留旧格式，认领时先写入持久的处理中记录。
     */
    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> REDIS_CLAIM_BATCH = new DefaultRedisScript<>("""
            redis.replicate_commands()
            local limit = tonumber(ARGV[1])
            local token = ARGV[2]
            local time = redis.call('TIME')
            local now = time[1] * 1000 + math.floor(time[2] / 1000)
            local deadline = now + tonumber(ARGV[3])
            local result = {}
            local function claim(id, op)
                redis.call('HSET', KEYS[2], id, token .. ':' .. op)
                redis.call('ZADD', KEYS[3], deadline, id)
                redis.call('HDEL', KEYS[1], id)
                table.insert(result, id)
                table.insert(result, op)
            end

            redis.call('PERSIST', KEYS[1])
            for _, id in ipairs(redis.call('ZRANGEBYSCORE', KEYS[3], '-inf', now, 'LIMIT', 0, limit)) do
                local previous = redis.call('HGET', KEYS[2], id)
                if previous then
                    local op = string.match(previous, ':(.*)$')
                    if redis.call('HGET', KEYS[1], id) == 'DELETE' then
                        op = 'DELETE'
                    end
                    claim(id, op)
                else
                    redis.call('ZREM', KEYS[3], id)
                end
            end
            if #result < limit * 2 then
                for _, id in ipairs(redis.call('HKEYS', KEYS[1])) do
                    if redis.call('HEXISTS', KEYS[2], id) == 0 then
                        claim(id, redis.call('HGET', KEYS[1], id))
                        if #result >= limit * 2 then
                            break
                        end
                    end
                end
            end
            return result
            """, List.class);

    private static final DefaultRedisScript<Long> REDIS_FINISH_CLAIM = new DefaultRedisScript<>("""
            redis.replicate_commands()
            local id = ARGV[1]
            if redis.call('HGET', KEYS[2], id) ~= ARGV[2] then
                return 0
            end
            local retryDelay = tonumber(ARGV[3])
            if retryDelay > 0 then
                local time = redis.call('TIME')
                local now = time[1] * 1000 + math.floor(time[2] / 1000)
                redis.call('ZADD', KEYS[3], now + retryDelay, id)
            else
                redis.call('HDEL', KEYS[2], id)
                redis.call('ZREM', KEYS[3], id)
            end
            return 1
            """, Long.class);

    private final SearchService searchService;
    private final ReactiveStringRedisTemplate redisTemplate;
    private final boolean redisBacked;
    private final Sinks.Many<Long> tasks;
    private final ConcurrentMap<Long, Operation> pendingTasks = new ConcurrentHashMap<>();
    private final Set<Long> scheduledConversationIds = ConcurrentHashMap.newKeySet();
    private final Counter enqueuedCounter;
    private final Counter coalescedCounter;
    private final Counter deferredCounter;
    private final Counter processedCounter;
    private final Counter failedCounter;
    private final Duration retryInterval;
    private final int pendingCapacity;
    private final AtomicBoolean rebuildRequired;
    private final AtomicBoolean rebuilding = new AtomicBoolean();
    private final AtomicBoolean drainingRedis = new AtomicBoolean();
    private final Counter overflowCounter;
    private Disposable worker;
    private Disposable retryWorker;
    private Disposable rebuildWorker;
    private volatile boolean stopped;

    public ConversationSearchIndexQueue(
            SearchService searchService,
            MeterRegistry meterRegistry,
            int queueCapacity,
            long retryIntervalMs) {
        this(searchService, meterRegistry, null, queueCapacity, retryIntervalMs, false);
    }

    @Autowired
    public ConversationSearchIndexQueue(
            SearchService searchService,
            MeterRegistry meterRegistry,
            @Autowired(required = false) ReactiveStringRedisTemplate redisTemplate,
            @Value("${search.index-sync.queue-capacity:500}") int queueCapacity,
            @Value("${search.index-sync.retry-interval-ms:1000}") long retryIntervalMs,
            @Value("${search.index-sync.redis-backed:true}") boolean redisBacked) {
        this.searchService = searchService;
        this.redisTemplate = redisTemplate;
        this.redisBacked = redisBacked && redisTemplate != null;
        this.pendingCapacity = Math.max(1, queueCapacity);
        // Redis 持久化模式下重启不丢增量任务，无需每次启动强制全量重建 ES
        this.rebuildRequired = new AtomicBoolean(!this.redisBacked);
        this.overflowCounter = meterRegistry.counter("search.index.queue.overflow");
        Gauge.builder("search.index.rebuild.required", rebuildRequired, value -> value.get() ? 1 : 0)
                .register(meterRegistry);
        this.tasks = Sinks.many().unicast()
                .onBackpressureBuffer(new ArrayBlockingQueue<>(Math.max(1, queueCapacity)));
        this.retryInterval = Duration.ofMillis(Math.max(100, retryIntervalMs));
        this.enqueuedCounter = meterRegistry.counter("search.index.queue.enqueued");
        this.coalescedCounter = meterRegistry.counter("search.index.queue.coalesced");
        this.deferredCounter = meterRegistry.counter("search.index.queue.deferred");
        this.processedCounter = meterRegistry.counter("search.index.queue.processed");
        this.failedCounter = meterRegistry.counter("search.index.queue.failed");
        Gauge.builder("search.index.queue.pending", pendingTasks, ConcurrentMap::size)
                .register(meterRegistry);
    }

    @PostConstruct
    public void start() {
        worker = tasks.asFlux()
                .concatMap(this::executeLocal)
                .subscribe(
                        ignored -> {
                        },
                        error -> log.error("会话搜索索引后台队列异常终止: errorType={}",
                                error.getClass().getSimpleName())
                );
        retryWorker = Flux.interval(retryInterval)
                .flatMap(ignored -> {
                    drainPendingTasks();
                    return drainRedisBatch();
                })
                .subscribe();
    }

    public void enqueueUpsert(Long conversationId) {
        mergeAndSchedule(conversationId, Operation.UPSERT);
    }

    public void enqueueDelete(Long conversationId) {
        mergeAndSchedule(conversationId, Operation.DELETE);
    }

    private Mono<Void> executeLocal(Long conversationId) {
        scheduledConversationIds.remove(conversationId);
        Operation pendingOperation = pendingTasks.remove(conversationId);
        if (pendingOperation == null) {
            return Mono.empty();
        }
        return writeIndex(conversationId, pendingOperation)
                .onErrorResume(error -> {
                    recordWriteFailure(conversationId, pendingOperation, false, error);
                    retain(conversationId, pendingOperation);
                    return Mono.empty();
                });
    }

    private Mono<Void> writeIndex(Long conversationId, Operation operation) {
        return Mono.defer(() -> operation == Operation.UPSERT
                ? searchService.indexConversation(conversationId)
                : searchService.deleteConversationIndex(conversationId))
                .doOnSuccess(ignored -> processedCounter.increment());
    }

    private void recordWriteFailure(Long conversationId, Operation operation, boolean fromRedis, Throwable error) {
        failedCounter.increment();
        log.error("会话搜索索引后台同步失败: conversationId={}, operation={}, fromRedis={}, errorType={}",
                conversationId, operation, fromRedis, error.getClass().getSimpleName());
    }

    private void mergeAndSchedule(Long conversationId, Operation operation) {
        if (conversationId == null || conversationId <= 0) {
            log.warn("忽略无效的会话索引任务: conversationId={}, operation={}", conversationId, operation);
            return;
        }

        if (redisBacked) {
            enqueueRedis(conversationId, operation)
                    .subscribe(ignored -> { }, error -> {
                        log.warn("Redis 搜索同步队列写入失败，降级本地队列并标记重建: conversationId={}, errorType={}",
                                conversationId, error.getClass().getSimpleName());
                        rebuildRequired.set(true);
                        retain(conversationId, operation);
                        schedule(conversationId);
                    });
            return;
        }

        retain(conversationId, operation);
        schedule(conversationId);
    }

    Mono<Void> enqueueRedis(Long conversationId, Operation operation) {
        return redisTemplate.execute(
                        REDIS_ENQUEUE_COALESCE,
                        List.of(REDIS_PENDING_KEY),
                        List.of(conversationId.toString(), operation.name()))
                .single(0L)
                .doOnNext(coalesced -> {
                    if (coalesced == 1L) {
                        coalescedCounter.increment();
                    } else {
                        enqueuedCounter.increment();
                    }
                })
                .then();
    }

    Mono<Void> drainRedisBatch() {
        return Mono.defer(() -> {
            if (!redisBacked || stopped || !drainingRedis.compareAndSet(false, true)) {
                return Mono.empty();
            }
            String claimToken = UUID.randomUUID().toString();
            return Mono.defer(() -> redisTemplate.execute(REDIS_CLAIM_BATCH, REDIS_QUEUE_KEYS,
                            List.of(Integer.toString(REDIS_CLAIM_BATCH_SIZE), claimToken,
                                    Long.toString(REDIS_LEASE.toMillis())))
                    .concatMapIterable(this::parseClaimedPairs)
                    .concatMap(task -> executeRedis(task, claimToken))
                    .then())
                    .timeout(REDIS_DRAIN_TIMEOUT)
                    .onErrorResume(error -> {
                        log.warn("消费 Redis 搜索同步批次失败: errorType={}", error.getClass().getSimpleName());
                        return Mono.empty();
                    })
                    .doFinally(signal -> drainingRedis.set(false));
        });
    }

    private List<ClaimedTask> parseClaimedPairs(List<?> raw) {
        List<ClaimedTask> tasks = new ArrayList<>(raw.size() / 2);
        for (int i = 0; i + 1 < raw.size(); i += 2) {
            tasks.add(new ClaimedTask(raw.get(i).toString(), raw.get(i + 1).toString()));
        }
        return tasks;
    }

    private Mono<Void> executeRedis(ClaimedTask task, String claimToken) {
        final long conversationId;
        final Operation operation;
        try {
            conversationId = Long.parseLong(task.id());
            operation = Operation.valueOf(task.operation());
        } catch (IllegalArgumentException invalid) {
            log.warn("跳过格式异常的 Redis 搜索索引任务: id={}, op={}", task.id(), task.operation());
            return finishRedisClaim(task, claimToken, 0);
        }
        return writeIndex(conversationId, operation)
                .thenReturn(true)
                .onErrorResume(error -> {
                    recordWriteFailure(conversationId, operation, true, error);
                    return Mono.just(false);
                })
                .flatMap(success -> finishRedisClaim(task, claimToken, success ? 0 : retryInterval.toMillis()));
    }

    private Mono<Void> finishRedisClaim(ClaimedTask task, String claimToken, long retryDelayMs) {
        return Mono.defer(() -> redisTemplate.execute(REDIS_FINISH_CLAIM, REDIS_QUEUE_KEYS,
                        List.of(task.id(), claimToken + ":" + task.operation(), Long.toString(retryDelayMs)))
                .then())
                .onErrorResume(error -> {
                    log.warn("更新 Redis 搜索索引任务租约失败: conversationId={}, errorType={}",
                            task.id(), error.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    private synchronized void retain(Long conversationId, Operation operation) {
        if (!pendingTasks.containsKey(conversationId) && pendingTasks.size() >= pendingCapacity) {
            overflowCounter.increment();
            rebuildRequired.set(true);
            return;
        }
        if (pendingTasks.containsKey(conversationId)) coalescedCounter.increment();
        pendingTasks.merge(conversationId, operation, this::mergeOperations);
    }

    private Operation mergeOperations(Operation current, Operation incoming) {
        return current == Operation.DELETE || incoming == Operation.DELETE
                ? Operation.DELETE
                : Operation.UPSERT;
    }

    private void schedule(Long conversationId) {
        if (!pendingTasks.containsKey(conversationId) || !scheduledConversationIds.add(conversationId)) {
            return;
        }

        Sinks.EmitResult result = tasks.tryEmitNext(conversationId);
        if (result.isFailure()) {
            scheduledConversationIds.remove(conversationId);
            deferredCounter.increment();
            log.warn("会话搜索索引后台队列暂时不可用，任务保留等待重投: conversationId={}, result={}",
                    conversationId, result);
            return;
        }
        enqueuedCounter.increment();
    }

    synchronized void drainPendingTasks() {
        if (stopped) return;
        pendingTasks.keySet().forEach(this::schedule);
        if (rebuildRequired.get() && rebuilding.compareAndSet(false, true)) {
            rebuildRequired.set(false);
            rebuildWorker = Mono.defer(searchService::rebuildAllIndexes)
                    .timeout(Duration.ofMinutes(10))
                    .onErrorResume(error -> {
                        rebuildRequired.set(true);
                        return Mono.delay(Duration.ofSeconds(30)).then();
                    })
                    .doFinally(signal -> rebuilding.set(false))
                    .subscribe();
        }
    }

    @PreDestroy
    public synchronized void stop() {
        stopped = true;
        tasks.tryEmitComplete();
        if (retryWorker != null) {
            retryWorker.dispose();
        }
        if (worker != null) {
            worker.dispose();
        }
        if (rebuildWorker != null) {
            rebuildWorker.dispose();
        }
    }

    private record ClaimedTask(String id, String operation) { }

    enum Operation {
        UPSERT,
        DELETE
    }
}
