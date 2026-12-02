package org.example.ai_agent.llm;

import java.time.Clock;
import java.time.Duration;

/**
 * 轻量级流式模型熔断器（CLOSED -> OPEN -> HALF_OPEN）。
 * 仅用于快速隔离持续异常的上游供应商，配合首字前自动降级使用。
 */
public class StreamingCircuitBreaker {

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    private final int failureThreshold;
    private final long openDurationMs;
    private final Clock clock;

    private State state = State.CLOSED;
    private int consecutiveFailures = 0;
    private long openUntilMillis = 0L;
    private Permission activePermission = new Permission();

    public StreamingCircuitBreaker(int failureThreshold, Duration openDuration) {
        this(failureThreshold, openDuration, Clock.systemUTC());
    }

    StreamingCircuitBreaker(int failureThreshold, Duration openDuration, Clock clock) {
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openDurationMs = Math.max(1000L, openDuration == null ? 30_000L : openDuration.toMillis());
        this.clock = clock;
    }

    synchronized Permission tryAcquirePermission() {
        if (state == State.CLOSED) {
            return activePermission;
        }
        if (state == State.OPEN && clock.millis() >= openUntilMillis) {
            state = State.HALF_OPEN;
            activePermission = new Permission();
            return activePermission;
        }
        return null;
    }

    synchronized void recordSuccess(Permission permission) {
        if (permission != activePermission) {
            return;
        }
        consecutiveFailures = 0;
        if (state == State.HALF_OPEN) {
            state = State.CLOSED;
            activePermission = new Permission();
        }
    }

    synchronized void recordFailure(Permission permission) {
        if (permission != activePermission) {
            return;
        }
        if (state == State.HALF_OPEN || ++consecutiveFailures >= failureThreshold) {
            state = State.OPEN;
            activePermission = null;
            openUntilMillis = clock.millis() + openDurationMs;
        }
    }

    synchronized void releaseProbe(Permission permission) {
        if (state == State.HALF_OPEN && permission == activePermission) {
            // Keep the elapsed cooldown so the next caller can probe immediately.
            state = State.OPEN;
            activePermission = null;
        }
    }

    public synchronized State currentState() {
        if (state == State.OPEN && clock.millis() >= openUntilMillis) {
            return State.HALF_OPEN;
        }
        return state;
    }

    // Each closed period and each individual probe has a distinct permission.
    static final class Permission {
        private Permission() {
        }
    }
}
