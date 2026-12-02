package org.example.ai_agent.ticket.domain;

import java.util.Locale;
import java.util.Optional;

/**
 * 工单四态流转：OPEN -> IN_PROGRESS -> PENDING_CONFIRMATION -> CLOSED（待确认可退回 IN_PROGRESS）。
 */
public enum TicketStatus {
    OPEN,
    IN_PROGRESS,
    PENDING_CONFIRMATION,
    CLOSED;

    public static Optional<TicketStatus> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(TicketStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
