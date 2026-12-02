package org.example.ai_agent.ticket.dto;

import java.time.LocalDateTime;

public record TicketCommentDto(
        Long id,
        Long ticketId,
        Long authorId,
        String authorName,
        String visibility,
        String content,
        LocalDateTime createdAt
) {
}
