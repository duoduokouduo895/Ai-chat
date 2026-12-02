package org.example.ai_agent.ticket.repository;

import org.example.ai_agent.ticket.entity.SupportTicket;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface SupportTicketRepository extends ReactiveCrudRepository<SupportTicket, Long> {

    @Query("SELECT * FROM tickets WHERE id = :id FOR UPDATE")
    Mono<SupportTicket> lockById(Long id);

    @Query("""
            SELECT * FROM tickets
            WHERE requester_id = :requesterId
              AND source_conversation_id = :conversationId
              AND source_turn_id = :turnId
            LIMIT 1
            """)
    Mono<SupportTicket> findBySourceTurn(Long requesterId, Long conversationId, String turnId);

    @Query("""
            SELECT * FROM tickets
            WHERE requester_id = :requesterId
              AND (:status IS NULL OR status = :status)
            ORDER BY updated_at DESC, id DESC
            LIMIT :limit OFFSET :offset
            """)
    Flux<SupportTicket> findByRequester(Long requesterId, String status, int limit, long offset);

    @Query("""
            SELECT COUNT(*) FROM tickets
            WHERE requester_id = :requesterId
              AND (:status IS NULL OR status = :status)
            """)
    Mono<Long> countByRequester(Long requesterId, String status);

    /**
     * 待办队列包含：
     * 1. 待接单（OPEN 且未分配）的工单；
     * 2. 处理中（IN_PROGRESS）但原接单人已被撤销 MAINTAINER 角色、需要其他维护者接管的工单。
     */
    @Query("""
            SELECT t.* FROM tickets t
            WHERE (t.status = 'OPEN' AND t.assignee_id IS NULL)
               OR (t.status = 'IN_PROGRESS'
                   AND (t.assignee_id IS NULL
                        OR NOT EXISTS (
                            SELECT 1 FROM user_roles ur
                            WHERE ur.user_id = t.assignee_id AND ur.role = 'MAINTAINER'
                        )))
            ORDER BY t.created_at ASC, t.id ASC
            LIMIT :limit OFFSET :offset
            """)
    Flux<SupportTicket> findOpenQueue(int limit, long offset);

    @Query("""
            SELECT COUNT(*) FROM tickets t
            WHERE (t.status = 'OPEN' AND t.assignee_id IS NULL)
               OR (t.status = 'IN_PROGRESS'
                   AND (t.assignee_id IS NULL
                        OR NOT EXISTS (
                            SELECT 1 FROM user_roles ur
                            WHERE ur.user_id = t.assignee_id AND ur.role = 'MAINTAINER'
                        )))
            """)
    Mono<Long> countOpenQueue();

    @Query("""
            SELECT * FROM tickets
            WHERE assignee_id = :assigneeId
              AND (:status IS NULL OR status = :status)
            ORDER BY updated_at DESC, id DESC
            LIMIT :limit OFFSET :offset
            """)
    Flux<SupportTicket> findByAssignee(Long assigneeId, String status, int limit, long offset);

    @Query("""
            SELECT COUNT(*) FROM tickets
            WHERE assignee_id = :assigneeId
              AND (:status IS NULL OR status = :status)
            """)
    Mono<Long> countByAssignee(Long assigneeId, String status);

    @Query("""
            SELECT * FROM tickets
            WHERE (:status IS NULL OR status = :status)
            ORDER BY updated_at DESC, id DESC
            LIMIT :limit OFFSET :offset
            """)
    Flux<SupportTicket> findAllFiltered(String status, int limit, long offset);

    @Query("""
            SELECT COUNT(*) FROM tickets
            WHERE (:status IS NULL OR status = :status)
            """)
    Mono<Long> countAllFiltered(String status);

    /**
     * 乐观锁原子抢单：同一张 OPEN 工单在高并发下严格仅允许 1 位维护者成功更新。
     */
    @Modifying
    @Query("""
            UPDATE tickets
            SET assignee_id = :assigneeId,
                status = 'IN_PROGRESS',
                version = version + 1,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id
              AND status = 'OPEN'
              AND assignee_id IS NULL
              AND version = :expectedVersion
            """)
    Mono<Integer> claimOptimistically(Long id, Long assigneeId, int expectedVersion);

    /**
     * 乐观锁原子接管：仅当处理中工单的原接单人已不再具备 MAINTAINER 角色时允许新维护者接管。
     */
    @Modifying
    @Query("""
            UPDATE tickets
            SET assignee_id = :newAssigneeId,
                version = version + 1,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id
              AND status = 'IN_PROGRESS'
              AND version = :expectedVersion
              AND (assignee_id IS NULL
                   OR NOT EXISTS (
                       SELECT 1 FROM user_roles ur
                       WHERE ur.user_id = assignee_id AND ur.role = 'MAINTAINER'
                   ))
            """)
    Mono<Integer> takeoverOptimistically(Long id, Long newAssigneeId, int expectedVersion);

    @Modifying
    @Query("""
            UPDATE tickets
            SET status = :toStatus,
                version = version + 1,
                closed_at = CASE WHEN :toStatus = 'CLOSED' THEN CURRENT_TIMESTAMP ELSE closed_at END,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id
              AND status = :fromStatus
              AND version = :expectedVersion
            """)
    Mono<Integer> transitionStatus(Long id, String fromStatus, String toStatus, int expectedVersion);

    @Modifying
    @Query("UPDATE tickets SET updated_at = CURRENT_TIMESTAMP WHERE id = :id")
    Mono<Integer> touchUpdatedAt(Long id);
}
