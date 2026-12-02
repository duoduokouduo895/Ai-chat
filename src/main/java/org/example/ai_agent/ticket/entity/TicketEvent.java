package org.example.ai_agent.ticket.entity;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

@Data
@Table("ticket_events")
public class TicketEvent {

    @Id
    private Long id;

    @Column("ticket_id")
    private Long ticketId;

    @Column("event_type")
    private String eventType;

    @Column("from_status")
    private String fromStatus;

    @Column("to_status")
    private String toStatus;

    @Column("operator_id")
    private Long operatorId;

    private String note;

    @Column("created_at")
    private LocalDateTime createdAt;
}
