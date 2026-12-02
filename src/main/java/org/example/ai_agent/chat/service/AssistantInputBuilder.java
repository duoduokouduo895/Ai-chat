package org.example.ai_agent.chat.service;

import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.chat.dto.ChatRequest;
import org.example.ai_agent.knowledge.service.RagService;
import org.example.ai_agent.chat.assistant.RetrievalQueryRewriter;
import org.example.ai_agent.knowledge.service.RetrievalBudget;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;

@Slf4j
@Component
public class AssistantInputBuilder {

    private final RagService ragService;
    private final ConversationContextLoader contextLoader;
    private final RetrievalQueryRewriter queryRewriter;
    /** Pre-generation budget shared by the optional retrieval steps (rewrite, rerank). */
    @Value("${assistant.retrieval.budget-ms:2500}")
    private long retrievalBudgetMs = 2500;

    public AssistantInputBuilder(RagService ragService, ConversationContextLoader contextLoader,
                                 RetrievalQueryRewriter queryRewriter) {
        this.ragService = ragService;
        this.contextLoader = contextLoader;
        this.queryRewriter = queryRewriter;
    }

    public Mono<String> build(ChatRequest request) {
        if (!request.isRagMode() || request.isAgentMode()) {
            return contextLoader.prepare(request, request.getTrimmedMessage());
        }

        return contextLoader.loadAuthorized(request).flatMap(authorized ->
                queryRewriter.rewrite(request, authorized.history()).flatMap(query -> request.isMaintainerRequest() && !request.isAdminRequest()
                        ? ragService.retrieveContext(
                                query,
                                request.getKnowledgeBaseIds(),
                                request.getMaxRetrievedDocs(),
                                request.getMinSimilarity(),
                                request.getUserId(),
                                false,
                                true)
                        : ragService.retrieveContext(
                                query,
                                request.getKnowledgeBaseIds(),
                                request.getMaxRetrievedDocs(),
                                request.getMinSimilarity(),
                                request.getUserId(),
                                request.isAdminRequest()))
                .map(context -> {
                    request.setRetrievalContext(context);
                    if (context.status() == org.example.ai_agent.knowledge.domain.RetrievalOutcome.Status.UNAVAILABLE) {
                        throw ChatStreamClientException.retrievalUnavailable();
                    }
                    return context.status() == org.example.ai_agent.knowledge.domain.RetrievalOutcome.Status.EMPTY
                            ? request.getTrimmedMessage() : buildKnowledgeAugmentedPrompt(request, context);
                })
                .flatMap(input -> contextLoader.prepareAuthorized(request, input, authorized)))
                .contextWrite(context -> RetrievalBudget.start(context, Duration.ofMillis(Math.max(0L, retrievalBudgetMs))))
                .doOnSuccess(prompt -> log.info("知识增强输入已构建: conversationId={}, knowledgeBaseCount={}",
                        request.getConversationId(),
                        request.getKnowledgeBaseIds() != null ? request.getKnowledgeBaseIds().size() : 0));
    }

    static String buildKnowledgeAugmentedPrompt(ChatRequest request, RagService.RetrievalContext context) {
        String knowledgeContext = context.contextText();
        if (knowledgeContext == null || knowledgeContext.isBlank()) {
            knowledgeContext = "未检索到可直接引用的知识库内容。";
        }

        return String.format("""
                你正在处理一个带知识库上下文的用户问题。
                请优先根据参考资料回答；如果参考资料不足以支撑结论，请明确说明信息不足。
                每条参考资料开头带有 [1]、[2] 编号，引用资料中的事实或结论时，请在对应句末标注来源编号（如 [1] 或 [1][2]）。
                不要编造资料中没有的信息，也不要机械复述“根据知识库”这类套话。

                参考资料：
                %s

                用户问题：
                %s
                """, knowledgeContext, request.getTrimmedMessage());
    }
}
