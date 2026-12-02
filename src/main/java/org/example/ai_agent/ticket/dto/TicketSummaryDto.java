package org.example.ai_agent.ticket.dto;

import java.time.LocalDateTime;

public record TicketSummaryDto(
        Long id,
        String ticketNo,
        String title,
        String status,
        Long requesterId,
        String requesterName,
        Long assigneeId,
        String assigneeName,
        boolean assigneeMaintainerActive,
        boolean hasSourceTurn,
        Integer version,
        LocalDateTime closedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
