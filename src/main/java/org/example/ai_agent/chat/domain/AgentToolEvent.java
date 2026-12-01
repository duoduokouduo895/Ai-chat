package org.example.ai_agent.chat.domain;

/**
 * Agent 单次工具执行轨迹事件，保持领域对象无框架依赖。
 */
public record AgentToolEvent(
        String stepId,
        String toolName,
        String status,
        String summary,
        long durationMs
) {
    public static final String STATUS_STARTED = "STARTED";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_BLOCKED = "BLOCKED";
    public static final String STATUS_FAILED = "FAILED";
}
