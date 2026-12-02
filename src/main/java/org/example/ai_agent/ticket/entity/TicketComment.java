package org.example.ai_agent.ticket.entity;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

@Data
@Table("ticket_comments")
public class TicketComment {

    @Id
    private Long id;

    @Column("ticket_id")
    private Long ticketId;

    @Column("author_id")
    private Long authorId;

    private String visibility;

    private String content;

    @Column("created_at")
    private LocalDateTime createdAt;
}
