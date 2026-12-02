package org.example.ai_agent.chat.assistant;

import dev.langchain4j.service.AiServices;
import io.micrometer.core.instrument.MeterRegistry;
import org.example.ai_agent.chat.dto.ChatRequest;
import org.example.ai_agent.chat.memory.ChatMemoryProvider;
import org.example.ai_agent.chat.memory.ConversationMemoryBlock;
import org.example.ai_agent.chat.memory.ConversationMemoryService;
import org.example.ai_agent.document.service.DocumentService;
import org.example.ai_agent.knowledge.service.HybridRetrievalService;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.example.ai_agent.llm.AiModelRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 创建带有会话级上下文的 AI Service 代理。
 * 支持确定性 Fast RAG（无工具直推）与受控 Agent 模式（限步工具调用 + 轨迹回传）。
 */
@Service
public class GeneralAssistantFactory {

    private final AiModelRegistry aiModelRegistry;
    private final ChatMemoryProvider chatMemoryProvider;
    private final KnowledgeBaseService knowledgeBaseService;
    private final DocumentService documentService;
    private final ConversationMemoryService conversationMemory;
    private final HybridRetrievalService hybridRetrievalService;
    private final MeterRegistry meterRegistry;
    private final int maxToolCalls;

    public GeneralAssistantFactory(AiModelRegistry aiModelRegistry,
                                   ChatMemoryProvider chatMemoryProvider,
                                   KnowledgeBaseService knowledgeBaseService,
                                   DocumentService documentService,
                                   ConversationMemoryService conversationMemory) {
        this(aiModelRegistry, chatMemoryProvider, knowledgeBaseService, documentService,
                conversationMemory, null, null, 4);
    }

    @Autowired
    public GeneralAssistantFactory(AiModelRegistry aiModelRegistry,
                                   ChatMemoryProvider chatMemoryProvider,
                                   KnowledgeBaseService knowledgeBaseService,
                                   DocumentService documentService,
                                   ConversationMemoryService conversationMemory,
                                   @Autowired(required = false) HybridRetrievalService hybridRetrievalService,
                                   @Autowired(required = false) MeterRegistry meterRegistry,
                                   @Value("${assistant.agent.max-tool-calls:4}") int maxToolCalls) {
        this.aiModelRegistry = aiModelRegistry;
        this.chatMemoryProvider = chatMemoryProvider;
        this.knowledgeBaseService = knowledgeBaseService;
        this.documentService = documentService;
        this.conversationMemory = conversationMemory;
        this.hybridRetrievalService = hybridRetrievalService;
        this.meterRegistry = meterRegistry;
        this.maxToolCalls = Math.max(1, maxToolCalls);
    }

    public GeneralAssistant createAssistant(ChatRequest chatRequest) {
        String effectiveModelId = normalizeModelId(chatRequest.getEffectiveModelId());
        if (chatRequest.isRagMode() && !chatRequest.isAgentMode()) {
            // 确定性 Fast RAG 上下文已由 AssistantInputBuilder 完成检索并写入提示词。
            // 关闭工具既避免重复检索，也防止部分 OpenAI-compatible 流式模型输出协议标记。
            return createAssistant(effectiveModelId, null, null, chatRequest);
        }

        AgentToolGuard guard = new AgentToolGuard(
                maxToolCalls,
                chatRequest.getToolEventListener(),
                meterRegistry
        );
        KnowledgeAssistantToolGateway toolGateway = new KnowledgeAssistantToolGateway(
                chatRequest.getUserId(),
                chatRequest.isAdminRequest(),
                chatRequest.isMaintainerRequest(),
                chatRequest.getKnowledgeBaseIds(),
                knowledgeBaseService,
                documentService,
                hybridRetrievalService,
                chatRequest.getMaxRetrievedDocs() != null ? chatRequest.getMaxRetrievedDocs() : 5,
                chatRequest.getMinSimilarity() != null ? chatRequest.getMinSimilarity() : 0.3D,
                chatRequest::recordToolRetrievedSources
        );
        KnowledgeAssistantTools knowledgeTools = new KnowledgeAssistantTools(toolGateway, guard);
        return createAssistant(effectiveModelId, knowledgeTools, guard, chatRequest);
    }

    private GeneralAssistant createAssistant(String modelId,
                                             KnowledgeAssistantTools knowledgeTools,
                                             AgentToolGuard guard,
                                             ChatRequest request) {
        // Keep the system prompt ahead of history; by default it is appended after pre-loaded turns.
        var memory = dev.langchain4j.memory.chat.MessageWindowChatMemory.builder()
                .maxMessages(Math.max(256, (request.getContextTurns() == null ? 0 : request.getContextTurns().size() * 2) + 64))
                .alwaysKeepSystemMessageFirst(true)
                .build();
        if (request.getMemoryBlock() != null) {
            // Older turns replaced by a summary: background data precedes the recent originals.
            memory.add(dev.langchain4j.data.message.UserMessage.from(request.getMemoryBlock()));
            memory.add(dev.langchain4j.data.message.AiMessage.from(ConversationMemoryBlock.ACKNOWLEDGEMENT));
        }
        if (request.getContextTurns() != null) {
            for (var turn : request.getContextTurns()) {
                memory.add(dev.langchain4j.data.message.UserMessage.from(turn.userText()));
                memory.add(dev.langchain4j.data.message.AiMessage.from(turn.assistantText()));
            }
        }
        dev.langchain4j.memory.chat.ChatMemoryProvider memoryProvider =
                memoryId -> memory;

        var builder = AiServices.builder(GeneralAssistant.class)
                .streamingChatModel(new InputBudgetStreamingChatModel(aiModelRegistry.getStreamingModel(modelId),
                        request.getResolvedInputBudgetTokens(), request.getResolvedTokenEstimatorModel()))
                .chatMemoryProvider(memoryProvider);
        if (knowledgeTools != null && request.isHistoryRecallAvailable()) {
            builder.tools(knowledgeTools, new ConversationHistoryTools(
                    request.getConversationId(), conversationMemory, guard));
        } else if (knowledgeTools != null) {
            builder.tools(knowledgeTools);
        }
        return builder.build();
    }

    private String normalizeModelId(String modelId) {
        String effectiveModelId = modelId != null ? modelId.trim() : "";
        if (effectiveModelId.isEmpty()) {
            throw new IllegalArgumentException("模型ID不能为空");
        }
        return effectiveModelId;
    }
}
