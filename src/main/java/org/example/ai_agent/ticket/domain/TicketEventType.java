package org.example.ai_agent.ticket.domain;

/** 工单审计事件类型。 */
public enum TicketEventType {
    CREATED,
    CLAIMED,
    TAKEN_OVER,
    COMMENTED,
    MARKED_PENDING_CONFIRMATION,
    CONFIRMED_CLOSED,
    REOPENED_BY_REQUESTER,
    KNOWLEDGE_PUBLISHED
}
