package org.example.ai_agent.knowledge.service;

import reactor.core.publisher.Mono;

import java.util.List;

public interface HybridRetrievalService {

    Mono<org.example.ai_agent.knowledge.domain.RetrievalOutcome<RetrievalCandidate>> retrieveDetailed(
            String query, List<Long> knowledgeBaseIds, Integer maxResults, Double minSimilarity,
            Long requesterUserId, boolean isAdmin);

    default Mono<org.example.ai_agent.knowledge.domain.RetrievalOutcome<RetrievalCandidate>> retrieveDetailed(
            String query, List<Long> knowledgeBaseIds, Integer maxResults, Double minSimilarity,
            Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return retrieveDetailed(query, knowledgeBaseIds, maxResults, minSimilarity, requesterUserId, recoveryAdmin);
    }

    Mono<List<RetrievalCandidate>> retrieve(String query, List<Long> knowledgeBaseIds,
                                            Integer maxResults, Double minSimilarity,
                                            Long requesterUserId, boolean isAdmin);

    default Mono<List<RetrievalCandidate>> retrieve(String query, List<Long> knowledgeBaseIds,
                                                    Integer maxResults, Double minSimilarity,
                                                    Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return retrieveDetailed(query, knowledgeBaseIds, maxResults, minSimilarity,
                requesterUserId, recoveryAdmin, maintainer)
                .map(org.example.ai_agent.knowledge.domain.RetrievalOutcome::candidates);
    }

    record RetrievalCandidate(
            String embeddingId,
            Long knowledgeBaseId,
            Long documentId,
            Long versionId,
            Long chunkId,
            String content,
            String documentTitle,
            String knowledgeBaseName,
            Integer chunkIndex,
            double score
    ) {
    }
}
