package org.example.ai_agent.knowledge.domain;

import java.util.LinkedHashSet;
import java.util.List;

/** Durable references contain identifiers only; displaying them requires a fresh authorization check. */
public record RetrievalSnapshot(RetrievalOutcome.Status status,
                                List<RetrievalOutcome.Channel> channels,
                                List<Source> sources,
                                List<Source> inheritedSources) {
    public record Source(Long knowledgeBaseId, Long documentId, Long versionId, Long chunkId) {
        public static Source forKnowledgeBase(Long knowledgeBaseId) {
            return new Source(knowledgeBaseId, null, null, null);
        }

        public static Source forDocument(Long knowledgeBaseId, Long documentId) {
            return new Source(knowledgeBaseId, documentId, null, null);
        }

        public boolean chunkReference() {
            return knowledgeBaseId != null && documentId != null && chunkId != null;
        }

        public boolean documentDependency() {
            return knowledgeBaseId != null && documentId != null && chunkId == null;
        }

        public boolean knowledgeBaseDependency() {
            return knowledgeBaseId != null && documentId == null && versionId == null && chunkId == null;
        }

        public boolean resolvableAuthority() {
            return chunkReference() || documentDependency() || knowledgeBaseDependency();
        }
    }

    public RetrievalSnapshot {
        channels = channels == null ? List.of() : List.copyOf(channels);
        sources = sources == null ? List.of() : List.copyOf(sources);
        inheritedSources = inheritedSources == null ? List.of() : List.copyOf(inheritedSources);
    }

    public RetrievalSnapshot(RetrievalOutcome.Status status,
                             List<RetrievalOutcome.Channel> channels,
                             List<Source> sources) {
        this(status, channels, sources, List.of());
    }

    /** 本轮所有需要参与权限复核的来源标识（直接检索来源 + 上下文继承来源）。 */
    public List<Source> allAuthoritySources() {
        if (inheritedSources.isEmpty()) {
            return sources;
        }
        if (sources.isEmpty()) {
            return inheritedSources;
        }
        LinkedHashSet<Source> merged = new LinkedHashSet<>(sources);
        merged.addAll(inheritedSources);
        return List.copyOf(merged);
    }
}
