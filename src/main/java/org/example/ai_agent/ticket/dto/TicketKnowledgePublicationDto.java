package org.example.ai_agent.ticket.dto;

import java.time.LocalDateTime;

public record TicketKnowledgePublicationDto(
        Long id,
        Long ticketId,
        String idempotencyKey,
        Long targetKnowledgeBaseId,
        String targetKnowledgeBaseName,
        String targetVisibilityScope,
        Long documentId,
        Long versionId,
        String runId,
        String title,
        Long publisherId,
        String publisherName,
        String ingestionStatus,
        String errorMessage,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
