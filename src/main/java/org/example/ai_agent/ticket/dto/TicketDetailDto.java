package org.example.ai_agent.ticket.dto;

import org.example.ai_agent.chat.service.ChatRetrievalReader;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 工单详情视图：
 * - citations 由服务端基于当前查看者权限实时重鉴权（无权/已删除仅返回 UNAVAILABLE，不暴露标题与正文）；
 * - comments 在普通成员视角下仅包含 PUBLIC 回复，绝不包含 INTERNAL 内部备注；
 * - 维护者仅看到关联引用，不提供访问提单成员私人会话正文的入口。
 */
public record TicketDetailDto(
        Long id,
        String ticketNo,
        String title,
        String description,
        String triedSteps,
        String status,
        Long requesterId,
        String requesterName,
        Long assigneeId,
        String assigneeName,
        boolean assigneeMaintainerActive,
        Long sourceConversationId,
        String sourceTurnId,
        Integer version,
        LocalDateTime closedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        List<ChatRetrievalReader.SourceView> citations,
        List<TicketCommentDto> comments,
        List<TicketEventDto> events
) {
}
