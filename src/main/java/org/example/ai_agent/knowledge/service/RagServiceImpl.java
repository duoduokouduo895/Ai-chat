package org.example.ai_agent.knowledge.service;

import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.knowledge.dto.KnowledgeSearchDto;
import org.example.ai_agent.knowledge.dto.KnowledgeSearchResultDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * RAG检索增强生成服务实现类
 * <p>
 * 基于LangChain4j 1.0.1的RAG架构实现
 * </p>
 * 
 * @author AI Agent
 * @version 1.0
 * @since 2025
 */
@Slf4j
@Service
public class RagServiceImpl implements RagService {

    private final HybridRetrievalService hybridRetrievalService;
    private final RetrievalContextAssembler retrievalContextAssembler;

    public RagServiceImpl(HybridRetrievalService hybridRetrievalService,
                          RetrievalContextAssembler retrievalContextAssembler) {
        this.hybridRetrievalService = hybridRetrievalService;
        this.retrievalContextAssembler = retrievalContextAssembler;
    }
    
    @Value("${knowledge-base.rag.max-results:10}")
    private Integer defaultMaxResults;
    
    @Value("${knowledge-base.rag.min-score:0.7}")
    private Double defaultMinScore;
    
    @Override
    public Mono<KnowledgeSearchResultDto> searchKnowledge(KnowledgeSearchDto searchRequest,
                                                          Long requesterUserId, boolean isAdmin) {
        return searchKnowledge(searchRequest, requesterUserId, isAdmin, isAdmin);
    }

    @Override
    public Mono<KnowledgeSearchResultDto> searchKnowledge(KnowledgeSearchDto searchRequest,
                                                          Long requesterUserId,
                                                          boolean recoveryAdmin, boolean maintainer) {
        long startTime = System.currentTimeMillis();
        Integer maxResults = searchRequest.getMaxResults() != null ? searchRequest.getMaxResults() : defaultMaxResults;
        Double minScore = searchRequest.getMinScore() != null ? searchRequest.getMinScore() : defaultMinScore;
        var retrieval = maintainer && !recoveryAdmin
                ? hybridRetrievalService.retrieveDetailed(
                        searchRequest.getQuery(), searchRequest.getKnowledgeBaseIds(),
                        maxResults, minScore, requesterUserId, false, true)
                : hybridRetrievalService.retrieveDetailed(
                        searchRequest.getQuery(), searchRequest.getKnowledgeBaseIds(),
                        maxResults, minScore, requesterUserId, recoveryAdmin);

        return retrieval
        .map(searchResults -> {
            KnowledgeSearchResultDto result =
                    retrievalContextAssembler.toSearchResult(searchResults.candidates(), startTime);

            log.info("知识库搜索完成: queryLength={}, resultCount={}, searchTime={}ms",
                    searchRequest.getQuery().length(), result.getTotalCount(), result.getSearchTime());

            result.setRetrievalStatus(searchResults.status());
            result.setChannels(searchResults.channels());
            return result;
        });
    }
    
    @Override
    public Mono<RetrievalContext> retrieveContext(String question, List<Long> knowledgeBaseIds, 
                                                  Integer maxResults, Double minSimilarity,
                                                  Long requesterUserId, boolean isAdmin) {
        return retrieveContext(question, knowledgeBaseIds, maxResults, minSimilarity, requesterUserId, isAdmin, isAdmin);
    }

    @Override
    public Mono<RetrievalContext> retrieveContext(String question, List<Long> knowledgeBaseIds, 
                                                  Integer maxResults, Double minSimilarity,
                                                  Long requesterUserId,
                                                  boolean recoveryAdmin, boolean maintainer) {
        long startTime = System.currentTimeMillis();
        int questionLength = question == null ? 0 : question.length();
        Integer effectiveMax = maxResults != null ? maxResults : defaultMaxResults;
        Double effectiveMin = minSimilarity != null ? minSimilarity : defaultMinScore;
        var retrieval = maintainer && !recoveryAdmin
                ? hybridRetrievalService.retrieveDetailed(
                        question, knowledgeBaseIds, effectiveMax, effectiveMin, requesterUserId, false, true)
                : hybridRetrievalService.retrieveDetailed(
                        question, knowledgeBaseIds, effectiveMax, effectiveMin, requesterUserId, recoveryAdmin);

        return retrieval
            .map(searchResults -> {
                RetrievalContext context =
                        retrievalContextAssembler.toRetrievalContext(question, searchResults.candidates(), startTime);

                log.info("🔍 [上下文检索] 上下文检索完成: questionLength={}, documentCount={}, retrievalTime={}ms",
                        questionLength, context.documentCount(), context.retrievalTime());

                return new RetrievalContext(context.question(), context.relevantDocuments(), context.contextText(),
                        context.documentCount(), context.retrievalTime(), searchResults.status(), searchResults.channels());
            });
    }
}
