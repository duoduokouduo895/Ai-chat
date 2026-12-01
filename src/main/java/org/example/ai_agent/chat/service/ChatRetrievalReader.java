package org.example.ai_agent.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.ai_agent.knowledge.domain.RetrievalOutcome;
import org.example.ai_agent.knowledge.domain.RetrievalSnapshot;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves durable identifiers against current resource ownership and RBAC visibility; never reads chunk text. */
@Component
public class ChatRetrievalReader {

    public static final String STATUS_AVAILABLE = "AVAILABLE";
    public static final String STATUS_VERSION_RETIRED = "VERSION_RETIRED";
    public static final String STATUS_UNAVAILABLE = "UNAVAILABLE";
    public static final String RESTRICTED_ANSWER_PLACEHOLDER = "该轮回答引用了当前不可用的受限来源，正文已隐藏。";

    private final DatabaseClient database;
    private final ObjectMapper json;

    public ChatRetrievalReader(DatabaseClient database, ObjectMapper json) {
        this.database = database;
        this.json = json;
    }

    public record SourceView(Long knowledgeBaseId, Long documentId, Long versionId, Long chunkId,
                             boolean available, String documentTitle, String knowledgeBaseName, String status) {
        public SourceView(Long knowledgeBaseId, Long documentId, Long versionId, Long chunkId,
                          boolean available, String documentTitle, String knowledgeBaseName) {
            this(knowledgeBaseId, documentId, versionId, chunkId, available, documentTitle, knowledgeBaseName,
                    available ? STATUS_AVAILABLE : STATUS_UNAVAILABLE);
        }
    }

    public record View(RetrievalOutcome.Status status, List<RetrievalOutcome.Channel> channels,
                       List<SourceView> sources, boolean containsRestrictedSource) {
        public View(RetrievalOutcome.Status status, List<RetrievalOutcome.Channel> channels,
                    List<SourceView> sources) {
            this(status, channels, sources, false);
        }
    }

    public Mono<org.example.ai_agent.chat.entity.Message> attach(org.example.ai_agent.chat.entity.Message message,
                                                                 Long actorId, boolean admin) {
        return attach(message, actorId, admin, admin);
    }

    public Mono<org.example.ai_agent.chat.entity.Message> attach(org.example.ai_agent.chat.entity.Message message,
                                                                 Long actorId, boolean recoveryAdmin, boolean maintainer) {
        if (!"ai".equals(message.getSender()) || message.getId() == null) return Mono.just(message);
        return database.sql("SELECT id, retrieval_json FROM chat_turn WHERE assistant_message_id = :messageId AND status = 'COMPLETED'")
                .bind("messageId", message.getId())
                .map((row, metadata) -> {
                    message.setChatTurnId(row.get("id", String.class));
                    String snapshot = row.get("retrieval_json", String.class);
                    return snapshot == null ? "" : snapshot;
                }).one()
                .flatMap(snapshot -> read(snapshot, actorId, recoveryAdmin, maintainer))
                .doOnNext(view -> {
                    message.setRetrieval(view);
                    if (view.containsRestrictedSource()) {
                        message.setContent(RESTRICTED_ANSWER_PLACEHOLDER);
                    }
                })
                .thenReturn(message);
    }

    public Mono<View> read(String snapshotJson, Long actorId, boolean admin) {
        return read(snapshotJson, actorId, admin, admin);
    }

    public Mono<View> read(String snapshotJson, Long actorId, boolean recoveryAdmin, boolean maintainer) {
        if (snapshotJson == null || snapshotJson.isBlank()) return Mono.empty();
        return Mono.fromCallable(() -> json.readValue(snapshotJson, RetrievalSnapshot.class))
                .flatMap(snapshot -> resolve(snapshot.sources(), actorId, recoveryAdmin, maintainer)
                        .map(resolved -> new View(snapshot.status(), snapshot.channels(),
                                resolved.sources(), resolved.containsRestrictedSource())));
    }

    /**
     * 检查某会话中哪些历史已完成轮次引用了当前请求者已无权访问的知识库来源，
     * 供上下文加载与记忆压缩链路按轮次屏蔽，防止降权后泄露内部笔记内容。
     */
    public Mono<Set<String>> findRestrictedTurnIds(Long conversationId, Long actorId,
                                                   boolean recoveryAdmin, boolean maintainer) {
        if (conversationId == null || conversationId <= 0 || recoveryAdmin) {
            return Mono.just(Set.of());
        }
        return database.sql("""
                        SELECT id, retrieval_json
                        FROM chat_turn
                        WHERE conversation_id = :conversationId
                          AND status = 'COMPLETED'
                          AND retrieval_json IS NOT NULL
                          AND retrieval_json <> ''
                        """)
                .bind("conversationId", conversationId)
                .map((row, metadata) -> Map.entry(
                        row.get("id", String.class),
                        row.get("retrieval_json", String.class)))
                .all()
                .collectList()
                .flatMap(entries -> {
                    if (entries.isEmpty()) {
                        return Mono.just(Set.of());
                    }
                    Map<String, List<Long>> turnDocIds = new LinkedHashMap<>();
                    Set<Long> allDocIds = new HashSet<>();
                    for (var entry : entries) {
                        try {
                            RetrievalSnapshot snapshot = json.readValue(entry.getValue(), RetrievalSnapshot.class);
                            if (snapshot == null || snapshot.sources() == null) {
                                continue;
                            }
                            List<Long> docIds = snapshot.sources().stream()
                                    .filter(ChatRetrievalReader::resolvable)
                                    .map(RetrievalSnapshot.Source::documentId)
                                    .distinct()
                                    .toList();
                            if (!docIds.isEmpty()) {
                                turnDocIds.put(entry.getKey(), docIds);
                                allDocIds.addAll(docIds);
                            }
                        } catch (Exception ignored) {
                            // Ignore unparseable legacy snapshots.
                        }
                    }
                    if (allDocIds.isEmpty()) {
                        return Mono.just(Set.of());
                    }
                    long effectiveActorId = actorId != null && actorId > 0 ? actorId : -1L;
                    return database.sql("""
                                    SELECT d.id AS document_id
                                    FROM knowledge_documents d
                                    JOIN knowledge_bases kb ON kb.id = d.knowledge_base_id
                                    WHERE d.id IN (:docIds)
                                      AND d.deletion_status = 'ACTIVE'
                                      AND kb.deletion_status = 'ACTIVE'
                                      AND kb.status = 'ACTIVE'
                                      AND NOT (
                                          kb.visibility_scope = 'TEAM_ALL'
                                          OR (kb.visibility_scope = 'MAINTAINER_ONLY' AND :maintainer = TRUE)
                                          OR (kb.visibility_scope = 'PRIVATE' AND kb.creator_id = :actorId)
                                      )
                                    """)
                            .bind("docIds", List.copyOf(allDocIds))
                            .bind("maintainer", maintainer)
                            .bind("actorId", effectiveActorId)
                            .map((row, metadata) -> row.get("document_id", Long.class))
                            .all()
                            .collectList()
                            .map(restrictedDocIds -> {
                                if (restrictedDocIds.isEmpty()) {
                                    return Set.<String>of();
                                }
                                Set<Long> restrictedSet = new HashSet<>(restrictedDocIds);
                                Set<String> restrictedTurns = new HashSet<>();
                                for (var entry : turnDocIds.entrySet()) {
                                    if (entry.getValue().stream().anyMatch(restrictedSet::contains)) {
                                        restrictedTurns.add(entry.getKey());
                                    }
                                }
                                return Set.copyOf(restrictedTurns);
                            });
                });
    }

    /** Verifies every source in one round trip; snapshot order is preserved. */
    private Mono<ResolvedSources> resolve(List<RetrievalSnapshot.Source> sources, Long actorId,
                                          boolean recoveryAdmin, boolean maintainer) {
        if (sources == null || sources.isEmpty()) {
            return Mono.just(new ResolvedSources(List.of(), false));
        }
        List<Long> chunkIds = actorId == null ? List.of() : sources.stream()
                .filter(ChatRetrievalReader::resolvable)
                .map(RetrievalSnapshot.Source::chunkId).distinct().toList();
        List<Long> docIds = actorId == null ? List.of() : sources.stream()
                .filter(ChatRetrievalReader::resolvable)
                .map(RetrievalSnapshot.Source::documentId).distinct().toList();
        if (chunkIds.isEmpty() || docIds.isEmpty()) {
            return Mono.just(new ResolvedSources(
                    sources.stream().map(ChatRetrievalReader::unavailable).toList(), false));
        }
        return database.sql("""
                        SELECT d.id AS document_id, d.knowledge_base_id, d.title, d.file_name,
                               kb.name AS knowledge_base_name,
                               c.id AS chunk_id, c.version_id,
                               CASE
                                   WHEN (:admin = TRUE
                                         OR kb.visibility_scope = 'TEAM_ALL'
                                         OR (kb.visibility_scope = 'MAINTAINER_ONLY' AND :maintainer = TRUE)
                                         OR (kb.visibility_scope = 'PRIVATE' AND kb.creator_id = :actorId))
                                   THEN 1 ELSE 0
                               END AS readable
                        FROM knowledge_documents d
                        JOIN knowledge_bases kb ON kb.id = d.knowledge_base_id
                        LEFT JOIN knowledge_document_chunks c ON c.document_id = d.id AND c.id IN (:chunkIds)
                        WHERE d.id IN (:docIds)
                          AND d.deletion_status = 'ACTIVE' AND kb.deletion_status = 'ACTIVE'
                          AND kb.status = 'ACTIVE'
                        """)
                .bind("chunkIds", chunkIds)
                .bind("docIds", docIds)
                .bind("actorId", actorId)
                .bind("admin", recoveryAdmin)
                .bind("maintainer", maintainer)
                .map((row, metadata) -> {
                    String title = row.get("title", String.class);
                    Object readableRaw = row.get("readable", Object.class);
                    boolean readable = readableRaw == null
                            || (readableRaw instanceof Boolean b && b)
                            || (readableRaw instanceof Number n && n.intValue() != 0);
                    return new SourceRow(
                            row.get("chunk_id", Long.class),
                            row.get("version_id", Long.class),
                            row.get("document_id", Long.class),
                            row.get("knowledge_base_id", Long.class),
                            title == null || title.isBlank() ? row.get("file_name", String.class) : title,
                            row.get("knowledge_base_name", String.class),
                            readable);
                }).all()
                .collectList()
                .map(rows -> assembleResolvedSources(sources, rows));
    }

    private static ResolvedSources assembleResolvedSources(List<RetrievalSnapshot.Source> sources,
                                                           List<SourceRow> rows) {
        Map<Long, SourceRow> byChunkId = new HashMap<>();
        Map<Long, SourceRow> byDocId = new HashMap<>();
        for (SourceRow row : rows) {
            if (row.documentId() != null) {
                byDocId.putIfAbsent(row.documentId(), row);
            }
            if (row.chunkId() != null) {
                byChunkId.put(row.chunkId(), row);
            }
        }

        boolean restricted = false;
        List<SourceView> views = new java.util.ArrayList<>(sources.size());
        for (RetrievalSnapshot.Source source : sources) {
            if (!resolvable(source)) {
                views.add(unavailable(source));
                continue;
            }
            SourceRow docRow = byDocId.get(source.documentId());
            if (docRow != null && source.knowledgeBaseId().equals(docRow.knowledgeBaseId()) && !docRow.readable()) {
                restricted = true;
                views.add(unavailable(source));
                continue;
            }
            SourceRow chunkRow = byChunkId.get(source.chunkId());
            if (chunkRow != null
                    && chunkRow.readable()
                    && source.documentId().equals(chunkRow.documentId())
                    && source.knowledgeBaseId().equals(chunkRow.knowledgeBaseId())
                    && (source.versionId() == null || source.versionId() == 0L
                    || source.versionId().equals(chunkRow.versionId()))) {
                views.add(new SourceView(source.knowledgeBaseId(), source.documentId(), chunkRow.versionId(),
                        source.chunkId(), true, chunkRow.documentTitle(), chunkRow.knowledgeBaseName(),
                        STATUS_AVAILABLE));
                continue;
            }
            if (docRow != null && docRow.readable() && source.knowledgeBaseId().equals(docRow.knowledgeBaseId())) {
                views.add(new SourceView(source.knowledgeBaseId(), source.documentId(), source.versionId(),
                        source.chunkId(), false, docRow.documentTitle(), docRow.knowledgeBaseName(),
                        STATUS_VERSION_RETIRED));
                continue;
            }
            views.add(unavailable(source));
        }
        return new ResolvedSources(List.copyOf(views), restricted);
    }

    private static boolean resolvable(RetrievalSnapshot.Source source) {
        return source.knowledgeBaseId() != null && source.documentId() != null && source.chunkId() != null;
    }

    private static SourceView unavailable(RetrievalSnapshot.Source source) {
        return new SourceView(source.knowledgeBaseId(), source.documentId(), source.versionId(),
                source.chunkId(), false, null, null, STATUS_UNAVAILABLE);
    }

    private record ResolvedSources(List<SourceView> sources, boolean containsRestrictedSource) { }

    private record SourceRow(Long chunkId, Long versionId, Long documentId, Long knowledgeBaseId,
                             String documentTitle, String knowledgeBaseName, boolean readable) { }
}
