package org.example.ai_agent.knowledge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.r2dbc.spi.Row;
import io.r2dbc.spi.RowMetadata;
import org.example.ai_agent.chat.domain.CompletedContextTurn;
import org.example.ai_agent.chat.dto.ChatRequest;
import org.example.ai_agent.chat.entity.Message;
import org.example.ai_agent.chat.memory.ConversationHistory;
import org.example.ai_agent.chat.memory.ConversationMemory;
import org.example.ai_agent.chat.memory.ConversationMemoryProperties;
import org.example.ai_agent.chat.memory.ConversationMemoryService;
import org.example.ai_agent.chat.repository.MessageRepository;
import org.example.ai_agent.chat.service.ChatRetrievalReader;
import org.example.ai_agent.chat.service.ConversationContextLoader;
import org.example.ai_agent.knowledge.domain.KnowledgeVisibilityScope;
import org.example.ai_agent.knowledge.domain.RetrievalOutcome;
import org.example.ai_agent.knowledge.domain.RetrievalSnapshot;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseCreateDto;
import org.example.ai_agent.knowledge.entity.KnowledgeBase;
import org.example.ai_agent.knowledge.repository.KnowledgeBaseRepository;
import org.example.ai_agent.knowledge.repository.KnowledgeDocumentRepository;
import org.example.ai_agent.llm.ModelCatalogProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.core.RowsFetchSpec;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeVisibilityRbacTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeDocumentRepository documentRepository;
    @Mock
    private org.example.ai_agent.knowledge.cleanup.KnowledgeCleanupCommands cleanupCommands;
    @Mock
    private KnowledgeChunkSearchService chunkSearchService;

    @Test
    void maintainerOnlyKnowledgeBaseIsReadableOnlyByMaintainerNotMemberOrPureTeamAdmin() {
        KnowledgeBaseAccessResolver resolver = new KnowledgeBaseAccessResolver(knowledgeBaseRepository);
        KnowledgeBase internalNotes = new KnowledgeBase();
        internalNotes.setId(20L);
        internalNotes.setCreatorId(100L);
        internalNotes.setStatus("ACTIVE");
        internalNotes.setDeletionStatus("ACTIVE");
        internalNotes.applyVisibilityScope(KnowledgeVisibilityScope.MAINTAINER_ONLY);

        // Regular MEMBER (not maintainer, not recoveryAdmin) -> denied
        StepVerifier.create(resolver.authorizeRead(internalNotes, 100L, false, false))
                .expectError(SecurityException.class)
                .verify();

        // MAINTAINER (even if not creator) -> allowed
        StepVerifier.create(resolver.authorizeRead(internalNotes, 200L, false, true))
                .expectNext(internalNotes)
                .verifyComplete();

        // KnowledgeBaseServiceImpl also rejects non-maintainer creating MAINTAINER_ONLY KB
        KnowledgeBaseServiceImpl service = new KnowledgeBaseServiceImpl(
                knowledgeBaseRepository, documentRepository, cleanupCommands, chunkSearchService);
        KnowledgeBaseCreateDto createDto = new KnowledgeBaseCreateDto();
        createDto.setName("内部排障笔记");
        createDto.setVisibilityScope("MAINTAINER_ONLY");

        StepVerifier.create(service.createKnowledgeBase(createDto, 50L, false, false))
                .expectError(SecurityException.class)
                .verify();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void retrievalReaderDistinguishesRestrictedFromVersionRetiredAndRedactsMessage() throws Exception {
        DatabaseClient database = mock(DatabaseClient.class);
        DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
        ObjectMapper json = new ObjectMapper();
        ChatRetrievalReader reader = new ChatRetrievalReader(database, json);

        when(database.sql(anyString())).thenReturn(spec);
        when(spec.bind(anyString(), any())).thenReturn(spec);

        String snapshot = json.writeValueAsString(new RetrievalSnapshot(
                RetrievalOutcome.Status.FOUND,
                List.of(),
                List.of(
                        new RetrievalSnapshot.Source(10L, 101L, 1L, 1001L), // active doc, readable=0 (restricted)
                        new RetrievalSnapshot.Source(11L, 102L, 1L, 1002L)  // active doc, readable=1, old chunk retired
                )));

        Row restrictedDocRow = row(Map.of(
                "document_id", 101L,
                "knowledge_base_id", 10L,
                "title", "机密内部排障笔记",
                "knowledge_base_name", "内部笔记库",
                "readable", 0));
        Row retiredVersionRow = row(Map.of(
                "document_id", 102L,
                "knowledge_base_id", 11L,
                "title", "团队部署手册",
                "knowledge_base_name", "团队手册库",
                "readable", 1));

        when(spec.map(any(BiFunction.class))).thenAnswer(call -> {
            BiFunction<Row, RowMetadata, Object> mapper = call.getArgument(0);
            RowsFetchSpec fetch = mock(RowsFetchSpec.class);
            when(fetch.all()).thenReturn(Flux.just(restrictedDocRow, retiredVersionRow)
                    .map(r -> mapper.apply(r, null)));
            return fetch;
        });

        StepVerifier.create(reader.read(snapshot, 42L, false, false))
                .assertNext(view -> {
                    assertThat(view.containsRestrictedSource()).isTrue();
                    assertThat(view.sources()).hasSize(2);

                    // Restricted source leaks neither title nor KB name
                    var restricted = view.sources().get(0);
                    assertThat(restricted.available()).isFalse();
                    assertThat(restricted.status()).isEqualTo(ChatRetrievalReader.STATUS_UNAVAILABLE);
                    assertThat(restricted.documentTitle()).isNull();
                    assertThat(restricted.knowledgeBaseName()).isNull();

                    // Retired version keeps readable document info so UI can offer "view latest"
                    var retired = view.sources().get(1);
                    assertThat(retired.available()).isFalse();
                    assertThat(retired.status()).isEqualTo(ChatRetrievalReader.STATUS_VERSION_RETIRED);
                    assertThat(retired.documentTitle()).isEqualTo("团队部署手册");
                    assertThat(retired.knowledgeBaseName()).isEqualTo("团队手册库");
                })
                .verifyComplete();
    }

    @Test
    void contextLoaderRedactsOnlyRestrictedTurnsAndClearsArchivedMemoryAfterDowngrade() {
        MessageRepository messageRepository = mock(MessageRepository.class);
        ConversationMemoryService memoryService = mock(ConversationMemoryService.class);
        ChatRetrievalReader retrievalReader = mock(ChatRetrievalReader.class);
        ModelCatalogProperties models = new ModelCatalogProperties();
        ModelCatalogProperties.ModelConfig config = new ModelCatalogProperties.ModelConfig();
        config.setInputBudgetTokens(4000);
        models.setModels(Map.of("test-model", config));

        ConversationMemoryProperties memoryProperties = new ConversationMemoryProperties();
        memoryProperties.setEnabled(true);
        when(memoryService.properties()).thenReturn(memoryProperties);

        ConversationMemory archived = new ConversationMemory(1, 5L, "包含旧内部笔记摘要的归档总结", List.of());
        CompletedContextTurn normalTurn = new CompletedContextTurn(
                "turn-public", "如何配置代理？", "团队手册说明配置如下。", LocalDateTime.now().minusMinutes(5), 6L);
        CompletedContextTurn restrictedTurn = new CompletedContextTurn(
                "turn-internal", "数据库密码轮换步骤？", "内部笔记机密步骤：SSH 登录主节点...", LocalDateTime.now().minusMinutes(2), 7L);
        ConversationHistory history = new ConversationHistory(archived, List.of(normalTurn, restrictedTurn));

        when(memoryService.load(99L)).thenReturn(Mono.just(archived));
        when(messageRepository.findCompletedContextAfter(99L, 5L, 100))
                .thenReturn(Flux.just(normalTurn, restrictedTurn));
        when(messageRepository.findLegacyContext(99L)).thenReturn(Flux.empty());
        when(retrievalReader.inspectConversationAccess(99L, 42L, false, false))
                .thenReturn(Mono.just(new ChatRetrievalReader.ConversationAccessSummary(
                        Set.of("turn-internal"), Set.of(201L, 202L), Map.of())));

        ConversationContextLoader loader = new ConversationContextLoader(
                messageRepository, models, memoryService, retrievalReader);
        ChatRequest request = ChatRequest.builder()
                .conversationId(99L)
                .userId(42L)
                .model("test-model")
                .prompt("接着刚才的说")
                .adminRequest(false)
                .maintainerRequest(false)
                .build();

        StepVerifier.create(loader.prepare(request, "接着刚才的说"))
                .assertNext(preparedInput -> {
                    assertThat(request.getMemoryBlock()).isNull();
                    assertThat(request.isHistoryRecallAvailable()).isFalse();
                    // 整轮跳过受限轮次（userText 与 assistantText 均不进入上下文）
                    assertThat(request.getContextTurns()).hasSize(1);
                    assertThat(request.getContextTurns().getFirst().turnId()).isEqualTo("turn-public");
                    assertThat(request.getContextTurns().getFirst().assistantText()).isEqualTo("团队手册说明配置如下。");
                })
                .verifyComplete();
    }

    private static Row row(Map<String, Object> values) {
        Row row = mock(Row.class);
        when(row.get(anyString(), any())).thenAnswer(call -> values.get((String) call.getArgument(0)));
        return row;
    }
}
