package org.example.ai_agent.ticket.entity;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

@Data
@Table("ticket_knowledge_publications")
public class TicketKnowledgePublication {

    @Id
    private Long id;

    @Column("ticket_id")
    private Long ticketId;

    @Column("idempotency_key")
    private String idempotencyKey;

    @Column("target_knowledge_base_id")
    private Long targetKnowledgeBaseId;

    @Column("target_knowledge_base_name")
    private String targetKnowledgeBaseName;

    @Column("target_visibility_scope")
    private String targetVisibilityScope;

    @Column("document_id")
    private Long documentId;

    @Column("version_id")
    private Long versionId;

    @Column("run_id")
    private String runId;

    @Column("title")
    private String title;

    @Column("publisher_id")
    private Long publisherId;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;
}
