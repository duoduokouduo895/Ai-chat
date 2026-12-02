package org.example.ai_agent.ticket.repository;

import org.example.ai_agent.ticket.entity.TicketKnowledgePublication;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

@Repository
public interface TicketKnowledgePublicationRepository extends ReactiveCrudRepository<TicketKnowledgePublication, Long> {

    Mono<TicketKnowledgePublication> findByIdempotencyKey(String idempotencyKey);

    Flux<TicketKnowledgePublication> findByTicketIdOrderByCreatedAtDesc(Long ticketId);

    Mono<TicketKnowledgePublication> findByIdAndTicketId(Long id, Long ticketId);

    @Modifying
    @Query("""
            UPDATE ticket_knowledge_publications
            SET version_id = COALESCE(:versionId, version_id),
                run_id = COALESCE(:runId, run_id),
                updated_at = :updatedAt
            WHERE id = :id
            """)
    Mono<Integer> updateRunTracking(Long id, Long versionId, String runId, LocalDateTime updatedAt);
}
