package org.example.ai_agent.chat.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.ai_agent.knowledge.domain.RetrievalOutcome;
import org.example.ai_agent.knowledge.domain.RetrievalSnapshot;
import org.example.ai_agent.knowledge.service.RagService;

import java.util.LinkedHashSet;
import java.util.List;

final class ChatRetrievalSnapshots {
    private static final ObjectMapper JSON = new ObjectMapper();
    private ChatRetrievalSnapshots() { }

    static String encode(RagService.RetrievalContext context) {
        return encode(context, List.of(), List.of());
    }

    static String encode(RagService.RetrievalContext context, List<RetrievalSnapshot.Source> inheritedSources) {
        return encode(context, List.of(), inheritedSources);
    }

    static String encode(RagService.RetrievalContext context,
                         List<RetrievalSnapshot.Source> toolRetrievedSources,
                         List<RetrievalSnapshot.Source> inheritedSources) {
        LinkedHashSet<RetrievalSnapshot.Source> mergedDirect = new LinkedHashSet<>();
        LinkedHashSet<RetrievalSnapshot.Source> mergedInherited = new LinkedHashSet<>();
        if (context != null && context.relevantDocuments() != null) {
            context.relevantDocuments().forEach(match -> mergedDirect.add(new RetrievalSnapshot.Source(
                    match.getKnowledgeBaseId(), match.getDocumentId(), match.getVersionId(), match.getChunkId())));
        }
        if (inheritedSources != null) {
            for (RetrievalSnapshot.Source source : inheritedSources) {
                if (source != null) {
                    mergedInherited.add(source);
                }
            }
        }
        if (toolRetrievedSources != null) {
            for (RetrievalSnapshot.Source source : toolRetrievedSources) {
                if (source == null) {
                    continue;
                }
                if (source.chunkReference()) {
                    mergedDirect.add(source);
                } else {
                    // 库级 / 文档级元数据依赖不伪造分块引用，仅记入权限复核与上下文继承集合。
                    mergedInherited.add(source);
                }
            }
        }
        RetrievalOutcome.Status status = context != null
                ? context.status()
                : (!mergedDirect.isEmpty() ? RetrievalOutcome.Status.FOUND : null);
        List<RetrievalOutcome.Channel> channels = context != null ? context.channels() : List.of();
        try {
            return JSON.writeValueAsString(new RetrievalSnapshot(
                    status, channels, List.copyOf(mergedDirect), List.copyOf(mergedInherited)));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Retrieval references could not be serialized", failure);
        }
    }
}
