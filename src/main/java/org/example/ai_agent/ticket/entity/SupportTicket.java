package org.example.ai_agent.ticket.entity;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

@Data
@Table("tickets")
public class SupportTicket {

    @Id
    private Long id;

    @Column("ticket_no")
    private String ticketNo;

    private String title;

    private String description;

    @Column("tried_steps")
    private String triedSteps;

    private String status;

    @Column("requester_id")
    private Long requesterId;

    @Column("assignee_id")
    private Long assigneeId;

    @Column("source_conversation_id")
    private Long sourceConversationId;

    @Column("source_turn_id")
    private String sourceTurnId;

    @Column("citation_snapshot_json")
    private String citationSnapshotJson;

    private Integer version;

    @Column("closed_at")
    private LocalDateTime closedAt;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;
}
