package org.example.ai_agent.ticket.dto;

import java.util.List;

public record TicketPageDto(
        List<TicketSummaryDto> items,
        long total,
        int page,
        int size
) {
}
