package org.example.ai_agent.ticket.repository;

import org.example.ai_agent.ticket.entity.TicketComment;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface TicketCommentRepository extends ReactiveCrudRepository<TicketComment, Long> {

    /** 维护者视角：可读取公开回复与内部备注。 */
    @Query("""
            SELECT * FROM ticket_comments
            WHERE ticket_id = :ticketId
            ORDER BY created_at ASC, id ASC
            """)
    Flux<TicketComment> findAllByTicketId(Long ticketId);

    /** 普通成员视角：SQL 层硬过滤，绝不向内存加载 INTERNAL 内部备注。 */
    @Query("""
            SELECT * FROM ticket_comments
            WHERE ticket_id = :ticketId
              AND visibility = 'PUBLIC'
            ORDER BY created_at ASC, id ASC
            """)
    Flux<TicketComment> findPublicByTicketId(Long ticketId);
}
