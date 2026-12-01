package org.example.ai_agent.chat.assistant;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.chat.domain.AgentToolEvent;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 单轮对话级 Agent 工具护栏：限制最大调用次数、记录耗时与指标，并向 SSE 推送实时执行轨迹。
 */
@Slf4j
public class AgentToolGuard {

    private final int maxToolCalls;
    private final Consumer<AgentToolEvent> eventListener;
    private final MeterRegistry meterRegistry;
    private final AtomicInteger calls = new AtomicInteger();

    public AgentToolGuard(int maxToolCalls,
                          Consumer<AgentToolEvent> eventListener,
                          MeterRegistry meterRegistry) {
        this.maxToolCalls = Math.max(1, maxToolCalls);
        this.eventListener = eventListener;
        this.meterRegistry = meterRegistry;
    }

    public static AgentToolGuard unlimited() {
        return new AgentToolGuard(Integer.MAX_VALUE, null, null);
    }

    public String execute(String toolName,
                          String startSummary,
                          Supplier<String> action,
                          Function<String, String> completedSummary) {
        String stepId = UUID.randomUUID().toString();
        int currentCall = calls.incrementAndGet();
        if (currentCall > maxToolCalls) {
            recordMetric(toolName, "blocked");
            String reason = "工具调用已达本轮上限（" + maxToolCalls + "次），停止继续调用";
            emit(new AgentToolEvent(stepId, toolName, AgentToolEvent.STATUS_BLOCKED, reason, 0L));
            return "本轮工具调用次数已达上限（" + maxToolCalls + "次），请直接基于已获取的信息组织最终回答。";
        }

        emit(new AgentToolEvent(stepId, toolName, AgentToolEvent.STATUS_STARTED, startSummary, 0L));
        long startNanos = System.nanoTime();
        try {
            String result = action.get();
            long durationMs = elapsedMs(startNanos);
            recordMetric(toolName, "completed");
            String summary = completedSummary != null ? completedSummary.apply(result) : "执行完成";
            emit(new AgentToolEvent(stepId, toolName, AgentToolEvent.STATUS_COMPLETED, summary, durationMs));
            return result;
        } catch (RuntimeException error) {
            long durationMs = elapsedMs(startNanos);
            recordMetric(toolName, "failed");
            log.warn("Agent 工具执行失败: toolName={}, durationMs={}, errorType={}",
                    toolName, durationMs, error.getClass().getSimpleName());
            emit(new AgentToolEvent(stepId, toolName, AgentToolEvent.STATUS_FAILED, "工具执行异常，已降级返回", durationMs));
            return "工具执行失败，请基于已有上下文直接回答或提示用户稍后重试。";
        }
    }

    int usedCalls() {
        return calls.get();
    }

    private void emit(AgentToolEvent event) {
        if (eventListener == null) {
            return;
        }
        try {
            eventListener.accept(event);
        } catch (RuntimeException ignored) {
            // 轨迹推送失败不得影响工具主流程
        }
    }

    private void recordMetric(String toolName, String outcome) {
        if (meterRegistry != null) {
            meterRegistry.counter("assistant.agent.tool.calls", "tool", toolName, "outcome", outcome).increment();
        }
    }

    private long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000);
    }
}
