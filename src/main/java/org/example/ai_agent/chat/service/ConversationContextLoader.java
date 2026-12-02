package org.example.ai_agent.chat.service;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import io.micrometer.core.instrument.Metrics;
import org.example.ai_agent.llm.ModelCatalogProperties;
import org.example.ai_agent.chat.domain.CompletedContextTurn;
import org.example.ai_agent.chat.dto.ChatRequest;
import org.example.ai_agent.chat.entity.Message;
import org.example.ai_agent.chat.repository.MessageRepository;
import org.example.ai_agent.chat.assistant.AssistantInputBudget;
import org.example.ai_agent.chat.memory.ArchivedTurn;
import org.example.ai_agent.chat.memory.ConversationHistory;
import org.example.ai_agent.chat.memory.ConversationMemory;
import org.example.ai_agent.chat.memory.ConversationMemoryBlock;
import org.example.ai_agent.chat.memory.ConversationMemoryService;
import org.example.ai_agent.knowledge.domain.RetrievalSnapshot;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Component
public class ConversationContextLoader implements org.example.ai_agent.chat.domain.ConversationContext {
    private final MessageRepository messages;
    private final ModelCatalogProperties models;
    private final ConversationMemoryService memory;
    private final ChatRetrievalReader retrievalReader;

    public record AuthorizedHistory(ConversationHistory history,
                                    ChatRetrievalReader.ConversationAccessSummary access) { }

    public ConversationContextLoader(MessageRepository messages, ModelCatalogProperties models,
                                     ConversationMemoryService memory) {
        this(messages, models, memory, (ChatRetrievalReader) null);
    }

    @Autowired
    public ConversationContextLoader(MessageRepository messages, ModelCatalogProperties models,
                                     ConversationMemoryService memory,
                                     ObjectProvider<ChatRetrievalReader> retrievalReaderProvider) {
        this(messages, models, memory,
                retrievalReaderProvider != null ? retrievalReaderProvider.getIfAvailable() : null);
    }

    public ConversationContextLoader(MessageRepository messages, ModelCatalogProperties models,
                                     ConversationMemoryService memory,
                                     ChatRetrievalReader retrievalReader) {
        this.messages = messages;
        this.models = models;
        this.memory = memory;
        this.retrievalReader = retrievalReader;
    }

    /**
     * 先加载并按当前账号角色整轮过滤受限历史，再供问题改写、历史召回和最终回答共用。
     */
    public Mono<AuthorizedHistory> loadAuthorized(ChatRequest request) {
        return load(request.getConversationId())
                .flatMap(history -> filterForActor(request, history));
    }

    public Mono<String> prepare(ChatRequest request, String input) {
        return loadAuthorized(request)
                .flatMap(authorized -> prepareAuthorized(request, input, authorized));
    }

    Mono<String> prepare(ChatRequest request, String input, ConversationHistory history) {
        return filterForActor(request, history)
                .flatMap(authorized -> prepareAuthorized(request, input, authorized));
    }

    Mono<String> prepareAuthorized(ChatRequest request, String input, AuthorizedHistory authorized) {
        ConversationHistory sanitized = authorized.history();
        boolean hasRestrictions = authorized.access().hasRestrictions();
        String question = request.getTrimmedMessage();
        boolean recall = !hasRestrictions
                && sanitized.memory().hasArchive()
                && ConversationMemoryBlock.refersToEarlierConversation(question);
        String query = request.getRetrievalContext() != null && request.getRetrievalContext().question() != null
                ? request.getRetrievalContext().question() : question;
        Mono<List<ArchivedTurn>> recalled = recall
                ? memory.recall(request.getConversationId(), query, memory.properties().getRecallMaxResults(), "auto")
                : Mono.just(List.of());
        return recalled.map(hits -> {
            String prepared = prepareInput(request, input, sanitized, hits);
            request.setInheritedContextSources(collectInheritedSources(request, authorized));
            return prepared;
        });
    }

    private Mono<AuthorizedHistory> filterForActor(ChatRequest request, ConversationHistory history) {
        if (retrievalReader == null) {
            return Mono.just(new AuthorizedHistory(history, ChatRetrievalReader.ConversationAccessSummary.EMPTY));
        }
        return retrievalReader.inspectConversationAccess(
                        request.getConversationId(),
                        request.getUserId(),
                        request.isAdminRequest(),
                        request.isMaintainerRequest())
                .defaultIfEmpty(ChatRetrievalReader.ConversationAccessSummary.EMPTY)
                .map(access -> new AuthorizedHistory(skipRestrictedTurns(history, access), access));
    }

    private ConversationHistory skipRestrictedTurns(ConversationHistory history,
                                                    ChatRetrievalReader.ConversationAccessSummary access) {
        if (access == null || !access.hasRestrictions()) {
            return history;
        }
        Set<String> restrictedTurnIds = access.restrictedTurnIds();
        // 整轮跳过受限轮次（userText 与 assistantText 一并移除），确保不泄露给改写模型或后续回答模型。
        List<CompletedContextTurn> allowedTurns = history.turns().stream()
                .filter(turn -> turn.turnId() == null || !restrictedTurnIds.contains(turn.turnId()))
                .toList();
        // 若会话存在降权后不可访问的受限轮次，清空归档记忆摘要以防摘要夹带内部笔记正文。
        return new ConversationHistory(ConversationMemory.EMPTY, allowedTurns);
    }

    private List<RetrievalSnapshot.Source> collectInheritedSources(ChatRequest request, AuthorizedHistory authorized) {
        Map<String, List<RetrievalSnapshot.Source>> byTurn = authorized.access().turnAuthoritySources();
        if (byTurn == null || byTurn.isEmpty()) {
            return List.of();
        }
        Set<String> restricted = authorized.access().restrictedTurnIds();
        LinkedHashSet<RetrievalSnapshot.Source> inherited = new LinkedHashSet<>();
        if (request.getContextTurns() != null) {
            for (CompletedContextTurn turn : request.getContextTurns()) {
                if (turn.turnId() != null && !restricted.contains(turn.turnId())) {
                    List<RetrievalSnapshot.Source> sources = byTurn.get(turn.turnId());
                    if (sources != null) {
                        inherited.addAll(sources);
                    }
                }
            }
        }
        // 若本次回答注入了归档记忆摘要，则一并继承非受限归档轮次的来源标识。
        if (request.getMemoryBlock() != null && !request.getMemoryBlock().isBlank()) {
            for (var entry : byTurn.entrySet()) {
                if (!restricted.contains(entry.getKey())) {
                    inherited.addAll(entry.getValue());
                }
            }
        }
        return inherited.isEmpty() ? List.of() : List.copyOf(inherited);
    }

    private String prepareInput(ChatRequest request, String input, ConversationHistory history,
                                List<ArchivedTurn> recalled) {
        var config = models.getModels().get(request.getEffectiveModelId());
        request.setResolvedInputBudgetTokens(config == null ? null : config.getInputBudgetTokens());
        request.setResolvedTokenEstimatorModel(config == null ? null : config.getTokenEstimatorModel());
        List<String> candidates = new ArrayList<>(List.of(input));
        List<org.example.ai_agent.knowledge.service.RagService.RetrievalContext> contexts = new ArrayList<>();
        if (request.getRetrievalContext() != null) {
            var context = request.getRetrievalContext();
            contexts.add(context);
            var evidence = new ArrayList<>(context.relevantDocuments());
            while (evidence.size() > 1) {
                evidence.removeLast();
                StringBuilder textBuilder = new StringBuilder();
                for (int i = 0; i < evidence.size(); i++) {
                    if (i > 0) {
                        textBuilder.append("\n---\n");
                    }
                    var match = evidence.get(i);
                    textBuilder.append("[").append(i + 1).append("] 文档：").append(match.getDocumentTitle())
                            .append("\n内容：").append(match.getContent());
                }
                String text = textBuilder.toString();
                context = new org.example.ai_agent.knowledge.service.RagService.RetrievalContext(context.question(),
                        List.copyOf(evidence), text, evidence.size(), context.retrievalTime(),
                        context.status(), context.channels());
                contexts.add(context);
                candidates.add(AssistantInputBuilder.buildKnowledgeAugmentedPrompt(request, context));
            }
        }
        boolean toolsEnabled = !request.isRagMode() || request.isAgentMode();
        request.setHistoryRecallAvailable(toolsEnabled && memory.properties().isEnabled()
                && history.memory().hasArchive());
        var command = new InputRequest(request.getConversationId(), request.getEffectiveModelId(), candidates,
                org.example.ai_agent.chat.assistant.GeneralAssistant.SYSTEM_PROMPT, assistantTools(request));
        var selection = select(command, history, config, recalled);
        var prepared = selection.prepared();
        request.setContextTurns(prepared.turns());
        request.setEstimatedInputTokens(prepared.estimatedInputTokens());
        request.setMemoryBlock(selection.memoryBlock());
        if (selection.memoryBlock() == null || selection.memoryBlock().isBlank()) {
            // 当归档记忆摘要因输入预算被裁掉或未注入时，同步关闭历史回查工具，避免工具直读归档原文而漏记归档来源。
            request.setHistoryRecallAvailable(false);
        }
        request.setMemoryCompactionDue(selection.compactionDue());
        if (!contexts.isEmpty()) request.setRetrievalContext(contexts.get(prepared.candidateIndex()));
        return prepared.input();
    }

    /** Descriptions of exactly the tools GeneralAssistantFactory will expose for this request. */
    static List<String> assistantTools(ChatRequest request) {
        if (request.isRagMode() && !request.isAgentMode()) return List.of();
        List<String> tools = new ArrayList<>(dev.langchain4j.agent.tool.ToolSpecifications.toolSpecificationsFrom(
                        org.example.ai_agent.chat.assistant.KnowledgeAssistantTools.class)
                .stream().map(ToolSpecification::toJson).toList());
        if (request.isHistoryRecallAvailable()) {
            dev.langchain4j.agent.tool.ToolSpecifications.toolSpecificationsFrom(
                            org.example.ai_agent.chat.assistant.ConversationHistoryTools.class)
                    .stream().map(ToolSpecification::toJson).forEach(tools::add);
        }
        return List.copyOf(tools);
    }

    @Override
    public java.util.concurrent.CompletionStage<PreparedInput> prepare(InputRequest request) {
        return load(request.conversationId())
                .map(history -> select(request, history, models.getModels().get(request.modelId()), List.of()).prepared())
                .toFuture();
    }

    private static final int COMPLETED_CONTEXT_LIMIT = 100;

    /** Reads memory before the originals, so every turn after the watermark is guaranteed to be present. */
    public Mono<ConversationHistory> load(Long conversationId) {
        return memory.load(conversationId).flatMap(state -> loadTurns(conversationId, state)
                .map(turns -> new ConversationHistory(state, turns.stream()
                        .filter(turn -> !state.hasArchive() || turn.sequenceId() == null
                                || turn.sequenceId() > state.coveredThroughSeq())
                        .toList())));
    }

    private Mono<List<CompletedContextTurn>> loadTurns(Long conversationId,
                                                       org.example.ai_agent.chat.memory.ConversationMemory state) {
        var completedTurns = state.hasArchive()
                ? messages.findCompletedContextAfter(conversationId, state.coveredThroughSeq(), COMPLETED_CONTEXT_LIMIT)
                : messages.findCompletedContext(conversationId);
        return Mono.zip(completedTurns.collectList(),
                        messages.findLegacyContext(conversationId).collectList())
                .map(rows -> {
                    List<CompletedContextTurn> turns = new ArrayList<>(rows.getT1());
                    turns.addAll(legacyPairs(rows.getT2()));
                    turns.sort(Comparator.comparing(CompletedContextTurn::completedAt)
                            .thenComparing(CompletedContextTurn::sequenceId, Comparator.nullsFirst(Long::compareTo))
                            .thenComparing(CompletedContextTurn::turnId));
                    return List.copyOf(turns);
                });
    }

    private Selection select(InputRequest request, ConversationHistory conversation,
                             ModelCatalogProperties.ModelConfig config, List<ArchivedTurn> recalled) {
        List<CompletedContextTurn> history = conversation.turns();
        var budget = new AssistantInputBudget(config == null ? null : config.getInputBudgetTokens(),
                config == null ? null : config.getTokenEstimatorModel());
        long overhead = budget.estimateInput(List.of(SystemMessage.from(request.systemPrompt())),
                request.toolDescriptions());
        if (!request.toolDescriptions().isEmpty()) {
            int reserve = config == null || config.getToolOutputReserveTokens() == null
                    ? 1024 : config.getToolOutputReserveTokens();
            overhead += Math.max(128, Math.min(budget.limit() / 2, reserve));
        }
        var settings = memory.properties();
        String block = settings.isEnabled() ? ConversationMemoryBlock.render(conversation.memory(), recalled, budget,
                (long) (budget.limit() * settings.getMemoryMaxRatio()), settings.getRecallMaxChars()) : null;
        int candidate = firstFitting(request, budget, overhead + ConversationMemoryBlock.cost(budget, block));
        if (candidate < 0 && block != null) {
            // The question and its evidence outrank background memory.
            block = null;
            candidate = firstFitting(request, budget, overhead);
        }
        if (candidate < 0) throw ChatStreamClientException.inputTooLarge();
        String input = request.inputCandidates().get(candidate);
        long inputCost = budget.estimateMessage(UserMessage.from(input));
        long fixed = inputCost + overhead + ConversationMemoryBlock.cost(budget, block);

        // Select a contiguous suffix of whole turns, including space recovered by reducing evidence.
        long total = fixed;
        long unsummarized = 0;
        int first = history.size();
        for (int index = history.size() - 1; index >= 0; index--) {
            var turn = history.get(index);
            long cost = budget.estimateMessage(UserMessage.from(turn.userText()))
                    + budget.estimateMessage(AiMessage.from(turn.assistantText()));
            unsummarized += cost;
            if (first == index + 1 && total + cost <= budget.limit()) {
                total += cost;
                first = index;
            }
        }
        // Turns after the watermark that did not fit are neither summarized nor sent.
        boolean gap = first > 0;
        if (gap && settings.isEnabled()) Metrics.counter("assistant.memory.context.gap").increment();
        long historyBudget = Math.max(0, budget.limit() - fixed);
        boolean due = settings.isEnabled() && request.conversationId() != null
                && (gap || unsummarized + inputCost > settings.getTriggerRatio() * historyBudget);
        return new Selection(new PreparedInput(input, candidate, history.subList(first, history.size()), (int) total),
                block, due);
    }

    private static int firstFitting(InputRequest request, AssistantInputBudget budget, long overhead) {
        for (int candidate = 0; candidate < request.inputCandidates().size(); candidate++) {
            long fixed = budget.estimateMessage(UserMessage.from(request.inputCandidates().get(candidate))) + overhead;
            if (fixed <= budget.limit()) return candidate;
        }
        return -1;
    }

    private record Selection(PreparedInput prepared, String memoryBlock, boolean compactionDue) {
    }

    public static List<CompletedContextTurn> legacyPairs(List<Message> descending) {
        List<Message> ordered = new ArrayList<>(descending);
        ordered.sort(Comparator.comparing(Message::getTimestamp).thenComparing(Message::getId));
        List<CompletedContextTurn> pairs = new ArrayList<>();
        Message user = null;
        for (Message message : ordered) {
            if ("user".equals(message.getSender())) {
                user = message;
            } else {
                if ("ai".equals(message.getSender()) && user != null && Objects.equals(user.getModel(), message.getModel())) {
                    pairs.add(new CompletedContextTurn("legacy-" + message.getId(), user.getContent(),
                            message.getContent(), message.getTimestamp(), message.getId()));
                }
                user = null;
            }
        }
        return pairs;
    }
}
