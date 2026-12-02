package org.example.ai_agent.ticket.dto;

public record TicketKnowledgePreviewDto(
        Long ticketId,
        Long targetKnowledgeBaseId,
        String targetKnowledgeBaseName,
        String targetVisibilityScope,
        boolean includesInternalNotes,
        String suggestedTitle,
        String markdownContent,
        String previewToken
) {
}
