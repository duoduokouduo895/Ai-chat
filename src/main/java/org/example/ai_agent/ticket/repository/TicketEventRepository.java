package org.example.ai_agent.ticket.repository;

import org.example.ai_agent.ticket.entity.TicketEvent;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface TicketEventRepository extends ReactiveCrudRepository<TicketEvent, Long> {

    @Query("""
            SELECT * FROM ticket_events
            WHERE ticket_id = :ticketId
            ORDER BY created_at ASC, id ASC
            """)
    Flux<TicketEvent> findByTicketIdOrderByCreatedAtAsc(Long ticketId);
}
