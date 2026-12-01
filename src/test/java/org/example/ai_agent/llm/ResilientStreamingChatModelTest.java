package org.example.ai_agent.llm;

import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ResilientStreamingChatModelTest {

    @Test
    void fallsBackBeforeFirstTokenTripsCircuitAndRecoversAfterCooldown() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-29T00:00:00Z"));
        StreamingCircuitBreaker breaker = new StreamingCircuitBreaker(2, Duration.ofSeconds(30), clock);
        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();

        StreamingChatModel primary = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                int call = primaryCalls.incrementAndGet();
                if (call <= 2) {
                    handler.onError(new RuntimeException("HTTP 429 Too Many Requests"));
                    return;
                }
                handler.onPartialResponse("主模型恢复");
                handler.onCompleteResponse((ChatResponse) null);
            }
        };
        StreamingChatModel fallback = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                fallbackCalls.incrementAndGet();
                handler.onPartialResponse("备选模型回答");
                handler.onCompleteResponse((ChatResponse) null);
            }
        };

        ResilientStreamingChatModel model = new ResilientStreamingChatModel(
                primary, "chat-primary", fallback, "chat-backup", breaker);

        // 1st failure -> fallback
        assertEquals(List.of("备选模型回答"), invoke(model).chunks());
        assertEquals(StreamingCircuitBreaker.State.CLOSED, breaker.currentState());

        // 2nd failure -> trips circuit OPEN + fallback
        assertEquals(List.of("备选模型回答"), invoke(model).chunks());
        assertEquals(StreamingCircuitBreaker.State.OPEN, breaker.currentState());

        // 3rd call while OPEN -> skips primary entirely and routes straight to fallback
        assertEquals(List.of("备选模型回答"), invoke(model).chunks());
        assertEquals(2, primaryCalls.get());
        assertEquals(3, fallbackCalls.get());

        // Advance past cooldown -> HALF_OPEN probe succeeds and closes circuit
        clock.advance(Duration.ofSeconds(31));
        assertEquals(StreamingCircuitBreaker.State.HALF_OPEN, breaker.currentState());
        assertEquals(List.of("主模型恢复"), invoke(model).chunks());
        assertEquals(3, primaryCalls.get());
        assertEquals(StreamingCircuitBreaker.State.CLOSED, breaker.currentState());
    }

    @Test
    void neverSwitchesToFallbackAfterFirstTokenHasStreamed() {
        StreamingCircuitBreaker breaker = new StreamingCircuitBreaker(3, Duration.ofSeconds(30));
        AtomicInteger fallbackCalls = new AtomicInteger();

        StreamingChatModel primary = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                handler.onPartialResponse("半截回答");
                handler.onError(new RuntimeException("HTTP 503 Service Unavailable"));
            }
        };
        StreamingChatModel fallback = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                fallbackCalls.incrementAndGet();
                handler.onPartialResponse("不应该出现");
            }
        };

        ResilientStreamingChatModel model = new ResilientStreamingChatModel(
                primary, "chat-primary", fallback, "chat-backup", breaker);

        Result result = invoke(model);
        assertEquals(List.of("半截回答"), result.chunks());
        assertNotNull(result.error());
        assertEquals(0, fallbackCalls.get());
    }

    @Test
    void nonRetryableHalfOpenErrorAllowsAnotherProbe() {
        var clock = new MutableClock(Instant.EPOCH);
        var breaker = new StreamingCircuitBreaker(1, Duration.ofSeconds(30), clock);
        var rejected = new IllegalArgumentException("HTTP 400 Invalid Request");
        var primaryCalls = new AtomicInteger();
        StreamingChatModel primary = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                switch (primaryCalls.incrementAndGet()) {
                    case 1 -> handler.onError(new RuntimeException("HTTP 503 Service Unavailable"));
                    case 2 -> handler.onError(rejected);
                    default -> handler.onPartialResponse("主模型恢复");
                }
            }
        };
        var model = new ResilientStreamingChatModel(primary, "primary", null, null, breaker);

        invoke(model);
        clock.advance(Duration.ofSeconds(31));
        assertSame(rejected, invoke(model).error());
        assertEquals(StreamingCircuitBreaker.State.HALF_OPEN, breaker.currentState());
        assertEquals(List.of("主模型恢复"), invoke(model).chunks());
        assertEquals(StreamingCircuitBreaker.State.CLOSED, breaker.currentState());
    }

    @Test
    void lateErrorFromClosedPeriodDoesNotReleaseCurrentProbe() {
        var clock = new MutableClock(Instant.EPOCH);
        var breaker = new StreamingCircuitBreaker(1, Duration.ofSeconds(30), clock);
        var closedRequest = new AtomicReference<StreamingChatResponseHandler>();
        var probe = new AtomicReference<StreamingChatResponseHandler>();
        var primaryCalls = new AtomicInteger();
        StreamingChatModel primary = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                switch (primaryCalls.incrementAndGet()) {
                    case 1 -> closedRequest.set(handler);
                    case 2 -> handler.onError(new RuntimeException("HTTP 503 Service Unavailable"));
                    case 3 -> probe.set(handler);
                    default -> handler.onPartialResponse("主模型恢复");
                }
            }
        };
        var model = new ResilientStreamingChatModel(primary, "primary", null, null, breaker);

        invoke(model);
        invoke(model);
        clock.advance(Duration.ofSeconds(31));
        assertNull(invoke(model).error());
        closedRequest.get().onError(new IllegalArgumentException("HTTP 400 Invalid Request"));
        assertNotNull(invoke(model).error());
        assertEquals(3, primaryCalls.get());

        probe.get().onError(new IllegalArgumentException("HTTP 400 Invalid Request"));
        assertEquals(List.of("主模型恢复"), invoke(model).chunks());
    }

    @Test
    void synchronousExceptionDoesNotHoldProbeOpen() {
        var clock = new MutableClock(Instant.EPOCH);
        var breaker = new StreamingCircuitBreaker(1, Duration.ofSeconds(30), clock);
        var rejected = new IllegalArgumentException("Invalid Request");
        var primaryCalls = new AtomicInteger();
        StreamingChatModel primary = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                switch (primaryCalls.incrementAndGet()) {
                    case 1 -> handler.onError(new RuntimeException("HTTP 503 Service Unavailable"));
                    case 2 -> throw rejected;
                    default -> handler.onPartialResponse("主模型恢复");
                }
            }
        };
        var model = new ResilientStreamingChatModel(primary, "primary", null, null, breaker);

        invoke(model);
        clock.advance(Duration.ofSeconds(31));
        assertSame(rejected, assertThrows(IllegalArgumentException.class, () -> invoke(model)));
        assertEquals(List.of("主模型恢复"), invoke(model).chunks());
    }

    private Result invoke(StreamingChatModel model) {
        List<String> chunks = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        ChatRequest request = ChatRequest.builder().messages(List.of(UserMessage.from("你好"))).build();
        model.chat(request, new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partialResponse) {
                chunks.add(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
            }

            @Override
            public void onError(Throwable throwable) {
                error.set(throwable);
            }
        });
        return new Result(chunks, error.get());
    }

    private record Result(List<String> chunks, Throwable error) { }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
