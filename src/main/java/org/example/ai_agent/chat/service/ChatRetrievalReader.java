package org.example.ai_agent.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.ai_agent.knowledge.domain.RetrievalOutcome;
import org.example.ai_agent.knowledge.domain.RetrievalSnapshot;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
    public static final String RESTRICTED_PREVIEW_PLACEHOLDER = "包含当前不可用的受限内容";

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

        public boolean hasDisplayableRetrieval() {
            return !sources.isEmpty()
                    || !channels.isEmpty()
                    || (status != null && status != RetrievalOutcome.Status.FOUND);
        }
    }

    public record ConversationAccessSummary(Set<String> restrictedTurnIds,
                                            Set<Long> restrictedMessageIds,
                                            Map<String, List<RetrievalSnapshot.Source>> turnAuthoritySources,
                                            Set<String> scannedTurnIds) {
        public ConversationAccessSummary(Set<String> restrictedTurnIds,
                                         Set<Long> restrictedMessageIds,
                                         Map<String, List<RetrievalSnapshot.Source>> turnAuthoritySources) {
            this(restrictedTurnIds, restrictedMessageIds, turnAuthoritySources, Set.of());
        }

        public static final ConversationAccessSummary EMPTY =
                new ConversationAccessSummary(Set.of(), Set.of(), Map.of(), Set.of());

        public boolean hasRestrictions() {
            return !restrictedTurnIds.isEmpty();
        }

        public boolean containsScannedTurn(String turnId) {
            return turnId != null && scannedTurnIds != null && scannedTurnIds.contains(turnId);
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
                    if (view.hasDisplayableRetrieval()) {
                        message.setRetrieval(view);
                    }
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
                .flatMap(snapshot -> {
                    if (snapshot == null) {
                        return recoveryAdmin
                                ? Mono.empty()
                                : Mono.just(new View(null, List.of(), List.of(), true));
                    }
                    return resolve(snapshot.sources(), snapshot.inheritedSources(), actorId, recoveryAdmin, maintainer)
                            .map(resolved -> new View(snapshot.status(), snapshot.channels(),
                                    resolved.sources(), resolved.containsRestrictedSource()));
                })
                .onErrorResume(error -> recoveryAdmin
                        ? Mono.empty()
                        : Mono.just(new View(null, List.of(), List.of(), true)));
    }

    /**
     * 一次性检查整段会话的所有已完成轮次（按时间顺序）：
     * 1. 凡是直接检索来源或上下文继承来源中存在无权访问或已删除文档的轮次，计入受限集合；
     * 2. 损坏/无法解析的非空快照按 fail-closed 视为受限轮次；
     * 3. 升级前旧版 NULL/空快照（依赖未知）：若同一会话此前已出现受限或损坏轮次，则保守屏蔽，
     *    与新版显式空依赖快照（{"status":null,"sources":[],"inheritedSources":[]}）严格区分；
     * 4. 同时返回每个轮次拥有的全部来源标识，供后续轮次做上下文权限继承。
     */
    public Mono<ConversationAccessSummary> inspectConversationAccess(Long conversationId, Long actorId,
                                                                     boolean recoveryAdmin, boolean maintainer) {
        if (conversationId == null || conversationId <= 0) {
            return Mono.just(ConversationAccessSummary.EMPTY);
        }
        return database.sql("""
                        SELECT id, user_message_id, assistant_message_id, retrieval_json
                        FROM chat_turn
                        WHERE conversation_id = :conversationId
                          AND status = 'COMPLETED'
                        ORDER BY assistant_message_id ASC, user_message_id ASC, completed_at ASC, id ASC
                        """)
                .bind("conversationId", conversationId)
                .map((row, metadata) -> new TurnSnapshotRow(
                        row.get("id", String.class),
                        row.get("user_message_id", Long.class),
                        row.get("assistant_message_id", Long.class),
                        row.get("retrieval_json", String.class)))
                .all()
                .collectList()
                .flatMap(rows -> {
                    if (rows.isEmpty()) {
                        return Mono.just(ConversationAccessSummary.EMPTY);
                    }
                    List<TurnSnapshotRow> orderedRows = new ArrayList<>(rows);
                    orderedRows.sort(java.util.Comparator
                            .comparing(TurnSnapshotRow::assistantMessageId, java.util.Comparator.nullsLast(Long::compareTo))
                            .thenComparing(TurnSnapshotRow::userMessageId, java.util.Comparator.nullsLast(Long::compareTo)));

                    Map<String, List<RetrievalSnapshot.Source>> turnSources = new LinkedHashMap<>();
                    Map<String, TurnSnapshotRow> rowsByTurnId = new LinkedHashMap<>();
                    Set<Long> allDocIds = new LinkedHashSet<>();
                    Set<Long> allKbIds = new LinkedHashSet<>();
                    Set<String> unresolvableTurns = new HashSet<>();
                    Set<String> corruptedTurns = new HashSet<>();
                    Set<String> legacyUnknownTurns = new HashSet<>();

                    for (TurnSnapshotRow row : orderedRows) {
                        rowsByTurnId.put(row.turnId(), row);
                        String rawJson = row.retrievalJson();
                        if (rawJson == null || rawJson.isBlank()) {
                            legacyUnknownTurns.add(row.turnId());
                            continue;
                        }
                        try {
                            com.fasterxml.jackson.databind.JsonNode tree = json.readTree(rawJson);
                            if (tree == null || !tree.isObject()) {
                                corruptedTurns.add(row.turnId());
                                continue;
                            }
                            boolean hasExplicitInherited = tree.has("inheritedSources")
                                    && !tree.get("inheritedSources").isNull();
                            if (!hasExplicitInherited) {
                                // 旧版非空快照缺少 inheritedSources 字段，无法证明未继承前序受限内容。
                                legacyUnknownTurns.add(row.turnId());
                            }
                            RetrievalSnapshot snapshot = json.treeToValue(tree, RetrievalSnapshot.class);
                            if (snapshot == null) {
                                corruptedTurns.add(row.turnId());
                                continue;
                            }
                            List<RetrievalSnapshot.Source> authoritySources = snapshot.allAuthoritySources();
                            if (authoritySources.isEmpty()) {
                                continue;
                            }
                            turnSources.put(row.turnId(), authoritySources);
                            for (RetrievalSnapshot.Source source : authoritySources) {
                                if (!source.resolvableAuthority()) {
                                    unresolvableTurns.add(row.turnId());
                                } else if (source.knowledgeBaseDependency()) {
                                    allKbIds.add(source.knowledgeBaseId());
                                } else {
                                    allDocIds.add(source.documentId());
                                }
                            }
                        } catch (Exception ignored) {
                            corruptedTurns.add(row.turnId());
                        }
                    }
                    if (recoveryAdmin) {
                        return Mono.just(new ConversationAccessSummary(
                                Set.of(), Set.of(), Map.copyOf(turnSources), Set.copyOf(rowsByTurnId.keySet())));
                    }
                    if (turnSources.isEmpty() && corruptedTurns.isEmpty()) {
                        return Mono.just(new ConversationAccessSummary(
                                Set.of(), Set.of(), Map.of(), Set.copyOf(rowsByTurnId.keySet())));
                    }
                    if (allDocIds.isEmpty() && allKbIds.isEmpty()) {
                        return Mono.just(evaluateChronologicalAccess(
                                orderedRows, rowsByTurnId, turnSources, unresolvableTurns, corruptedTurns,
                                legacyUnknownTurns, Map.of(), Set.of()));
                    }

                    long effectiveActorId = actorId != null && actorId > 0 ? actorId : -1L;
                    Mono<Map<Long, Long>> readableDocsMono = allDocIds.isEmpty()
                            ? Mono.just(Map.of())
                            : queryReadableDocuments(allDocIds, effectiveActorId, maintainer);
                    Mono<Set<Long>> readableKbsMono = allKbIds.isEmpty()
                            ? Mono.just(Set.of())
                            : queryReadableKnowledgeBases(allKbIds, effectiveActorId, false, maintainer);

                    return Mono.zip(readableDocsMono, readableKbsMono)
                            .map(tuple -> evaluateChronologicalAccess(
                                    orderedRows, rowsByTurnId, turnSources, unresolvableTurns, corruptedTurns,
                                    legacyUnknownTurns, tuple.getT1(), tuple.getT2()));
                });
    }

    private Mono<Map<Long, Long>> queryReadableDocuments(Set<Long> docIds, long actorId, boolean maintainer) {
        return database.sql("""
                        SELECT d.id AS document_id, d.knowledge_base_id
                        FROM knowledge_documents d
                        JOIN knowledge_bases kb ON kb.id = d.knowledge_base_id
                        WHERE d.id IN (:docIds)
                          AND d.deletion_status = 'ACTIVE'
                          AND kb.deletion_status = 'ACTIVE'
                          AND kb.status = 'ACTIVE'
                          AND (
                              kb.visibility_scope = 'TEAM_ALL'
                              OR (kb.visibility_scope = 'MAINTAINER_ONLY' AND :maintainer = TRUE)
                              OR (kb.visibility_scope = 'PRIVATE' AND kb.creator_id = :actorId)
                          )
                        """)
                .bind("docIds", List.copyOf(docIds))
                .bind("maintainer", maintainer)
                .bind("actorId", actorId)
                .map((row, metadata) -> Map.entry(
                        row.get("document_id", Long.class),
                        row.get("knowledge_base_id", Long.class)))
                .all()
                .collectList()
                .map(entries -> {
                    Map<Long, Long> readableDocToKb = new HashMap<>();
                    for (var entry : entries) {
                        if (entry.getKey() != null && entry.getValue() != null) {
                            readableDocToKb.put(entry.getKey(), entry.getValue());
                        }
                    }
                    return readableDocToKb;
                });
    }

    private Mono<Set<Long>> queryReadableKnowledgeBases(Set<Long> kbIds, long actorId,
                                                        boolean recoveryAdmin, boolean maintainer) {
        return database.sql("""
                        SELECT kb.id AS knowledge_base_id
                        FROM knowledge_bases kb
                        WHERE kb.id IN (:kbIds)
                          AND kb.deletion_status = 'ACTIVE'
                          AND kb.status = 'ACTIVE'
                          AND (
                              :admin = TRUE
                              OR kb.visibility_scope = 'TEAM_ALL'
                              OR (kb.visibility_scope = 'MAINTAINER_ONLY' AND :maintainer = TRUE)
                              OR (kb.visibility_scope = 'PRIVATE' AND kb.creator_id = :actorId)
                          )
                        """)
                .bind("kbIds", List.copyOf(kbIds))
                .bind("admin", recoveryAdmin)
                .bind("maintainer", maintainer)
                .bind("actorId", actorId)
                .map((row, metadata) -> row.get("knowledge_base_id", Long.class))
                .all()
                .collectList()
                .map(ids -> {
                    Set<Long> readable = new HashSet<>();
                    for (Long id : ids) {
                        if (id != null) {
                            readable.add(id);
                        }
                    }
                    return readable;
                });
    }

    private ConversationAccessSummary evaluateChronologicalAccess(List<TurnSnapshotRow> rows,
                                                                  Map<String, TurnSnapshotRow> rowsByTurnId,
                                                                  Map<String, List<RetrievalSnapshot.Source>> turnSources,
                                                                  Set<String> unresolvableTurns,
                                                                  Set<String> corruptedTurns,
                                                                  Set<String> legacyUnknownTurns,
                                                                  Map<Long, Long> readableDocToKb,
                                                                  Set<Long> readableKbIds) {
        Set<String> restrictedTurns = new LinkedHashSet<>();
        boolean seenRestricted = false;
        for (TurnSnapshotRow row : rows) {
            String turnId = row.turnId();
            if (corruptedTurns.contains(turnId)) {
                restrictedTurns.add(turnId);
                seenRestricted = true;
                continue;
            }
            List<RetrievalSnapshot.Source> sources = turnSources.get(turnId);
            boolean restrictedByOwnSources = false;
            if (sources != null && !sources.isEmpty()) {
                boolean allProvenReadable = !unresolvableTurns.contains(turnId)
                        && sources.stream().allMatch(source -> {
                            if (source.knowledgeBaseDependency()) {
                                return readableKbIds.contains(source.knowledgeBaseId());
                            }
                            if (source.chunkReference() || source.documentDependency()) {
                                return source.knowledgeBaseId().equals(readableDocToKb.get(source.documentId()));
                            }
                            return false;
                        });
                if (!allProvenReadable) {
                    restrictedByOwnSources = true;
                }
            }
            if (restrictedByOwnSources) {
                restrictedTurns.add(turnId);
                seenRestricted = true;
                continue;
            }
            if (legacyUnknownTurns.contains(turnId) && seenRestricted) {
                restrictedTurns.add(turnId);
            }
        }
        return buildSummary(rowsByTurnId, turnSources, restrictedTurns);
    }

    public Mono<Set<String>> findRestrictedTurnIds(Long conversationId, Long actorId,
                                                   boolean recoveryAdmin, boolean maintainer) {
        return inspectConversationAccess(conversationId, actorId, recoveryAdmin, maintainer)
                .map(ConversationAccessSummary::restrictedTurnIds);
    }

    private ConversationAccessSummary buildSummary(Map<String, TurnSnapshotRow> rowsByTurnId,
                                                   Map<String, List<RetrievalSnapshot.Source>> turnSources,
                                                   Set<String> restrictedTurns) {
        Set<Long> restrictedMessageIds = new HashSet<>();
        for (String turnId : restrictedTurns) {
            TurnSnapshotRow row = rowsByTurnId.get(turnId);
            if (row == null) continue;
            if (row.userMessageId() != null) restrictedMessageIds.add(row.userMessageId());
            if (row.assistantMessageId() != null) restrictedMessageIds.add(row.assistantMessageId());
        }
        return new ConversationAccessSummary(
                Set.copyOf(restrictedTurns),
                Set.copyOf(restrictedMessageIds),
                Map.copyOf(turnSources),
                Set.copyOf(rowsByTurnId.keySet()));
    }

    /** Verifies every direct and inherited source in one round trip; snapshot order is preserved. */
    private Mono<ResolvedSources> resolve(List<RetrievalSnapshot.Source> directSources,
                                          List<RetrievalSnapshot.Source> inheritedSources,
                                          Long actorId,
                                          boolean recoveryAdmin,
                                          boolean maintainer) {
        List<RetrievalSnapshot.Source> safeDirect = directSources == null ? List.of() : directSources;
        List<RetrievalSnapshot.Source> safeInherited = inheritedSources == null ? List.of() : inheritedSources;
        if (safeDirect.isEmpty() && safeInherited.isEmpty()) {
            return Mono.just(new ResolvedSources(List.of(), false));
        }

        List<RetrievalSnapshot.Source> allSources = new ArrayList<>(safeDirect.size() + safeInherited.size());
        allSources.addAll(safeDirect);
        allSources.addAll(safeInherited);

        if (actorId == null) {
            return Mono.just(new ResolvedSources(
                    safeDirect.stream().map(ChatRetrievalReader::unavailable).toList(),
                    !allSources.isEmpty()));
        }

        List<Long> chunkIds = allSources.stream()
                .filter(RetrievalSnapshot.Source::chunkReference)
                .map(RetrievalSnapshot.Source::chunkId).distinct().toList();
        List<Long> docIds = allSources.stream()
                .filter(source -> source.chunkReference() || source.documentDependency())
                .map(RetrievalSnapshot.Source::documentId).distinct().toList();
        Set<Long> kbOnlyIds = allSources.stream()
                .filter(RetrievalSnapshot.Source::knowledgeBaseDependency)
                .map(RetrievalSnapshot.Source::knowledgeBaseId)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (docIds.isEmpty() && kbOnlyIds.isEmpty()) {
            return Mono.just(new ResolvedSources(
                    safeDirect.stream().map(ChatRetrievalReader::unavailable).toList(),
                    true));
        }

        Mono<List<SourceRow>> docRowsMono = docIds.isEmpty()
                ? Mono.just(List.of())
                : querySourceRows(docIds, chunkIds, actorId, recoveryAdmin, maintainer);
        Mono<Set<Long>> readableKbIdsMono = kbOnlyIds.isEmpty()
                ? Mono.just(Set.of())
                : queryReadableKnowledgeBases(kbOnlyIds, actorId, recoveryAdmin, maintainer);

        return Mono.zip(docRowsMono, readableKbIdsMono)
                .map(tuple -> assembleResolvedSources(safeDirect, safeInherited, tuple.getT1(), tuple.getT2()));
    }

    private Mono<List<SourceRow>> querySourceRows(List<Long> docIds,
                                                  List<Long> chunkIds,
                                                  Long actorId,
                                                  boolean recoveryAdmin,
                                                  boolean maintainer) {
        DatabaseClient.GenericExecuteSpec spec;
        if (chunkIds.isEmpty()) {
            spec = database.sql("""
                            SELECT d.id AS document_id, d.knowledge_base_id, d.title, d.file_name,
                                   kb.name AS knowledge_base_name,
                                   CAST(NULL AS SIGNED) AS chunk_id, CAST(NULL AS SIGNED) AS version_id,
                                   CASE
                                       WHEN (:admin = TRUE
                                             OR kb.visibility_scope = 'TEAM_ALL'
                                             OR (kb.visibility_scope = 'MAINTAINER_ONLY' AND :maintainer = TRUE)
                                             OR (kb.visibility_scope = 'PRIVATE' AND kb.creator_id = :actorId))
                                       THEN 1 ELSE 0
                                   END AS readable
                            FROM knowledge_documents d
                            JOIN knowledge_bases kb ON kb.id = d.knowledge_base_id
                            WHERE d.id IN (:docIds)
                              AND d.deletion_status = 'ACTIVE' AND kb.deletion_status = 'ACTIVE'
                              AND kb.status = 'ACTIVE'
                            """)
                    .bind("docIds", docIds)
                    .bind("actorId", actorId)
                    .bind("admin", recoveryAdmin)
                    .bind("maintainer", maintainer);
        } else {
            spec = database.sql("""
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
                    .bind("maintainer", maintainer);
        }
        return spec.map((row, metadata) -> {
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
                .collectList();
    }

    private static ResolvedSources assembleResolvedSources(List<RetrievalSnapshot.Source> directSources,
                                                           List<RetrievalSnapshot.Source> inheritedSources,
                                                           List<SourceRow> rows,
                                                           Set<Long> readableKbIds) {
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

        boolean restrictedOrUnverifiable = false;
        List<SourceView> views = new ArrayList<>(directSources.size());
        for (RetrievalSnapshot.Source source : directSources) {
            SourceView view = evaluateSource(source, byChunkId, byDocId, readableKbIds);
            if (STATUS_UNAVAILABLE.equals(view.status())) {
                // 无论是明确无权还是原文档已删除，均已无法证明当前账号有权查看该依据，需隐藏该轮正文。
                restrictedOrUnverifiable = true;
            }
            views.add(view);
        }
        for (RetrievalSnapshot.Source inherited : inheritedSources) {
            if (!isAuthorityReadable(inherited, byDocId, readableKbIds)) {
                restrictedOrUnverifiable = true;
            }
        }
        return new ResolvedSources(List.copyOf(views), restrictedOrUnverifiable);
    }

    private static boolean isAuthorityReadable(RetrievalSnapshot.Source source,
                                               Map<Long, SourceRow> byDocId,
                                               Set<Long> readableKbIds) {
        if (source == null || !source.resolvableAuthority()) {
            return false;
        }
        if (source.knowledgeBaseDependency()) {
            return readableKbIds.contains(source.knowledgeBaseId());
        }
        SourceRow docRow = byDocId.get(source.documentId());
        return docRow != null && source.knowledgeBaseId().equals(docRow.knowledgeBaseId()) && docRow.readable();
    }

    private static SourceView evaluateSource(RetrievalSnapshot.Source source,
                                             Map<Long, SourceRow> byChunkId,
                                             Map<Long, SourceRow> byDocId,
                                             Set<Long> readableKbIds) {
        if (source == null || !source.resolvableAuthority()) {
            return unavailable(source);
        }
        if (source.knowledgeBaseDependency()) {
            return readableKbIds.contains(source.knowledgeBaseId())
                    ? new SourceView(source.knowledgeBaseId(), null, null, null, true, null, null, STATUS_AVAILABLE)
                    : unavailable(source);
        }
        SourceRow docRow = byDocId.get(source.documentId());
        if (docRow == null || !source.knowledgeBaseId().equals(docRow.knowledgeBaseId()) || !docRow.readable()) {
            return unavailable(source);
        }
        if (source.documentDependency()) {
            return new SourceView(source.knowledgeBaseId(), source.documentId(), null, null,
                    true, docRow.documentTitle(), docRow.knowledgeBaseName(), STATUS_AVAILABLE);
        }
        SourceRow chunkRow = byChunkId.get(source.chunkId());
        if (chunkRow != null
                && chunkRow.readable()
                && source.documentId().equals(chunkRow.documentId())
                && source.knowledgeBaseId().equals(chunkRow.knowledgeBaseId())
                && (source.versionId() == null || source.versionId() == 0L
                || source.versionId().equals(chunkRow.versionId()))) {
            return new SourceView(source.knowledgeBaseId(), source.documentId(), chunkRow.versionId(),
                    source.chunkId(), true, chunkRow.documentTitle(), chunkRow.knowledgeBaseName(),
                    STATUS_AVAILABLE);
        }
        return new SourceView(source.knowledgeBaseId(), source.documentId(), source.versionId(),
                source.chunkId(), false, docRow.documentTitle(), docRow.knowledgeBaseName(),
                STATUS_VERSION_RETIRED);
    }

    private static SourceView unavailable(RetrievalSnapshot.Source source) {
        if (source == null) {
            return new SourceView(null, null, null, null, false, null, null, STATUS_UNAVAILABLE);
        }
        return new SourceView(source.knowledgeBaseId(), source.documentId(), source.versionId(),
                source.chunkId(), false, null, null, STATUS_UNAVAILABLE);
    }

    private record TurnSnapshotRow(String turnId, Long userMessageId, Long assistantMessageId, String retrievalJson) { }

    private record ResolvedSources(List<SourceView> sources, boolean containsRestrictedSource) { }

    private record SourceRow(Long chunkId, Long versionId, Long documentId, Long knowledgeBaseId,
                             String documentTitle, String knowledgeBaseName, boolean readable) { }
}
