package org.example.ai_agent.knowledge.service;

import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** MySQL visibility is authoritative even while search projections lag behind. */
@Component
public class ActiveKnowledgeChunks {
    private static final String VISIBLE_CHUNKS = """
            SELECT c.id FROM knowledge_document_chunks c
            INNER JOIN knowledge_documents d ON d.id = c.document_id
            INNER JOIN knowledge_bases k ON k.id = d.knowledge_base_id
            WHERE k.id IN (:ids) AND k.status = 'ACTIVE'
              AND k.deletion_status = 'ACTIVE' AND d.deletion_status = 'ACTIVE'
              AND d.parse_status = 'COMPLETED'
              AND (c.version_id = d.active_version_id OR
                   (c.version_id IS NULL AND c.generation = 1 AND NOT EXISTS
                       (SELECT 1 FROM ingestion_runs r WHERE r.document_id = d.id)
                    AND NOT EXISTS (SELECT 1 FROM document_versions v
                                    WHERE v.document_id = d.id AND v.generation > 1)))
            """;

    private static final String VISIBILITY_SCOPE_GUARD = """
              AND (
                  :recoveryAdmin = TRUE
                  OR k.visibility_scope = 'TEAM_ALL'
                  OR (k.visibility_scope = 'MAINTAINER_ONLY' AND :maintainer = TRUE)
                  OR (k.visibility_scope = 'PRIVATE' AND k.creator_id = :requesterUserId)
              )
            """;

    private final DatabaseClient database;

    public ActiveKnowledgeChunks(DatabaseClient database) {
        this.database = database;
    }

    public Mono<List<Long>> ids(List<Long> knowledgeBaseIds) {
        if (knowledgeBaseIds == null || knowledgeBaseIds.isEmpty()) return Mono.just(List.of());
        return database.sql(VISIBLE_CHUNKS + "ORDER BY c.id LIMIT 60001")
                .bind("ids", knowledgeBaseIds)
                .map((row, metadata) -> row.get("id", Long.class)).all().collectList()
                .flatMap(ids -> ids.size() > 60000
                        ? Mono.error(new IllegalStateException("RETRIEVAL_SCOPE_TOO_LARGE")) : Mono.just(ids));
    }

    public Mono<List<Long>> ids(List<Long> knowledgeBaseIds,
                                Long requesterUserId,
                                boolean recoveryAdmin,
                                boolean maintainer) {
        if (knowledgeBaseIds == null || knowledgeBaseIds.isEmpty()) return Mono.just(List.of());
        long effectiveUserId = requesterUserId != null && requesterUserId > 0 ? requesterUserId : -1L;
        return database.sql(VISIBLE_CHUNKS + VISIBILITY_SCOPE_GUARD + "ORDER BY c.id LIMIT 60001")
                .bind("ids", knowledgeBaseIds)
                .bind("recoveryAdmin", recoveryAdmin)
                .bind("maintainer", maintainer)
                .bind("requesterUserId", effectiveUserId)
                .map((row, metadata) -> row.get("id", Long.class)).all().collectList()
                .flatMap(ids -> ids.size() > 60000
                        ? Mono.error(new IllegalStateException("RETRIEVAL_SCOPE_TOO_LARGE")) : Mono.just(ids));
    }

    Mono<Set<Long>> visibleCandidateIds(List<Long> knowledgeBaseIds, List<Long> chunkIds) {
        if (chunkIds.isEmpty()) {
            return Mono.just(Set.of());
        }
        return database.sql(VISIBLE_CHUNKS + "AND c.id IN (:chunkIds)")
                .bind("ids", knowledgeBaseIds)
                .bind("chunkIds", chunkIds)
                .map((row, metadata) -> row.get("id", Long.class))
                .all()
                .collect(Collectors.toSet());
    }

    Mono<Set<Long>> visibleCandidateIds(List<Long> knowledgeBaseIds,
                                        List<Long> chunkIds,
                                        Long requesterUserId,
                                        boolean recoveryAdmin,
                                        boolean maintainer) {
        if (chunkIds.isEmpty()) {
            return Mono.just(Set.of());
        }
        long effectiveUserId = requesterUserId != null && requesterUserId > 0 ? requesterUserId : -1L;
        return database.sql(VISIBLE_CHUNKS + VISIBILITY_SCOPE_GUARD + "AND c.id IN (:chunkIds)")
                .bind("ids", knowledgeBaseIds)
                .bind("chunkIds", chunkIds)
                .bind("recoveryAdmin", recoveryAdmin)
                .bind("maintainer", maintainer)
                .bind("requesterUserId", effectiveUserId)
                .map((row, metadata) -> row.get("id", Long.class))
                .all()
                .collect(Collectors.toSet());
    }
}
