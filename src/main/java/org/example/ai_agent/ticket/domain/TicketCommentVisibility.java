package org.example.ai_agent.ticket.domain;

import java.util.Locale;
import java.util.Optional;

/** 工单回复可见性：PUBLIC（成员与维护者可见）或 INTERNAL（仅维护者内部备注）。 */
public enum TicketCommentVisibility {
    PUBLIC,
    INTERNAL;

    public static Optional<TicketCommentVisibility> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(TicketCommentVisibility.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
