package org.example.ai_agent.ticket.dto;

import org.example.ai_agent.chat.service.ChatRetrievalReader;

import java.util.List;

/** 基于已完成对话轮次生成的工单预填草稿（提交前由成员人工核对）。 */
public record TicketDraftDto(
        String title,
        String description,
        String triedSteps,
        Long sourceConversationId,
        String sourceTurnId,
        List<ChatRetrievalReader.SourceView> citations,
        Long existingTicketId,
        String existingTicketNo
) {
}
