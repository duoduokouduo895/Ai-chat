package org.example.ai_agent.chat.assistant;

import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.document.service.DocumentService;
import org.example.ai_agent.knowledge.domain.RetrievalOutcome;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseDto;
import org.example.ai_agent.knowledge.service.HybridRetrievalService;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

@Slf4j
public class KnowledgeAssistantToolGateway {

    private static final Duration TOOL_TIMEOUT = Duration.ofSeconds(5);

    private final Long requesterUserId;
    private final boolean adminRequest;
    private final boolean maintainerRequest;
    private final List<Long> selectedKnowledgeBaseIds;
    private final KnowledgeBaseService knowledgeBaseService;
    private final DocumentService documentService;
    private final HybridRetrievalService hybridRetrievalService;
    private final int maxRetrievedDocs;
    private final double minSimilarity;

    public KnowledgeAssistantToolGateway(Long requesterUserId,
                                         boolean adminRequest,
                                         List<Long> selectedKnowledgeBaseIds,
                                         KnowledgeBaseService knowledgeBaseService,
                                         DocumentService documentService) {
        this(requesterUserId, adminRequest, adminRequest, selectedKnowledgeBaseIds,
                knowledgeBaseService, documentService, null, 5, 0.3D);
    }

    public KnowledgeAssistantToolGateway(Long requesterUserId,
                                         boolean adminRequest,
                                         List<Long> selectedKnowledgeBaseIds,
                                         KnowledgeBaseService knowledgeBaseService,
                                         DocumentService documentService,
                                         HybridRetrievalService hybridRetrievalService,
                                         int maxRetrievedDocs,
                                         double minSimilarity) {
        this(requesterUserId, adminRequest, adminRequest, selectedKnowledgeBaseIds,
                knowledgeBaseService, documentService, hybridRetrievalService, maxRetrievedDocs, minSimilarity);
    }

    public KnowledgeAssistantToolGateway(Long requesterUserId,
                                         boolean adminRequest,
                                         boolean maintainerRequest,
                                         List<Long> selectedKnowledgeBaseIds,
                                         KnowledgeBaseService knowledgeBaseService,
                                         DocumentService documentService,
                                         HybridRetrievalService hybridRetrievalService,
                                         int maxRetrievedDocs,
                                         double minSimilarity) {
        this.requesterUserId = requesterUserId;
        this.adminRequest = adminRequest;
        this.maintainerRequest = maintainerRequest;
        this.selectedKnowledgeBaseIds = selectedKnowledgeBaseIds;
        this.knowledgeBaseService = knowledgeBaseService;
        this.documentService = documentService;
        this.hybridRetrievalService = hybridRetrievalService;
        this.maxRetrievedDocs = maxRetrievedDocs > 0 ? maxRetrievedDocs : 5;
        this.minSimilarity = minSimilarity >= 0.0D ? minSimilarity : 0.3D;
    }

    public List<KnowledgeBaseDto> loadCandidateKnowledgeBases() {
        try {
            if (selectedKnowledgeBaseIds != null && !selectedKnowledgeBaseIds.isEmpty()) {
                return Flux.fromIterable(selectedKnowledgeBaseIds)
                        .distinct()
                        .concatMap(id -> maintainerRequest && !adminRequest
                                ? knowledgeBaseService.getKnowledgeBase(id, requesterUserId, false, true)
                                : knowledgeBaseService.getKnowledgeBase(id, requesterUserId, adminRequest))
                        .collectList()
                        .blockOptional(TOOL_TIMEOUT)
                        .orElseGet(List::of);
            }

            if (maintainerRequest && !adminRequest) {
                return knowledgeBaseService.getKnowledgeBases(requesterUserId, null, false, true, 0, 10)
                        .collectList()
                        .blockOptional(TOOL_TIMEOUT)
                        .orElseGet(List::of);
            }
            Long effectiveRequester = adminRequest ? null : requesterUserId;
            return knowledgeBaseService.getKnowledgeBases(effectiveRequester, null, 0, 10)
                    .collectList()
                    .blockOptional(TOOL_TIMEOUT)
                    .orElseGet(List::of);
        } catch (RuntimeException error) {
            log.warn("Assistant 知识库工具查询失败: adminRequest={}, errorType={}",
                    adminRequest, error.getClass().getSimpleName());
            return List.of();
        }
    }

    public Optional<DocumentDto> getDocument(Long documentId) {
        if (documentId == null || documentId <= 0) {
            return Optional.empty();
        }

        try {
            return (maintainerRequest && !adminRequest
                    ? documentService.getDocument(documentId, requesterUserId, false, true)
                    : documentService.getDocument(documentId, requesterUserId, adminRequest))
                    .blockOptional(TOOL_TIMEOUT);
        } catch (RuntimeException error) {
            log.warn("Assistant 文档状态工具查询失败: documentId={}, errorType={}",
                    documentId, error.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public List<HybridRetrievalService.RetrievalCandidate> searchKnowledge(String query, Long knowledgeBaseId) {
        if (hybridRetrievalService == null || query == null || query.isBlank()) {
            return List.of();
        }

        List<Long> targetIds = resolveScopedKnowledgeBaseIds(knowledgeBaseId);
        if (targetIds.isEmpty()) {
            return List.of();
        }

        try {
            RetrievalOutcome<HybridRetrievalService.RetrievalCandidate> outcome = (maintainerRequest && !adminRequest
                    ? hybridRetrievalService.retrieveDetailed(query.trim(), targetIds, maxRetrievedDocs, minSimilarity,
                            requesterUserId, false, true)
                    : hybridRetrievalService.retrieveDetailed(query.trim(), targetIds, maxRetrievedDocs, minSimilarity,
                            requesterUserId, adminRequest))
                    .blockOptional(TOOL_TIMEOUT)
                    .orElse(null);
            return outcome == null ? List.of() : outcome.candidates();
        } catch (RuntimeException error) {
            log.warn("Assistant 知识库检索工具失败: knowledgeBaseId={}, errorType={}",
                    knowledgeBaseId, error.getClass().getSimpleName());
            return List.of();
        }
    }

    private List<Long> resolveScopedKnowledgeBaseIds(Long requestedId) {
        if (selectedKnowledgeBaseIds != null && !selectedKnowledgeBaseIds.isEmpty()) {
            if (requestedId != null && requestedId > 0) {
                return selectedKnowledgeBaseIds.contains(requestedId) ? List.of(requestedId) : List.of();
            }
            return selectedKnowledgeBaseIds.stream().distinct().toList();
        }
        if (requestedId != null && requestedId > 0) {
            return List.of(requestedId);
        }
        return loadCandidateKnowledgeBases().stream()
                .map(KnowledgeBaseDto::getId)
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
    }
}
