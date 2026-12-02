package org.example.ai_agent.llm;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.PartialResponse;
import dev.langchain4j.model.chat.response.PartialResponseContext;
import dev.langchain4j.model.chat.response.PartialThinking;
import dev.langchain4j.model.chat.response.PartialThinkingContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 带熔断与首字前自动降级的流式聊天模型包装器。
 * <ul>
 *   <li>当主模型熔断器处于 OPEN 状态且存在备选模型时，直接路由至备选模型，避免无意义等待；</li>
 *   <li>当主模型在吐出首个 token 之前发生网络/429/5xx 故障时，记录熔断并无缝切换至备选模型；</li>
 *   <li>一旦已经向前端吐出 token，严禁中途切换模型，防止拼接出语义割裂的回答。</li>
 * </ul>
 */
@Slf4j
public class ResilientStreamingChatModel implements StreamingChatModel {

    private final StreamingChatModel primary;
    private final String primaryAlias;
    private final StreamingChatModel fallback;
    private final String fallbackAlias;
    private final StreamingCircuitBreaker circuitBreaker;

    public ResilientStreamingChatModel(StreamingChatModel primary,
                                       String primaryAlias,
                                       StreamingChatModel fallback,
                                       String fallbackAlias,
                                       StreamingCircuitBreaker circuitBreaker) {
        this.primary = primary;
        this.primaryAlias = primaryAlias;
        this.fallback = fallback;
        this.fallbackAlias = fallbackAlias;
        this.circuitBreaker = circuitBreaker;
    }

    @Override
    public void chat(ChatRequest chatRequest, StreamingChatResponseHandler handler) {
        var permission = circuitBreaker.tryAcquirePermission();
        if (permission == null) {
            if (fallback != null) {
                log.warn("AI主模型熔断开启，自动降级至备选模型: primary={}, fallback={}", primaryAlias, fallbackAlias);
                fallback.chat(chatRequest, handler);
                return;
            }
            handler.onError(new IllegalStateException("AI 模型服务暂不可用（熔断保护中），请稍后重试: " + primaryAlias));
            return;
        }

        AtomicBoolean streamed = new AtomicBoolean(false);
        AtomicBoolean outcomeRecorded = new AtomicBoolean(false);
        var observingHandler = new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partialResponse) {
                markStreamedAndSuccess();
                handler.onPartialResponse(partialResponse);
            }

            @Override
            public void onPartialResponse(PartialResponse response, PartialResponseContext context) {
                markStreamedAndSuccess();
                handler.onPartialResponse(response, context);
            }

            @Override
            public void onPartialThinking(PartialThinking thinking, PartialThinkingContext context) {
                markStreamedAndSuccess();
                handler.onPartialThinking(thinking, context);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                if (outcomeRecorded.compareAndSet(false, true)) {
                    circuitBreaker.recordSuccess(permission);
                }
                handler.onCompleteResponse(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                boolean retryable = RetryingStreamingChatModel.isRetryableProviderError(error);
                if (outcomeRecorded.compareAndSet(false, true)) {
                    if (retryable) {
                        circuitBreaker.recordFailure(permission);
                    } else {
                        circuitBreaker.releaseProbe(permission);
                    }
                }
                if (!streamed.get() && retryable && fallback != null) {
                    log.warn("AI主模型首字前异常，自动降级至备选模型: primary={}, fallback={}, errorType={}",
                            primaryAlias, fallbackAlias, error.getClass().getSimpleName());
                    fallback.chat(chatRequest, handler);
                    return;
                }
                handler.onError(error);
            }

            private void markStreamedAndSuccess() {
                streamed.set(true);
                if (outcomeRecorded.compareAndSet(false, true)) {
                    circuitBreaker.recordSuccess(permission);
                }
            }
        };
        try {
            primary.chat(chatRequest, observingHandler);
        } catch (RuntimeException | Error error) {
            circuitBreaker.releaseProbe(permission);
            throw error;
        }
    }

    StreamingCircuitBreaker circuitBreaker() {
        return circuitBreaker;
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return primary.defaultRequestParameters();
    }

    @Override
    public List<ChatModelListener> listeners() {
        return primary.listeners();
    }

    @Override
    public ModelProvider provider() {
        return primary.provider();
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return primary.supportedCapabilities();
    }
}
