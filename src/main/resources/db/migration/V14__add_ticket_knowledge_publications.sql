-- M3: Ticket-to-knowledge idempotent publication tracking with live document ingestion status.
-- target_knowledge_base_id and document_id use ON DELETE SET NULL so document/KB cleanup
-- never stalls on foreign key RESTRICT while preserving publication audit history.

CREATE TABLE IF NOT EXISTS ticket_knowledge_publications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    ticket_id BIGINT NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    target_knowledge_base_id BIGINT NULL,
    target_knowledge_base_name VARCHAR(120) NULL,
    target_visibility_scope VARCHAR(32) NULL,
    document_id BIGINT NULL,
    version_id BIGINT NULL,
    run_id VARCHAR(64) NULL,
    title VARCHAR(200) NOT NULL,
    publisher_id BIGINT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_pub_idempotency (idempotency_key),
    KEY idx_ticket_pub_ticket_created (ticket_id, created_at DESC),
    CONSTRAINT fk_ticket_pub_ticket
        FOREIGN KEY (ticket_id) REFERENCES tickets (id) ON DELETE CASCADE,
    CONSTRAINT fk_ticket_pub_kb
        FOREIGN KEY (target_knowledge_base_id) REFERENCES knowledge_bases (id) ON DELETE SET NULL,
    CONSTRAINT fk_ticket_pub_doc
        FOREIGN KEY (document_id) REFERENCES knowledge_documents (id) ON DELETE SET NULL,
    CONSTRAINT fk_ticket_pub_publisher
        FOREIGN KEY (publisher_id) REFERENCES users (user_id) ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
