package org.example.ai_agent.ticket.dto;

import java.time.LocalDateTime;

public record TicketEventDto(
        Long id,
        String eventType,
        String fromStatus,
        String toStatus,
        Long operatorId,
        String operatorName,
        String note,
        LocalDateTime createdAt
) {
}
