package org.example.ai_agent.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.r2dbc.spi.Row;
import io.r2dbc.spi.RowMetadata;
import org.example.ai_agent.admin.controller.AdminUserController;
import org.example.ai_agent.admin.dto.AdminPageDto;
import org.example.ai_agent.admin.service.AdminUserQuery;
import org.example.ai_agent.auth.config.AuthPolicyProperties;
import org.example.ai_agent.auth.entity.AdminUser;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.AdminUserRepository;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.repository.UserRoleRepository;
import org.example.ai_agent.auth.security.JwtUtil;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.auth.security.SecurityConfig;
import org.example.ai_agent.auth.service.RepositoryActorIdentityLookup;
import org.example.ai_agent.auth.service.TeamRoleService;
import org.example.ai_agent.auth.service.TeamRoleServiceImpl;
import org.example.ai_agent.auth.service.TicketService;
import org.example.ai_agent.auth.service.UserService;
import org.example.ai_agent.chat.assistant.GeneralAssistantFactory;
import org.example.ai_agent.chat.assistant.KnowledgeAssistantToolGateway;
import org.example.ai_agent.chat.assistant.KnowledgeAssistantTools;
import org.example.ai_agent.chat.assistant.RetrievalQueryRewriter;
import org.example.ai_agent.chat.controller.AiController;
import org.example.ai_agent.chat.controller.ConversationController;
import org.example.ai_agent.chat.domain.CompletedContextTurn;
import org.example.ai_agent.chat.dto.ChatRequest;
import org.example.ai_agent.chat.dto.ConversationWithPreview;
import org.example.ai_agent.chat.entity.ChatTurnRow;
import org.example.ai_agent.chat.entity.Conversation;
import org.example.ai_agent.chat.entity.Message;
import org.example.ai_agent.chat.memory.ConversationHistory;
import org.example.ai_agent.chat.memory.ConversationMemory;
import org.example.ai_agent.chat.memory.ConversationMemoryProperties;
import org.example.ai_agent.chat.memory.ConversationMemoryService;
import org.example.ai_agent.chat.memory.MemoryTestSupport;
import org.example.ai_agent.chat.repository.ChatTurnRepository;
import org.example.ai_agent.chat.repository.ConversationRepository;
import org.example.ai_agent.chat.repository.MessageRepository;
import org.example.ai_agent.chat.repository.RedisChatMemoryStore;
import org.example.ai_agent.chat.service.AiChatService;
import org.example.ai_agent.chat.service.AiChatServiceImpl;
import org.example.ai_agent.chat.service.AssistantConversationTurn;
import org.example.ai_agent.chat.service.AssistantInputBuilder;
import org.example.ai_agent.chat.service.ChatRetrievalReader;
import org.example.ai_agent.chat.service.ChatStreamEventFactory;
import org.example.ai_agent.chat.service.ChatTurnLifecycle;
import org.example.ai_agent.chat.service.ConversationContextLoader;
import org.example.ai_agent.chat.service.ConversationService;
import org.example.ai_agent.chat.service.ConversationServiceImpl;
import org.example.ai_agent.common.admission.ChatAdmissionService;
import org.example.ai_agent.common.domain.TeamRole;
import org.example.ai_agent.common.observability.ChatStreamTelemetry;
import org.example.ai_agent.common.persistence.CacheConfig;
import org.example.ai_agent.common.web.ReactiveMultipartFormReader;
import org.example.ai_agent.document.config.DocumentUploadProperties;
import org.example.ai_agent.document.controller.KnowledgeDocumentController;
import org.example.ai_agent.document.controller.KnowledgeDocumentUploadFacade;
import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.document.service.DocumentChunkService;
import org.example.ai_agent.document.service.DocumentService;
import org.example.ai_agent.knowledge.cleanup.KnowledgeCleanupCommands;
import org.example.ai_agent.knowledge.controller.KnowledgeAccessContextResolver;
import org.example.ai_agent.knowledge.controller.KnowledgeController;
import org.example.ai_agent.knowledge.domain.RetrievalOutcome;
import org.example.ai_agent.knowledge.domain.RetrievalSnapshot;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseCreateDto;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseDto;
import org.example.ai_agent.knowledge.dto.KnowledgeSearchResultDto;
import org.example.ai_agent.knowledge.service.HybridRetrievalService;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.example.ai_agent.knowledge.service.KnowledgeChunkSearchService;
import org.example.ai_agent.knowledge.service.RagService;
import org.example.ai_agent.llm.AiModelRegistry;
import org.example.ai_agent.llm.ChatModelRoutingPolicy;
import org.example.ai_agent.llm.ModelCatalogProperties;
import org.example.ai_agent.search.controller.SearchController;
import org.example.ai_agent.search.entity.ConversationDocument;
import org.example.ai_agent.search.repository.ConversationDocumentRepository;
import org.example.ai_agent.search.repository.SearchHistoryRepository;
import org.example.ai_agent.search.service.ConversationSearchIndexQueue;
import org.example.ai_agent.search.service.SearchService;
import org.example.ai_agent.search.service.SearchServiceImpl;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.data.elasticsearch.core.ReactiveElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.query.Query;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.http.codec.multipart.FormFieldPart;
import org.springframework.http.codec.multipart.Part;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.core.RowsFetchSpec;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * M1 安全门禁核心回归测试：
 * 1. 维护者查内部笔记 -> 助手复述整理清单 -> 撤销维护者并沿用原 JWT -> 历史详情/搜索/最近会话/改写输入全部隔离，且同一会话继续问公开手册正常回答；
 * 2. 原文档已删除时无法证明有权 -> 隐藏正文（区别于旧版本已清理但文档仍可读）；
 * 3. 纯业务 ADMIN 无法通过管理端文档列表/知识库列表/管理上传越过维护者边界；
 * 4. 同号 RECOVERY_ADMIN 无法通过个人会话/搜索/对话接口冒充业务用户。
 */
class M1SecurityGateRegressionTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void downgradeAfterParaphraseRedactsDetailsSearchPreviewAndRewriterWhileAllowingPublicFollowUp() throws Exception {
        // --- 1. 准备维护者查内部笔记 + 复述整理成清单的两轮历史 ---
        Long userId = 42L;
        Long convId = 500L;
        RetrievalSnapshot.Source internalSource = new RetrievalSnapshot.Source(10L, 101L, 1L, 1001L);

        // 第 1 轮：维护者直接查询内部笔记
        String turn1Json = json.writeValueAsString(new RetrievalSnapshot(
                RetrievalOutcome.Status.FOUND, List.of(), List.of(internalSource), List.of()));

        // 第 2 轮：普通追问复述成清单，验证 ContextLoader 自动继承第 1 轮来源
        MessageRepository messageRepo = mock(MessageRepository.class);
        ConversationMemoryService memoryService = mock(ConversationMemoryService.class);
        ChatRetrievalReader mockReaderForTurn2 = mock(ChatRetrievalReader.class);
        ModelCatalogProperties models = new ModelCatalogProperties();
        ModelCatalogProperties.ModelConfig cfg = new ModelCatalogProperties.ModelConfig();
        cfg.setInputBudgetTokens(4000);
        models.setModels(Map.of("test-model", cfg));
        ConversationMemoryProperties memProps = new ConversationMemoryProperties();
        memProps.setEnabled(true);
        when(memoryService.properties()).thenReturn(memProps);

        CompletedContextTurn turn1 = new CompletedContextTurn(
                "turn-1", "如何重置内部主库密码？", "内部笔记步骤：SSH 到堡垒机执行 rotate-root-secret。",
                LocalDateTime.now().minusMinutes(10), 1L);
        when(memoryService.load(convId)).thenReturn(Mono.just(ConversationMemory.EMPTY));
        when(messageRepo.findCompletedContext(convId)).thenReturn(Flux.just(turn1));
        when(messageRepo.findLegacyContext(convId)).thenReturn(Flux.empty());
        when(mockReaderForTurn2.inspectConversationAccess(convId, userId, false, true))
                .thenReturn(Mono.just(new ChatRetrievalReader.ConversationAccessSummary(
                        Set.of(), Set.of(), Map.of("turn-1", List.of(internalSource)))));

        ConversationContextLoader loaderWhileMaintainer = new ConversationContextLoader(
                messageRepo, models, memoryService, mockReaderForTurn2);
        ChatRequest turn2Request = ChatRequest.builder()
                .conversationId(convId)
                .userId(userId)
                .model("test-model")
                .prompt("把上面步骤整理成清单")
                .adminRequest(false)
                .maintainerRequest(true)
                .build();

        StepVerifier.create(loaderWhileMaintainer.prepare(turn2Request, "把上面步骤整理成清单"))
                .assertNext(prepared -> assertThat(turn2Request.getInheritedContextSources())
                        .containsExactly(internalSource))
                .verifyComplete();

        // 第 2 轮持久化得到的 retrieval_json（仅含 inheritedSources，无新检索 sources）
        String turn2Json = json.writeValueAsString(new RetrievalSnapshot(
                RetrievalOutcome.Status.FOUND, List.of(), List.of(), turn2Request.getInheritedContextSources()));

        // --- 2. 撤销 MAINTAINER 角色并沿用原 JWT，同时验证角色变更清理最近会话缓存 ---
        ConcurrentMapCacheManager cacheManager = new ConcurrentMapCacheManager(CacheConfig.CacheNames.CONVERSATIONS);
        cacheManager.getCache(CacheConfig.CacheNames.CONVERSATIONS).put(userId + ":M", List.of(new ConversationWithPreview()));
        cacheManager.getCache(CacheConfig.CacheNames.CONVERSATIONS).put(userId + ":U", List.of(new ConversationWithPreview()));

        UserRoleRepository userRoleRepo = mock(UserRoleRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        User bob = new User();
        bob.setUserId(userId);
        bob.setUsername("bob");
        bob.setIsGuest(false);
        when(userRepo.findById(userId)).thenReturn(Mono.just(bob));
        when(userRoleRepo.replaceRoles(userId, Set.of(TeamRole.MEMBER), 1L)).thenReturn(Mono.empty());

        TeamRoleService roleService = new TeamRoleServiceImpl(userRoleRepo, userRepo, cacheManager);
        StepVerifier.create(roleService.replaceUserRoles(userId, Set.of(TeamRole.MEMBER), 1L))
                .expectNext(Set.of(TeamRole.MEMBER))
                .verifyComplete();
        assertThat(cacheManager.getCache(CacheConfig.CacheNames.CONVERSATIONS).get(userId + ":M")).isNull();
        assertThat(cacheManager.getCache(CacheConfig.CacheNames.CONVERSATIONS).get(userId + ":U")).isNull();

        // 沿用原 JWT 重新认证 -> 立即失去 MAINTAINER
        JwtUtil jwtUtil = mock(JwtUtil.class);
        ReactiveStringRedisTemplate redisTemplate = mock(ReactiveStringRedisTemplate.class);
        when(jwtUtil.parseAuthenticationClaims("same-jwt")).thenReturn(
                new JwtUtil.AuthenticationClaims("bob", "jti-bob", "USER", userId, null, false));
        when(redisTemplate.hasKey("token:jti:jti-bob")).thenReturn(Mono.just(true));
        when(redisTemplate.hasKey("token:user-revoked:" + userId)).thenReturn(Mono.just(false));
        when(userRoleRepo.findRolesByUserId(userId)).thenReturn(Mono.just(Set.of(TeamRole.MEMBER)));

        SecurityConfig securityConfig = new SecurityConfig(
                jwtUtil, userRepo, mock(AdminUserRepository.class), mock(TicketService.class), redisTemplate,
                roleService, new AuthPolicyProperties(), "http://localhost:3000", false, "", "");
        RequestActorResolver actorResolver = new RequestActorResolver(new RepositoryActorIdentityLookup(userRepo));

        var downgradedActor = securityConfig.combinedAuthenticationManager()
                .authenticate(new UsernamePasswordAuthenticationToken("jwt", "same-jwt"))
                .flatMap(actorResolver::resolve)
                .block();
        assertThat(downgradedActor).isNotNull();
        assertThat(downgradedActor.isMaintainer()).isFalse();

        // --- 3. 验证 ChatRetrievalReader 对第 1 轮（直接引用）与第 2 轮（复述继承）均判定受限并隐藏正文 ---
        DatabaseClient db = mock(DatabaseClient.class);
        DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
        when(db.sql(anyString())).thenReturn(spec);
        when(spec.bind(anyString(), any())).thenReturn(spec);
        Row deniedRow = row(Map.of(
                "document_id", 101L, "knowledge_base_id", 10L,
                "title", "内部主库排障笔记", "knowledge_base_name", "维护者笔记",
                "readable", 0));
        when(spec.map(any(BiFunction.class))).thenAnswer(call -> {
            BiFunction<Row, RowMetadata, Object> mapper = call.getArgument(0);
            RowsFetchSpec fetch = mock(RowsFetchSpec.class);
            when(fetch.all()).thenReturn(Flux.just(deniedRow).map(r -> mapper.apply(r, null)));
            return fetch;
        });

        ChatRetrievalReader realReader = new ChatRetrievalReader(db, json);
        StepVerifier.create(realReader.read(turn1Json, userId, false, false))
                .assertNext(view -> {
                    assertThat(view.containsRestrictedSource()).isTrue();
                    assertThat(view.sources().getFirst().documentTitle()).isNull();
                }).verifyComplete();
        StepVerifier.create(realReader.read(turn2Json, userId, false, false))
                .assertNext(view -> assertThat(view.containsRestrictedSource()).isTrue())
                .verifyComplete();

        // --- 4. 验证历史消息详情、最近会话预览、搜索结果全部隐藏第 1/2 轮 ---
        ConversationRepository convRepo = mock(ConversationRepository.class);
        Conversation conv = new Conversation();
        conv.setId(convId);
        conv.setUserId(userId);
        conv.setTitle("排障对话");

        Message m1User = msg(1L, convId, "user", "如何重置内部主库密码？");
        Message m1Ai = msg(2L, convId, "ai", "内部笔记步骤：SSH 到堡垒机执行 rotate-root-secret。");
        Message m2User = msg(3L, convId, "user", "把上面步骤整理成清单");
        Message m2Ai = msg(4L, convId, "ai", "清单：1. SSH 到堡垒机 2. rotate-root-secret");

        ChatRetrievalReader downgradedReader = mock(ChatRetrievalReader.class);
        when(downgradedReader.inspectConversationAccess(convId, userId, false, false))
                .thenReturn(Mono.just(new ChatRetrievalReader.ConversationAccessSummary(
                        Set.of("turn-1", "turn-2"), Set.of(1L, 2L, 3L, 4L), Map.of())));
        when(downgradedReader.attach(any(Message.class), eq(userId), eq(false)))
                .thenAnswer(inv -> {
                    Message m = inv.getArgument(0);
                    if ("ai".equals(m.getSender())) {
                        m.setContent(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                    }
                    return Mono.just(m);
                });

        when(convRepo.findByIdAndUserId(convId, userId)).thenReturn(Mono.just(conv));
        when(convRepo.findById(convId)).thenReturn(Mono.just(conv));
        when(messageRepo.findByConversationIdOrderByTimestampAsc(convId))
                .thenReturn(Flux.just(m1User, m1Ai, m2User, m2Ai));

        ConversationServiceImpl convService = new ConversationServiceImpl(
                convRepo, messageRepo, mock(ConversationSearchIndexQueue.class),
                cacheManager, mock(RedisChatMemoryStore.class), downgradedReader);

        // 4a. 历史详情中第 1、2 轮 AI 正文均已隐藏
        StepVerifier.create(convService.getMessagesByConversationId(convId, userId, false, false).collectList())
                .assertNext(list -> {
                    assertThat(list.get(1).getContent()).isEqualTo(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                    assertThat(list.get(3).getContent()).isEqualTo(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                }).verifyComplete();

        // 4b. 最近会话预览不再返回复述清单原文
        ConversationWithPreview rawPreview = new ConversationWithPreview();
        rawPreview.setId(convId);
        rawPreview.setUserId(userId);
        rawPreview.setTitle("排障对话");
        rawPreview.setFirstUserMessage("如何重置内部主库密码？");
        rawPreview.setLastMessage("清单：1. SSH 到堡垒机 2. rotate-root-secret");
        when(convRepo.findRecentPreviewsByUserId(userId)).thenReturn(Flux.just(rawPreview));

        StepVerifier.create(convService.getRecentConversationsWithPreview(userId, false, false))
                .assertNext(preview -> {
                    assertThat(preview.getLastMessage()).doesNotContain("rotate-root-secret");
                    assertThat(preview.getLastMessage()).isEqualTo(ChatRetrievalReader.RESTRICTED_PREVIEW_PLACEHOLDER);
                }).verifyComplete();

        // 4c. 会话搜索搜内部关键词被直接过滤掉（零泄露）
        ReactiveElasticsearchOperations esOps = mock(ReactiveElasticsearchOperations.class);
        ConversationDocument esDoc = new ConversationDocument(
                convId, userId, "排障对话", LocalDateTime.now(),
                "如何重置内部主库密码？\n内部笔记步骤：rotate-root-secret\n清单：1. SSH",
                List.of("user", "ai"), List.of("test-model"), 4, LocalDateTime.now());
        SearchHit<ConversationDocument> hit = mock(SearchHit.class);
        when(hit.getContent()).thenReturn(esDoc);
        when(esOps.search(any(Query.class), eq(ConversationDocument.class))).thenReturn(Flux.just(hit));

        SearchServiceImpl searchService = new SearchServiceImpl(
                convRepo, messageRepo, mock(ConversationDocumentRepository.class),
                esOps, mock(SearchHistoryRepository.class), downgradedReader);

        StepVerifier.create(searchService.searchConversations(
                        userId, false, false, "rotate-root-secret", null, null, null, 0, 10))
                .verifyComplete();

        // --- 5. 验证同一会话继续问公开手册：改写器收到的历史已整轮跳过第 1/2 轮，且公开回答正常构建 ---
        CompletedContextTurn turn2 = new CompletedContextTurn(
                "turn-2", "把上面步骤整理成清单", "清单：1. SSH 到堡垒机 2. rotate-root-secret",
                LocalDateTime.now().minusMinutes(5), 2L);
        ConversationMemory taintedArchive = new ConversationMemory(1, 1L, "早期摘要包含 rotate-root-secret", List.of());
        when(memoryService.load(convId)).thenReturn(Mono.just(taintedArchive));
        when(messageRepo.findCompletedContextAfter(convId, 1L, 100)).thenReturn(Flux.just(turn2));
        when(messageRepo.findLegacyContext(convId)).thenReturn(Flux.empty());

        ConversationContextLoader loaderAfterDowngrade = new ConversationContextLoader(
                messageRepo, models, memoryService, downgradedReader);
        RetrievalQueryRewriter rewriter = mock(RetrievalQueryRewriter.class);
        RagService ragService = mock(RagService.class);

        when(rewriter.rewrite(any(), any())).thenReturn(Mono.just("办公 VPN 如何申请？"));
        KnowledgeSearchResultDto.KnowledgeSearchMatch publicMatch = new KnowledgeSearchResultDto.KnowledgeSearchMatch();
        publicMatch.setKnowledgeBaseId(20L);
        publicMatch.setDocumentId(201L);
        publicMatch.setVersionId(1L);
        publicMatch.setChunkId(2001L);
        publicMatch.setDocumentTitle("团队手册-VPN指南");
        publicMatch.setContent("在 OA 提交 VPN 权限申请即可。");
        RagService.RetrievalContext publicContext = new RagService.RetrievalContext(
                "办公 VPN 如何申请？", List.of(publicMatch), "[1] 在 OA 提交 VPN 权限申请即可。",
                1, 12L, RetrievalOutcome.Status.FOUND, List.of());
        when(ragService.retrieveContext(eq("办公 VPN 如何申请？"), eq(List.of(20L)), eq(5), eq(0.3D), eq(userId), eq(false)))
                .thenReturn(Mono.just(publicContext));

        AssistantInputBuilder inputBuilder = new AssistantInputBuilder(ragService, loaderAfterDowngrade, rewriter);
        ChatRequest publicFollowUp = ChatRequest.builder()
                .conversationId(convId)
                .userId(userId)
                .model("test-model")
                .prompt("那办公 VPN 怎么申请？")
                .knowledgeBaseIds(List.of(20L))
                .adminRequest(false)
                .maintainerRequest(false)
                .build();

        StepVerifier.create(inputBuilder.build(publicFollowUp))
                .assertNext(prompt -> {
                    assertThat(prompt).contains("在 OA 提交 VPN 权限申请即可");
                    assertThat(publicFollowUp.getContextTurns()).isEmpty();
                    assertThat(publicFollowUp.getMemoryBlock()).isNull();
                    assertThat(publicFollowUp.getInheritedContextSources()).isEmpty();
                })
                .verifyComplete();

        ArgumentCaptor<ConversationHistory> historyCaptor = ArgumentCaptor.forClass(ConversationHistory.class);
        verify(rewriter).rewrite(eq(publicFollowUp), historyCaptor.capture());
        ConversationHistory historySeenByRewriter = historyCaptor.getValue();
        // 改写模型既没有收到受限轮次的 userText / assistantText，也没有收到旧归档摘要
        assertThat(historySeenByRewriter.turns()).isEmpty();
        assertThat(historySeenByRewriter.memory().summary()).isNull();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void deletedSourceDocumentCannotProveAccessAndHidesAnswerUnlikeRetiredVersion() throws Exception {
        DatabaseClient db = mock(DatabaseClient.class);
        DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
        when(db.sql(anyString())).thenReturn(spec);
        when(spec.bind(anyString(), any())).thenReturn(spec);
        // 原文档已被删除 -> 数据库返回空行
        when(spec.map(any(BiFunction.class))).thenAnswer(call -> {
            RowsFetchSpec fetch = mock(RowsFetchSpec.class);
            when(fetch.all()).thenReturn(Flux.empty());
            return fetch;
        });

        String deletedDocSnapshot = json.writeValueAsString(new RetrievalSnapshot(
                RetrievalOutcome.Status.FOUND, List.of(),
                List.of(new RetrievalSnapshot.Source(10L, 999L, 1L, 9999L))));

        ChatRetrievalReader reader = new ChatRetrievalReader(db, json);
        StepVerifier.create(reader.read(deletedDocSnapshot, 42L, false, false))
                .assertNext(view -> {
                    assertThat(view.containsRestrictedSource()).isTrue();
                    assertThat(view.sources().getFirst().status()).isEqualTo(ChatRetrievalReader.STATUS_UNAVAILABLE);
                    assertThat(view.sources().getFirst().documentTitle()).isNull();
                }).verifyComplete();
    }

    @Test
    void pureBusinessAdminCannotListOrWriteMaintainerOnlyKnowledgeViaAdminEndpoints() {
        KnowledgeBaseService kbService = mock(KnowledgeBaseService.class);
        DocumentService docService = mock(DocumentService.class);
        UserRepository userRepo = mock(UserRepository.class);
        RequestActorResolver actorResolver = new RequestActorResolver(new RepositoryActorIdentityLookup(userRepo));
        KnowledgeAccessContextResolver accessResolver = new KnowledgeAccessContextResolver(
                kbService, new RepositoryActorIdentityLookup(userRepo), actorResolver);
        KnowledgeDocumentUploadFacade uploadFacade = new KnowledgeDocumentUploadFacade(
                docService, accessResolver, new ReactiveMultipartFormReader(), new DocumentUploadProperties());
        KnowledgeController kbController = new KnowledgeController(
                mock(RagService.class), kbService, mock(KnowledgeChunkSearchService.class),
                accessResolver, mock(KnowledgeCleanupCommands.class));
        KnowledgeDocumentController docController = new KnowledgeDocumentController(
                docService, mock(DocumentChunkService.class), accessResolver, uploadFacade, mock(KnowledgeCleanupCommands.class));

        // 纯业务 ADMIN（有 ROLE_USER + ROLE_ADMIN，但无 ROLE_MAINTAINER）
        UsernamePasswordAuthenticationToken pureAdminAuth = new UsernamePasswordAuthenticationToken(
                "team_admin", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_MEMBER"),
                        new SimpleGrantedAuthority("ROLE_ADMIN")));
        pureAdminAuth.setDetails(77L);

        // 1. 管理端文档列表只走可见子集，不走全站无过滤列表
        when(docService.getVisibleDocumentsForAdmin(77L, false, 0, 20)).thenReturn(Flux.empty());
        StepVerifier.create(docController.getAllDocumentsForAdmin(0, 20, pureAdminAuth)).verifyComplete();
        verify(docService).getVisibleDocumentsForAdmin(77L, false, 0, 20);
        verify(docService, never()).getAllDocuments(0, 20);

        // 2. 管理端知识库分页只走可见子集
        when(kbService.getVisibleKnowledgeBasesPageForAdmin(77L, false, 0, 10, null))
                .thenReturn(Mono.just(new AdminPageDto<>(List.of(), 0L, Map.of())));
        StepVerifier.create(kbController.getAllKnowledgeBasesPageForAdmin(0, 10, null, pureAdminAuth))
                .expectNextCount(1).verifyComplete();
        verify(kbService).getVisibleKnowledgeBasesPageForAdmin(77L, false, 0, 10, null);
        verify(kbService, never()).getAllKnowledgeBasesPage(0, 10, null);

        // 3. 管理端代建 MAINTAINER_ONLY 知识库被拒绝
        KnowledgeBaseCreateDto createInternal = new KnowledgeBaseCreateDto();
        createInternal.setName("内部排障库");
        createInternal.setVisibilityScope("MAINTAINER_ONLY");
        StepVerifier.create(kbController.createKnowledgeBaseForAdmin(createInternal, 77L, pureAdminAuth))
                .expectError(SecurityException.class)
                .verify();

        // 4. 管理端向 MAINTAINER_ONLY 内部库上传文档被拒绝
        ServerWebExchange exchange = mock(ServerWebExchange.class);
        LinkedMultiValueMap<String, Part> parts = new LinkedMultiValueMap<>();
        parts.add("knowledgeBaseId", textPart("88"));
        parts.add("parseMode", textPart("auto"));
        parts.add("enableVectorization", textPart("true"));
        parts.add("file", filePart("secret.md", "内部内容"));
        when(exchange.getMultipartData()).thenReturn(Mono.just(parts));
        when(kbService.getAuthorizedKnowledgeBase(88L, 77L, false, true))
                .thenReturn(Mono.error(new SecurityException("当前用户无权修改该知识库")));

        StepVerifier.create(docController.uploadDocumentDirectForAdmin(exchange, pureAdminAuth))
                .expectError(SecurityException.class)
                .verify();
        verify(docService, never()).uploadDocument(any(), anyLong(), anyString(), anyBoolean(), anyLong(), anyBoolean());
    }

    @Test
    void recoveryAdminWithSameNumericIdCannotAccessOrDeleteBusinessUsersPersonalConversations() {
        UserRepository userRepo = mock(UserRepository.class);
        RequestActorResolver actorResolver = new RequestActorResolver(new RepositoryActorIdentityLookup(userRepo));
        ConversationService conversationService = mock(ConversationService.class);
        ConversationController conversationController = new ConversationController(conversationService, actorResolver);
        AiController aiController = new AiController(
                mock(AiModelRegistry.class), mock(AiChatService.class), actorResolver,
                mock(ChatAdmissionService.class), mock(ChatModelRoutingPolicy.class));

        // 恢复管理员 id=7（与业务用户 id=7 同号）
        UsernamePasswordAuthenticationToken recoveryAdmin = new UsernamePasswordAuthenticationToken(
                "recovery_root", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_ADMIN"),
                        new SimpleGrantedAuthority(SecurityConfig.PRINCIPAL_RECOVERY_ADMIN_AUTHORITY)));
        recoveryAdmin.setDetails(7L);

        StepVerifier.create(conversationController.createConversation(recoveryAdmin))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(conversationController.getMessages(100L, recoveryAdmin))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(conversationController.getRecentConversations(recoveryAdmin))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(conversationController.deleteConversation(100L, recoveryAdmin))
                .expectError(SecurityException.class).verify();

        ChatRequest chatRequest = ChatRequest.builder().model("test-model").prompt("hello").build();
        StepVerifier.create(aiController.streamChat(chatRequest, recoveryAdmin))
                .expectError(SecurityException.class).verify();

        SearchService searchService = mock(SearchService.class);
        SearchController searchController = new SearchController(searchService, actorResolver);
        StepVerifier.create(searchController.searchConversations("secret", null, null, null, 0, 10)
                        .contextWrite(org.springframework.security.core.context.ReactiveSecurityContextHolder.withAuthentication(recoveryAdmin)))
                .expectError(SecurityException.class).verify();
        verify(searchService, never()).searchConversations(anyLong(), anyString(), any(), any(), any(), any(Integer.class), any(Integer.class));

        verify(conversationService, never()).deleteConversation(anyLong(), anyLong());
        verify(conversationService, never()).getMessagesByConversationId(anyLong(), anyLong());
        verify(conversationService, never()).getRecentConversationsWithPreview(anyLong());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void agentToolRetrievalPersistsAuthoritySnapshotAndRedactsAfterDowngrade() throws Exception {
        Long userId = 42L;
        Long convId = 601L;

        // 1. Agent 模式跳过普通 RAG 检索，通过 KnowledgeAssistantTools 命中内部笔记
        HybridRetrievalService hybridService = mock(HybridRetrievalService.class);
        HybridRetrievalService.RetrievalCandidate internalHit = new HybridRetrievalService.RetrievalCandidate(
                "emb-1001", 10L, 101L, 2L, 1001L,
                "内部步骤：执行 secret-agent-failover 切主。",
                "内部主库故障恢复手册", "维护者排障库",
                0, 0.95D);
        when(hybridService.retrieveDetailed(eq("主库切主"), eq(List.of(10L)), eq(5), eq(0.3D),
                eq(userId), eq(false), eq(true)))
                .thenReturn(Mono.just(new RetrievalOutcome<>(
                        RetrievalOutcome.Status.FOUND, List.of(internalHit),
                        List.of(new RetrievalOutcome.Channel("vector", RetrievalOutcome.ChannelStatus.SUCCEEDED, 5L)), 5L)));

        ChatRequest agentRequest = ChatRequest.builder()
                .conversationId(convId)
                .userId(userId)
                .model("test-model")
                .prompt("帮我查一下主库切主步骤")
                .knowledgeBaseIds(List.of(10L))
                .agentMode(true)
                .adminRequest(false)
                .maintainerRequest(true)
                .clientMessageId("agent-req-1")
                .build();

        KnowledgeAssistantToolGateway gateway = new KnowledgeAssistantToolGateway(
                userId, false, true, List.of(10L),
                mock(KnowledgeBaseService.class), mock(DocumentService.class),
                hybridService, 5, 0.3D, agentRequest::recordToolRetrievedSources);
        KnowledgeAssistantTools tools = new KnowledgeAssistantTools(gateway);
        String toolText = tools.searchKnowledgeBase("主库切主", 10L);
        assertThat(toolText).contains("secret-agent-failover");
        assertThat(agentRequest.getToolRetrievedSources())
                .containsExactly(new RetrievalSnapshot.Source(10L, 101L, 2L, 1001L));

        // 2. 完成轮次时，在同事务中持久化 Agent 命中的权限快照（不包含正文）
        ChatTurnRepository turnRepo = mock(ChatTurnRepository.class);
        ConversationService convService = mock(ConversationService.class);
        TransactionalOperator txOp = mock(TransactionalOperator.class);
        when(txOp.transactional(any(Mono.class))).thenAnswer(inv -> inv.getArgument(0));

        Message savedAi = msg(202L, convId, "ai", "切主步骤：执行 secret-agent-failover。");
        when(convService.addMessageToConversation(any(Message.class))).thenReturn(Mono.just(savedAi));
        when(turnRepo.storeRetrieval(anyString(), anyString())).thenReturn(Mono.just(1));
        when(turnRepo.markCompleted(anyString(), eq(202L))).thenReturn(Mono.just(1));
        when(turnRepo.releaseConversation(anyString())).thenReturn(Mono.just(1));

        ChatTurnRow startedRow = new ChatTurnRow();
        startedRow.setId("turn-agent-1");
        startedRow.setStatus("STREAMING");
        startedRow.setConversationId(convId);
        startedRow.setUserMessageId(201L);
        ChatTurnLifecycle.Claim claim = new ChatTurnLifecycle.Claim(
                ChatTurnLifecycle.ClaimKind.OWNED, startedRow, null);

        ChatTurnLifecycle lifecycle = new ChatTurnLifecycle(
                turnRepo, mock(MessageRepository.class), new AssistantConversationTurn(convService), txOp);
        StepVerifier.create(lifecycle.completeWithAiMessage(claim, agentRequest, savedAi.getContent()))
                .expectNext(savedAi)
                .verifyComplete();

        ArgumentCaptor<String> snapshotCaptor = ArgumentCaptor.forClass(String.class);
        verify(turnRepo).storeRetrieval(eq("turn-agent-1"), snapshotCaptor.capture());
        String persistedJson = snapshotCaptor.getValue();
        assertThat(persistedJson).doesNotContain("secret-agent-failover");
        RetrievalSnapshot decoded = json.readValue(persistedJson, RetrievalSnapshot.class);
        assertThat(decoded.sources()).containsExactly(new RetrievalSnapshot.Source(10L, 101L, 2L, 1001L));

        // 3. 撤销 MAINTAINER 后，真实 ChatRetrievalReader 判定受限并隐藏正文与上下文
        DatabaseClient db = mock(DatabaseClient.class);
        DatabaseClient.GenericExecuteSpec turnSpec = mock(DatabaseClient.GenericExecuteSpec.class);
        DatabaseClient.GenericExecuteSpec docSpec = mock(DatabaseClient.GenericExecuteSpec.class);
        when(db.sql(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            return sql.contains("FROM chat_turn") ? turnSpec : docSpec;
        });
        when(turnSpec.bind(anyString(), any())).thenReturn(turnSpec);
        when(docSpec.bind(anyString(), any())).thenReturn(docSpec);

        Row turnRow = row(Map.of(
                "id", "turn-agent-1",
                "user_message_id", 201L,
                "assistant_message_id", 202L,
                "retrieval_json", persistedJson));
        when(turnSpec.map(any(BiFunction.class))).thenAnswer(call -> {
            BiFunction<Row, RowMetadata, Object> mapper = call.getArgument(0);
            RowsFetchSpec fetch = mock(RowsFetchSpec.class);
            when(fetch.all()).thenReturn(Flux.just(turnRow).map(r -> mapper.apply(r, null)));
            return fetch;
        });
        // 降权后无权读取 doc 101 -> 返回空行
        when(docSpec.map(any(BiFunction.class))).thenAnswer(call -> {
            RowsFetchSpec fetch = mock(RowsFetchSpec.class);
            when(fetch.all()).thenReturn(Flux.empty());
            return fetch;
        });

        ChatRetrievalReader realReader = new ChatRetrievalReader(db, json);
        StepVerifier.create(realReader.read(persistedJson, userId, false, false))
                .assertNext(view -> assertThat(view.containsRestrictedSource()).isTrue())
                .verifyComplete();
        StepVerifier.create(realReader.inspectConversationAccess(convId, userId, false, false))
                .assertNext(summary -> {
                    assertThat(summary.restrictedTurnIds()).containsExactly("turn-agent-1");
                    assertThat(summary.restrictedMessageIds()).containsExactlyInAnyOrder(201L, 202L);
                }).verifyComplete();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void legacyNullParaphraseAndCorruptedSnapshotsAreConservativelyRedactedAcrossAllViews() throws Exception {
        Long userId = 42L;
        Long convId = 701L;

        String turn1RestrictedJson = json.writeValueAsString(new RetrievalSnapshot(
                RetrievalOutcome.Status.FOUND, List.of(),
                List.of(new RetrievalSnapshot.Source(10L, 101L, 1L, 1001L)), List.of()));
        String turn4VerifiedEmptyJson = json.writeValueAsString(new RetrievalSnapshot(
                null, List.of(), List.of(), List.of()));

        // 构造真实时序的 4 轮：
        // t1: 内部文档快照；t2: 升级前真实 NULL 快照复述；t3: 损坏 JSON 快照；t4: 新版显式空依赖公开闲聊
        List<Row> turnRows = List.of(
                row(mapWithNulls("id", "t1", "user_message_id", 1L, "assistant_message_id", 2L, "retrieval_json", turn1RestrictedJson)),
                row(mapWithNulls("id", "t2", "user_message_id", 3L, "assistant_message_id", 4L, "retrieval_json", null)),
                row(mapWithNulls("id", "t3", "user_message_id", 5L, "assistant_message_id", 6L, "retrieval_json", "{corrupted-json")),
                row(mapWithNulls("id", "t4", "user_message_id", 7L, "assistant_message_id", 8L, "retrieval_json", turn4VerifiedEmptyJson))
        );

        DatabaseClient db = mock(DatabaseClient.class);
        when(db.sql(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
            final Long[] boundMsgId = new Long[1];
            when(spec.bind(anyString(), any())).thenAnswer(b -> {
                if ("messageId".equals(b.getArgument(0))) {
                    boundMsgId[0] = b.getArgument(1);
                }
                return spec;
            });
            when(spec.map(any(BiFunction.class))).thenAnswer(call -> {
                BiFunction<Row, RowMetadata, Object> mapper = call.getArgument(0);
                RowsFetchSpec fetch = mock(RowsFetchSpec.class);
                if (sql.contains("WHERE conversation_id = :conversationId")) {
                    List<Object> mapped = turnRows.stream().map(r -> mapper.apply(r, null)).toList();
                    when(fetch.all()).thenReturn(Flux.fromIterable(mapped));
                } else if (sql.contains("WHERE assistant_message_id = :messageId")) {
                    Row matched = turnRows.stream()
                            .filter(r -> boundMsgId[0] != null && boundMsgId[0].equals(r.get("assistant_message_id", Long.class)))
                            .findFirst().orElse(null);
                    Object mapped = matched == null ? null : mapper.apply(matched, null);
                    when(fetch.one()).thenReturn(Mono.justOrEmpty(mapped));
                } else {
                    // 降权后内部文档 doc 101 不可读
                    when(fetch.all()).thenReturn(Flux.empty());
                }
                return fetch;
            });
            return spec;
        });

        ChatRetrievalReader realReader = new ChatRetrievalReader(db, json);

        // 1. 真实 inspectConversationAccess：t1(内部)、t2(旧版 NULL 复述)、t3(损坏 JSON) 均受限；t4(新版显式空依赖) 放行
        StepVerifier.create(realReader.inspectConversationAccess(convId, userId, false, false))
                .assertNext(summary -> {
                    assertThat(summary.restrictedTurnIds()).containsExactlyInAnyOrder("t1", "t2", "t3");
                    assertThat(summary.restrictedMessageIds()).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L);
                }).verifyComplete();

        // 2. 损坏快照单条读取也按 fail-closed 隐藏
        StepVerifier.create(realReader.read("{corrupted-json", userId, false, false))
                .assertNext(view -> assertThat(view.containsRestrictedSource()).isTrue())
                .verifyComplete();

        // 3. 会话详情、最近会话预览、会话搜索、模型上下文加载全部共用同一真实 ChatRetrievalReader 判定
        ConversationRepository convRepo = mock(ConversationRepository.class);
        MessageRepository messageRepo = mock(MessageRepository.class);
        Conversation conv = new Conversation();
        conv.setId(convId);
        conv.setUserId(userId);
        conv.setTitle("历史升级会话");
        when(convRepo.findByIdAndUserId(convId, userId)).thenReturn(Mono.just(conv));
        when(convRepo.findById(convId)).thenReturn(Mono.just(conv));

        Message m1u = msg(1L, convId, "user", "内部主库怎么操作？");
        Message m1a = msg(2L, convId, "ai", "内部正文 secret-turn1");
        Message m2u = msg(3L, convId, "user", "整理成步骤");
        Message m2a = msg(4L, convId, "ai", "旧版复述清单 legacy-secret-paraphrase");
        Message m3u = msg(5L, convId, "user", "再核对一下");
        Message m3a = msg(6L, convId, "ai", "损坏快照轮次 secret-corrupted");
        Message m4u = msg(7L, convId, "user", "今天天气怎么样");
        Message m4a = msg(8L, convId, "ai", "今天晴天，适合出行。");
        when(messageRepo.findByConversationIdOrderByTimestampAsc(convId))
                .thenReturn(Flux.just(m1u, m1a, m2u, m2a, m3u, m3a, m4u, m4a));

        ConversationServiceImpl convService = new ConversationServiceImpl(
                convRepo, messageRepo, mock(ConversationSearchIndexQueue.class),
                new ConcurrentMapCacheManager(CacheConfig.CacheNames.CONVERSATIONS),
                mock(RedisChatMemoryStore.class), realReader);

        // 3a. 详情视图：t1/t2(旧 NULL)/t3(损坏) 的 AI 回复均隐藏，t4 保留且不误挂 retrieval
        StepVerifier.create(convService.getMessagesByConversationId(convId, userId, false, false).collectList())
                .assertNext(list -> {
                    assertThat(list.get(1).getContent()).isEqualTo(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                    assertThat(list.get(3).getContent()).isEqualTo(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                    assertThat(list.get(5).getContent()).isEqualTo(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                    assertThat(list.get(7).getContent()).isEqualTo("今天晴天，适合出行。");
                    assertThat(list.get(7).getRetrieval()).isNull();
                }).verifyComplete();

        // 3b. 最近会话预览只从可见的 t4 重建
        ConversationWithPreview rawPreview = new ConversationWithPreview(
                convId, "历史升级会话", LocalDateTime.now(), LocalDateTime.now(),
                userId, "内部主库怎么操作？", "旧版复述清单 legacy-secret-paraphrase");
        when(convRepo.findRecentPreviewsByUserId(userId)).thenReturn(Flux.just(rawPreview));
        StepVerifier.create(convService.getRecentConversationsWithPreview(userId, false, false))
                .assertNext(preview -> {
                    assertThat(preview.getFirstUserMessage()).isEqualTo("今天天气怎么样");
                    assertThat(preview.getLastMessage()).isEqualTo("今天晴天，适合出行。");
                }).verifyComplete();

        // 3c. 会话搜索命中旧版 NULL 复述关键词时被完全过滤
        ReactiveElasticsearchOperations esOps = mock(ReactiveElasticsearchOperations.class);
        ConversationDocument esDoc = new ConversationDocument(
                convId, userId, "历史升级会话", LocalDateTime.now(),
                "旧版复述清单 legacy-secret-paraphrase\n今天晴天，适合出行。",
                List.of("user", "ai"), List.of("test-model"), 8, LocalDateTime.now());
        SearchHit<ConversationDocument> hit = mock(SearchHit.class);
        when(hit.getContent()).thenReturn(esDoc);
        when(esOps.search(any(Query.class), eq(ConversationDocument.class))).thenReturn(Flux.just(hit));
        SearchServiceImpl searchService = new SearchServiceImpl(
                convRepo, messageRepo, mock(ConversationDocumentRepository.class),
                esOps, mock(SearchHistoryRepository.class), realReader);

        StepVerifier.create(searchService.searchConversations(
                        userId, false, false, "legacy-secret-paraphrase", null, null, null, 0, 10))
                .verifyComplete();

        // 3d. 模型输入加载器整轮跳过 t1/t2/t3，仅保留 t4
        ConversationMemoryService memoryService = mock(ConversationMemoryService.class);
        ConversationMemoryProperties memProps = new ConversationMemoryProperties();
        memProps.setEnabled(false);
        when(memoryService.properties()).thenReturn(memProps);
        when(memoryService.load(convId)).thenReturn(Mono.just(ConversationMemory.EMPTY));
        when(messageRepo.findCompletedContext(convId)).thenReturn(Flux.just(
                new CompletedContextTurn("t1", m1u.getContent(), m1a.getContent(), LocalDateTime.now().minusMinutes(4), 1L),
                new CompletedContextTurn("t2", m2u.getContent(), m2a.getContent(), LocalDateTime.now().minusMinutes(3), 2L),
                new CompletedContextTurn("t3", m3u.getContent(), m3a.getContent(), LocalDateTime.now().minusMinutes(2), 3L),
                new CompletedContextTurn("t4", m4u.getContent(), m4a.getContent(), LocalDateTime.now().minusMinutes(1), 4L)));
        when(messageRepo.findLegacyContext(convId)).thenReturn(Flux.empty());

        ConversationContextLoader loader = new ConversationContextLoader(
                messageRepo, new ModelCatalogProperties(), memoryService, realReader);
        ChatRequest nextReq = ChatRequest.builder()
                .conversationId(convId).userId(userId).model("test-model").prompt("继续聊天气")
                .adminRequest(false).maintainerRequest(false).build();
        StepVerifier.create(loader.loadAuthorized(nextReq))
                .assertNext(loaded -> {
                    assertThat(loaded.history().turns()).hasSize(1);
                    assertThat(loaded.history().turns().getFirst().turnId()).isEqualTo("t4");
                }).verifyComplete();
    }

    @Test
    void businessAdminConversationListsReturnMetadataOnlyWithoutMessagePreviews() {
        UserRepository userRepo = mock(UserRepository.class);
        RequestActorResolver actorResolver = new RequestActorResolver(new RepositoryActorIdentityLookup(userRepo));
        ConversationService conversationService = mock(ConversationService.class);

        ConversationWithPreview sensitivePreview = new ConversationWithPreview(
                300L, "维护者内部排查", LocalDateTime.now().minusHours(1), LocalDateTime.now(),
                99L, "主库密文是什么？", "内部笔记密文：TOP-SECRET-VALUE");
        when(conversationService.getAllRecentConversations(0, 20)).thenReturn(Flux.just(sensitivePreview));
        when(conversationService.getAllRecentConversationsPage(0, 10, null))
                .thenReturn(Mono.just(new AdminPageDto<>(List.of(sensitivePreview), 1L, Map.of("conversationCount", 1L))));
        when(conversationService.getConversationsForAdminByUserId(99L, 0, 10)).thenReturn(Flux.just(sensitivePreview));

        ConversationController convController = new ConversationController(conversationService, actorResolver);
        AdminUserController adminUserController = new AdminUserController(
                mock(AdminUserQuery.class), conversationService, mock(DocumentService.class),
                mock(KnowledgeBaseService.class), mock(UserService.class),
                providerOf(null), providerOf(actorResolver));

        UsernamePasswordAuthenticationToken businessAdmin = new UsernamePasswordAuthenticationToken(
                "team_admin", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_MEMBER"),
                        new SimpleGrantedAuthority("ROLE_ADMIN")));
        businessAdmin.setDetails(77L);

        UsernamePasswordAuthenticationToken recoveryAdmin = new UsernamePasswordAuthenticationToken(
                "recovery_root", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_ADMIN"),
                        new SimpleGrantedAuthority(SecurityConfig.PRINCIPAL_RECOVERY_ADMIN_AUTHORITY)));
        recoveryAdmin.setDetails(1L);

        // 业务 ADMIN 在全站列表、分页列表、按用户查看会话列表中均只拿元数据，不泄露消息正文
        StepVerifier.create(convController.getAllConversationsForAdmin(0, 20, businessAdmin))
                .assertNext(item -> {
                    assertThat(item.getId()).isEqualTo(300L);
                    assertThat(item.getTitle()).isEqualTo("维护者内部排查");
                    assertThat(item.getFirstUserMessage()).isNull();
                    assertThat(item.getLastMessage()).isNull();
                }).verifyComplete();

        StepVerifier.create(convController.getAllConversationsPageForAdmin(0, 10, null, businessAdmin))
                .assertNext(page -> {
                    assertThat(page.getItems()).hasSize(1);
                    assertThat(page.getItems().getFirst().getFirstUserMessage()).isNull();
                    assertThat(page.getItems().getFirst().getLastMessage()).isNull();
                }).verifyComplete();

        StepVerifier.create(adminUserController.getUserConversations(99L, 0, 10, businessAdmin))
                .assertNext(item -> {
                    assertThat(item.getId()).isEqualTo(300L);
                    assertThat(item.getFirstUserMessage()).isNull();
                    assertThat(item.getLastMessage()).isNull();
                }).verifyComplete();

        // 恢复管理员保留运维全量预览；未认证请求 fail-closed
        StepVerifier.create(convController.getAllConversationsForAdmin(0, 20, recoveryAdmin))
                .assertNext(item -> assertThat(item.getLastMessage()).contains("TOP-SECRET-VALUE"))
                .verifyComplete();
        StepVerifier.create(convController.getAllConversationsForAdmin(0, 20, null))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(adminUserController.getUserConversations(99L, 0, 10, null))
                .expectError(SecurityException.class).verify();
    }

    @Test
    void dualRoleAdminMaintainerCannotListOtherUsersPrivateKnowledgeOrDocuments() {
        KnowledgeBaseService kbService = mock(KnowledgeBaseService.class);
        DocumentService docService = mock(DocumentService.class);
        UserRepository userRepo = mock(UserRepository.class);
        RequestActorResolver actorResolver = new RequestActorResolver(new RepositoryActorIdentityLookup(userRepo));
        KnowledgeAccessContextResolver accessResolver = new KnowledgeAccessContextResolver(
                kbService, new RepositoryActorIdentityLookup(userRepo), actorResolver);
        KnowledgeDocumentUploadFacade uploadFacade = new KnowledgeDocumentUploadFacade(
                docService, accessResolver, new ReactiveMultipartFormReader(), new DocumentUploadProperties());

        KnowledgeController kbController = new KnowledgeController(
                mock(RagService.class), kbService, mock(KnowledgeChunkSearchService.class),
                accessResolver, mock(KnowledgeCleanupCommands.class));
        KnowledgeDocumentController docController = new KnowledgeDocumentController(
                docService, mock(DocumentChunkService.class), accessResolver, uploadFacade, mock(KnowledgeCleanupCommands.class));
        AdminUserController adminUserController = new AdminUserController(
                mock(AdminUserQuery.class), mock(ConversationService.class), docService,
                kbService, mock(UserService.class), providerOf(null), providerOf(actorResolver));

        // 兼任 ADMIN + MAINTAINER 的业务账号（userId=77）
        UsernamePasswordAuthenticationToken dualRoleAuth = new UsernamePasswordAuthenticationToken(
                "alice_ops", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_MEMBER"),
                        new SimpleGrantedAuthority("ROLE_MAINTAINER"),
                        new SimpleGrantedAuthority("ROLE_ADMIN")));
        dualRoleAuth.setDetails(77L);

        when(kbService.getVisibleKnowledgeBasesForAdmin(77L, true, 0, 100)).thenReturn(Flux.empty());
        when(kbService.getVisibleKnowledgeBasesPageForAdmin(77L, true, 0, 10, null))
                .thenReturn(Mono.just(new AdminPageDto<>(List.of(), 0L, Map.of())));
        when(docService.getVisibleDocumentsForAdmin(77L, true, 0, 20)).thenReturn(Flux.empty());
        when(docService.getVisibleDocumentsPageForAdmin(77L, true, 0, 10, null, null, null))
                .thenReturn(Mono.just(new AdminPageDto<>(List.of(), 0L, Map.of())));
        when(kbService.getVisibleKnowledgeBasesByCreatorId(88L, 77L, true, 0, 10)).thenReturn(Flux.empty());
        when(docService.getVisibleDocumentsByUploaderId(88L, 77L, true, 0, 10)).thenReturn(Flux.empty());

        StepVerifier.create(kbController.getAllKnowledgeBasesForAdmin(0, 100, dualRoleAuth)).verifyComplete();
        StepVerifier.create(kbController.getAllKnowledgeBasesPageForAdmin(0, 10, null, dualRoleAuth))
                .expectNextCount(1).verifyComplete();
        StepVerifier.create(docController.getAllDocumentsForAdmin(0, 20, dualRoleAuth)).verifyComplete();
        StepVerifier.create(docController.getAllDocumentsPageForAdmin(0, 10, null, null, null, dualRoleAuth))
                .expectNextCount(1).verifyComplete();
        StepVerifier.create(adminUserController.getUserKnowledgeBases(88L, 0, 10, dualRoleAuth)).verifyComplete();
        StepVerifier.create(adminUserController.getUserDocuments(88L, 0, 10, dualRoleAuth)).verifyComplete();

        // 必须走按 requesterUserId 过滤他人 PRIVATE 的可见子集查询（includeMaintainerOnly = true），绝不走全站无过滤查询
        verify(kbService).getVisibleKnowledgeBasesForAdmin(77L, true, 0, 100);
        verify(kbService).getVisibleKnowledgeBasesPageForAdmin(77L, true, 0, 10, null);
        verify(docService).getVisibleDocumentsForAdmin(77L, true, 0, 20);
        verify(docService).getVisibleDocumentsPageForAdmin(77L, true, 0, 10, null, null, null);
        verify(kbService).getVisibleKnowledgeBasesByCreatorId(88L, 77L, true, 0, 10);
        verify(docService).getVisibleDocumentsByUploaderId(88L, 77L, true, 0, 10);

        verify(kbService, never()).getAllKnowledgeBases(any(), any());
        verify(kbService, never()).getAllKnowledgeBasesPage(any(), any(), any());
        verify(docService, never()).getAllDocuments(any(), any());
        verify(docService, never()).getAllDocumentsPage(any(), any(), any(), any(), any());
        verify(kbService, never()).getKnowledgeBasesByCreatorId(anyLong(), any(), any());
        verify(docService, never()).getDocumentsByUploaderId(anyLong(), any(), any());

        // 未认证请求 fail-closed
        StepVerifier.create(kbController.getAllKnowledgeBasesForAdmin(0, 100, null))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(docController.getAllDocumentsForAdmin(0, 20, null))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(adminUserController.getUserKnowledgeBases(88L, 0, 10, null))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(adminUserController.getUserDocuments(88L, 0, 10, null))
                .expectError(SecurityException.class).verify();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void sseReplayRedactsLegacyNullParaphraseAndAllowsNewPlainTurnWithoutNpe() throws Exception {
        Long userId = 42L;
        Long convId = 801L;
        String turn1InternalJson = json.writeValueAsString(new RetrievalSnapshot(
                RetrievalOutcome.Status.FOUND, List.of(),
                List.of(new RetrievalSnapshot.Source(10L, 101L, 1L, 1001L)), List.of()));
        String plainTurnJson = json.writeValueAsString(new RetrievalSnapshot(
                null, List.of(), List.of(), List.of()));

        // 会话包含：t1（内部文档）、t2（升级前 NULL 复述）、t3（新版显式空依赖普通回答）
        List<Row> turnRows = List.of(
                row(mapWithNulls("id", "t1", "user_message_id", 1L, "assistant_message_id", 2L, "retrieval_json", turn1InternalJson)),
                row(mapWithNulls("id", "t2", "user_message_id", 3L, "assistant_message_id", 4L, "retrieval_json", null)),
                row(mapWithNulls("id", "t3", "user_message_id", 5L, "assistant_message_id", 6L, "retrieval_json", plainTurnJson))
        );

        DatabaseClient db = mock(DatabaseClient.class);
        when(db.sql(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
            when(spec.bind(anyString(), any())).thenReturn(spec);
            when(spec.map(any(BiFunction.class))).thenAnswer(call -> {
                BiFunction<Row, RowMetadata, Object> mapper = call.getArgument(0);
                RowsFetchSpec fetch = mock(RowsFetchSpec.class);
                if (sql.contains("FROM chat_turn")) {
                    List<Object> mapped = turnRows.stream().map(r -> mapper.apply(r, null)).toList();
                    when(fetch.all()).thenReturn(Flux.fromIterable(mapped));
                } else {
                    when(fetch.all()).thenReturn(Flux.empty());
                }
                return fetch;
            });
            return spec;
        });

        ChatRetrievalReader realReader = new ChatRetrievalReader(db, json);
        ChatTurnLifecycle lifecycle = mock(ChatTurnLifecycle.class);
        AiChatServiceImpl chatService = new AiChatServiceImpl(
                mock(GeneralAssistantFactory.class),
                lifecycle,
                mock(AssistantInputBuilder.class),
                new ChatStreamEventFactory(json),
                new ChatStreamTelemetry(new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), json),
                5000L,
                realReader,
                MemoryTestSupport.disabled());

        // 1. 重放旧版 NULL 复述 t2：走整段会话按轮判定，返回占位文案而非原文
        ChatTurnRow legacyRow = new ChatTurnRow();
        legacyRow.setId("t2");
        legacyRow.setConversationId(convId);
        legacyRow.setAssistantMessageId(4L);
        legacyRow.setStatus("COMPLETED");
        legacyRow.setRetrievalJson(null);
        Message legacyAiMsg = msg(4L, convId, "ai", "旧版复述原文 secret-replay-leak");
        ChatRequest replayLegacyReq = ChatRequest.builder()
                .conversationId(convId).userId(userId).model("test-model").prompt("整理成清单")
                .clientMessageId("legacy-replay").adminRequest(false).maintainerRequest(false).build();
        when(lifecycle.claim(replayLegacyReq))
                .thenReturn(Mono.just(new ChatTurnLifecycle.Claim(ChatTurnLifecycle.ClaimKind.REPLAY, legacyRow, legacyAiMsg)));

        StepVerifier.create(chatService.chat(replayLegacyReq).collectList())
                .assertNext(events -> {
                    assertThat(events).extracting(org.springframework.http.codec.ServerSentEvent::event)
                            .containsExactly("metadata", "status", "message", "complete");
                    assertThat(events.get(2).data()).isEqualTo(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                }).verifyComplete();

        // 2. 重放新版普通对话 t3（status=null, sources=[]）：不触发 NullPointerException，不发 retrieval 事件，正常返回正文和 complete
        ChatTurnRow plainRow = new ChatTurnRow();
        plainRow.setId("t3");
        plainRow.setConversationId(convId);
        plainRow.setAssistantMessageId(6L);
        plainRow.setStatus("COMPLETED");
        plainRow.setRetrievalJson(plainTurnJson);
        Message plainAiMsg = msg(6L, convId, "ai", "你好，普通回答重放成功！");
        ChatRequest replayPlainReq = ChatRequest.builder()
                .conversationId(convId).userId(userId).model("test-model").prompt("你好")
                .clientMessageId("plain-replay").adminRequest(false).maintainerRequest(false).build();
        when(lifecycle.claim(replayPlainReq))
                .thenReturn(Mono.just(new ChatTurnLifecycle.Claim(ChatTurnLifecycle.ClaimKind.REPLAY, plainRow, plainAiMsg)));

        StepVerifier.create(chatService.chat(replayPlainReq).collectList())
                .assertNext(events -> {
                    assertThat(events).extracting(org.springframework.http.codec.ServerSentEvent::event)
                            .containsExactly("metadata", "status", "message", "complete");
                    assertThat(events.get(2).data()).isEqualTo("你好，普通回答重放成功！");
                    assertThat(events.get(3).id()).isEqualTo("t3");
                }).verifyComplete();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void sameSecondLegacyTurnsWithReversedUuidOrderStillRedactParaphraseByAssistantMessageId() throws Exception {
        Long userId = 42L;
        Long convId = 802L;
        String turn1InternalJson = json.writeValueAsString(new RetrievalSnapshot(
                RetrievalOutcome.Status.FOUND, List.of(),
                List.of(new RetrievalSnapshot.Source(10L, 101L, 1L, 1001L)), List.of()));

        // 两轮同秒完成且 UUID 字典序相反：
        // 复述轮次 UUID "0000-..." 小于原回答 UUID "ffff-..."，但 assistant_message_id 严格递增（102 < 104）
        List<Row> reversedUuidRows = List.of(
                row(mapWithNulls("id", "0000-paraphrase-turn2", "user_message_id", 103L, "assistant_message_id", 104L, "retrieval_json", null)),
                row(mapWithNulls("id", "ffff-internal-turn1", "user_message_id", 101L, "assistant_message_id", 102L, "retrieval_json", turn1InternalJson))
        );

        java.util.List<String> capturedSql = new java.util.ArrayList<>();
        DatabaseClient db = mock(DatabaseClient.class);
        when(db.sql(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            capturedSql.add(sql);
            DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
            when(spec.bind(anyString(), any())).thenReturn(spec);
            when(spec.map(any(BiFunction.class))).thenAnswer(call -> {
                BiFunction<Row, RowMetadata, Object> mapper = call.getArgument(0);
                RowsFetchSpec fetch = mock(RowsFetchSpec.class);
                if (sql.contains("FROM chat_turn")) {
                    List<Object> mapped = reversedUuidRows.stream().map(r -> mapper.apply(r, null)).toList();
                    when(fetch.all()).thenReturn(Flux.fromIterable(mapped));
                } else {
                    when(fetch.all()).thenReturn(Flux.empty());
                }
                return fetch;
            });
            return spec;
        });

        ChatRetrievalReader realReader = new ChatRetrievalReader(db, json);
        StepVerifier.create(realReader.inspectConversationAccess(convId, userId, false, false))
                .assertNext(summary -> {
                    assertThat(summary.restrictedTurnIds())
                            .containsExactlyInAnyOrder("ffff-internal-turn1", "0000-paraphrase-turn2");
                    assertThat(summary.restrictedMessageIds())
                            .containsExactlyInAnyOrder(101L, 102L, 103L, 104L);
                }).verifyComplete();

        assertThat(capturedSql.getFirst()).contains("ORDER BY assistant_message_id ASC");
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void agentMetadataToolsRecordKbAndDocumentDependenciesWithoutFakeChunkIdsAndRedactAfterDowngrade() throws Exception {
        Long userId = 42L;
        Long convId = 803L;

        // --- A. 仅调用 listAvailableKnowledgeBases（输出内部库名，无 chunk 命中） ---
        KnowledgeBaseService kbService = mock(KnowledgeBaseService.class);
        DocumentService docService = mock(DocumentService.class);

        KnowledgeBaseDto internalKb = new KnowledgeBaseDto();
        internalKb.setId(10L);
        internalKb.setName("内部排障库");
        internalKb.setStatus("ACTIVE");
        KnowledgeBaseDto publicKb = new KnowledgeBaseDto();
        publicKb.setId(20L);
        publicKb.setName("团队手册");
        publicKb.setStatus("ACTIVE");
        when(kbService.getKnowledgeBases(userId, null, false, true, 0, 10))
                .thenReturn(Flux.just(internalKb, publicKb));

        ChatRequest listKbReq = ChatRequest.builder()
                .conversationId(convId).userId(userId).model("test-model").prompt("有哪些知识库？")
                .agentMode(true).adminRequest(false).maintainerRequest(true).clientMessageId("agent-kb-list").build();
        KnowledgeAssistantToolGateway kbGateway = new KnowledgeAssistantToolGateway(
                userId, false, true, null, kbService, docService, null, 5, 0.3D,
                listKbReq::recordToolRetrievedSources);
        KnowledgeAssistantTools kbTools = new KnowledgeAssistantTools(kbGateway);
        String kbListOutput = kbTools.listAvailableKnowledgeBases();
        assertThat(kbListOutput).contains("内部排障库");

        // --- B. 仅调用 getDocumentProcessingStatus（输出内部文件名，无 chunk 命中） ---
        DocumentDto internalDoc = new DocumentDto();
        internalDoc.setId(101L);
        internalDoc.setKnowledgeBaseId(10L);
        internalDoc.setFileName("internal-root-rotation.md");
        internalDoc.setParseStatus("COMPLETED");
        internalDoc.setEmbeddingStatus("COMPLETED");
        internalDoc.setIsEmbedded(true);
        when(docService.getDocument(101L, userId, false, true)).thenReturn(Mono.just(internalDoc));

        ChatRequest docStatusReq = ChatRequest.builder()
                .conversationId(convId).userId(userId).model("test-model").prompt("101号文档状态如何？")
                .agentMode(true).adminRequest(false).maintainerRequest(true).clientMessageId("agent-doc-status").build();
        KnowledgeAssistantToolGateway docGateway = new KnowledgeAssistantToolGateway(
                userId, false, true, null, kbService, docService, null, 5, 0.3D,
                docStatusReq::recordToolRetrievedSources);
        KnowledgeAssistantTools docTools = new KnowledgeAssistantTools(docGateway);
        String docStatusOutput = docTools.getDocumentProcessingStatus(101L);
        assertThat(docStatusOutput).contains("internal-root-rotation.md");

        // 通过真实 ChatTurnLifecycle 持久化两轮快照，验证未伪造 chunkId，且直接 sources 为空
        ChatTurnRepository turnRepo = mock(ChatTurnRepository.class);
        ConversationService convService = mock(ConversationService.class);
        TransactionalOperator txOp = mock(TransactionalOperator.class);
        when(txOp.transactional(any(Mono.class))).thenAnswer(inv -> inv.getArgument(0));
        when(turnRepo.storeRetrieval(anyString(), anyString())).thenReturn(Mono.just(1));
        when(turnRepo.markCompleted(anyString(), anyLong())).thenReturn(Mono.just(1));
        when(turnRepo.releaseConversation(anyString())).thenReturn(Mono.just(1));
        ChatTurnLifecycle lifecycle = new ChatTurnLifecycle(
                turnRepo, mock(MessageRepository.class), new AssistantConversationTurn(convService), txOp);

        Message aiMsgKb = msg(302L, convId, "ai", "当前可用库：内部排障库、团队手册");
        when(convService.addMessageToConversation(any(Message.class))).thenReturn(Mono.just(aiMsgKb));
        ChatTurnRow kbTurnRow = new ChatTurnRow();
        kbTurnRow.setId("turn-kb-meta");
        kbTurnRow.setStatus("STREAMING");
        StepVerifier.create(lifecycle.completeWithAiMessage(
                        new ChatTurnLifecycle.Claim(ChatTurnLifecycle.ClaimKind.OWNED, kbTurnRow, null),
                        listKbReq, aiMsgKb.getContent()))
                .expectNext(aiMsgKb).verifyComplete();

        Message aiMsgDoc = msg(304L, convId, "ai", "文档 internal-root-rotation.md 已完成向量化");
        when(convService.addMessageToConversation(any(Message.class))).thenReturn(Mono.just(aiMsgDoc));
        ChatTurnRow docTurnRow = new ChatTurnRow();
        docTurnRow.setId("turn-doc-meta");
        docTurnRow.setStatus("STREAMING");
        StepVerifier.create(lifecycle.completeWithAiMessage(
                        new ChatTurnLifecycle.Claim(ChatTurnLifecycle.ClaimKind.OWNED, docTurnRow, null),
                        docStatusReq, aiMsgDoc.getContent()))
                .expectNext(aiMsgDoc).verifyComplete();

        ArgumentCaptor<String> kbJsonCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> docJsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(turnRepo).storeRetrieval(eq("turn-kb-meta"), kbJsonCaptor.capture());
        verify(turnRepo).storeRetrieval(eq("turn-doc-meta"), docJsonCaptor.capture());

        String kbSnapshotJson = kbJsonCaptor.getValue();
        String docSnapshotJson = docJsonCaptor.getValue();

        RetrievalSnapshot decodedKb = json.readValue(kbSnapshotJson, RetrievalSnapshot.class);
        assertThat(decodedKb.sources()).isEmpty();
        assertThat(decodedKb.status()).isNull();
        assertThat(decodedKb.inheritedSources()).containsExactlyInAnyOrder(
                RetrievalSnapshot.Source.forKnowledgeBase(10L),
                RetrievalSnapshot.Source.forKnowledgeBase(20L));
        assertThat(decodedKb.inheritedSources()).allMatch(s -> s.chunkId() == null && s.documentId() == null);

        RetrievalSnapshot decodedDoc = json.readValue(docSnapshotJson, RetrievalSnapshot.class);
        assertThat(decodedDoc.sources()).isEmpty();
        assertThat(decodedDoc.status()).isNull();
        assertThat(decodedDoc.inheritedSources()).containsExactly(
                RetrievalSnapshot.Source.forDocument(10L, 101L));
        assertThat(decodedDoc.inheritedSources().getFirst().chunkId()).isNull();

        // 撤销 MAINTAINER 后：库 20 仍可读，但库 10 与文档 101 不可读 -> 两轮均按当前权限屏蔽，且不发假引用卡片
        List<Row> turnRows = List.of(
                row(mapWithNulls("id", "turn-kb-meta", "user_message_id", 301L, "assistant_message_id", 302L, "retrieval_json", kbSnapshotJson)),
                row(mapWithNulls("id", "turn-doc-meta", "user_message_id", 303L, "assistant_message_id", 304L, "retrieval_json", docSnapshotJson))
        );
        DatabaseClient db = mock(DatabaseClient.class);
        when(db.sql(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
            when(spec.bind(anyString(), any())).thenReturn(spec);
            when(spec.map(any(BiFunction.class))).thenAnswer(call -> {
                BiFunction<Row, RowMetadata, Object> mapper = call.getArgument(0);
                RowsFetchSpec fetch = mock(RowsFetchSpec.class);
                if (sql.contains("FROM chat_turn")) {
                    List<Object> mapped = turnRows.stream().map(r -> mapper.apply(r, null)).toList();
                    when(fetch.all()).thenReturn(Flux.fromIterable(mapped));
                } else if (sql.contains("FROM knowledge_bases kb")) {
                    // 降权后仅 TEAM_ALL 库 20 可读，内部库 10 不可读
                    Row onlyPublicKb = row(Map.of("knowledge_base_id", 20L));
                    Object mapped = mapper.apply(onlyPublicKb, null);
                    when(fetch.all()).thenReturn(Flux.just(mapped));
                } else {
                    // 降权后内部文档 101 不可读
                    when(fetch.all()).thenReturn(Flux.empty());
                }
                return fetch;
            });
            return spec;
        });

        ChatRetrievalReader realReader = new ChatRetrievalReader(db, json);
        StepVerifier.create(realReader.read(kbSnapshotJson, userId, false, false))
                .assertNext(view -> {
                    assertThat(view.containsRestrictedSource()).isTrue();
                    assertThat(view.hasDisplayableRetrieval()).isFalse();
                }).verifyComplete();
        StepVerifier.create(realReader.read(docSnapshotJson, userId, false, false))
                .assertNext(view -> {
                    assertThat(view.containsRestrictedSource()).isTrue();
                    assertThat(view.hasDisplayableRetrieval()).isFalse();
                }).verifyComplete();
        StepVerifier.create(realReader.inspectConversationAccess(convId, userId, false, false))
                .assertNext(summary -> {
                    assertThat(summary.restrictedTurnIds()).containsExactlyInAnyOrder("turn-kb-meta", "turn-doc-meta");
                    assertThat(summary.restrictedMessageIds()).containsExactlyInAnyOrder(301L, 302L, 303L, 304L);
                }).verifyComplete();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void legacyNonEmptySnapshotMissingInheritedFieldIsConservativelyRedactedAfterRestrictedTurn() throws Exception {
        Long userId = 42L;
        Long convId = 804L;
        // 真实旧版快照 JSON（缺少 inheritedSources 字段）
        String legacyInternalTurn1 = "{\"status\":\"FOUND\",\"channels\":[],\"sources\":[{\"knowledgeBaseId\":10,\"documentId\":101,\"versionId\":1,\"chunkId\":1001}]}";
        String legacyPublicTurn2 = "{\"status\":\"FOUND\",\"channels\":[],\"sources\":[{\"knowledgeBaseId\":20,\"documentId\":201,\"versionId\":1,\"chunkId\":2001}]}";
        // 新版显式零继承快照 JSON（明确带 "inheritedSources":[]）
        String newPublicTurn3 = json.writeValueAsString(new RetrievalSnapshot(
                RetrievalOutcome.Status.FOUND, List.of(),
                List.of(new RetrievalSnapshot.Source(20L, 201L, 1L, 2001L)), List.of()));

        List<Row> turnRows = List.of(
                row(mapWithNulls("id", "t1-legacy-internal", "user_message_id", 1L, "assistant_message_id", 2L, "retrieval_json", legacyInternalTurn1)),
                row(mapWithNulls("id", "t2-legacy-public-after-restricted", "user_message_id", 3L, "assistant_message_id", 4L, "retrieval_json", legacyPublicTurn2)),
                row(mapWithNulls("id", "t3-new-public-explicit-empty", "user_message_id", 5L, "assistant_message_id", 6L, "retrieval_json", newPublicTurn3))
        );

        DatabaseClient db = mock(DatabaseClient.class);
        when(db.sql(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
            when(spec.bind(anyString(), any())).thenReturn(spec);
            when(spec.map(any(BiFunction.class))).thenAnswer(call -> {
                BiFunction<Row, RowMetadata, Object> mapper = call.getArgument(0);
                RowsFetchSpec fetch = mock(RowsFetchSpec.class);
                if (sql.contains("FROM chat_turn")) {
                    List<Object> mapped = turnRows.stream().map(r -> mapper.apply(r, null)).toList();
                    when(fetch.all()).thenReturn(Flux.fromIterable(mapped));
                } else {
                    // 降权后仅公开文档 doc 201 (kb 20) 可读，doc 101 不可读
                    Row readablePublicDoc = row(Map.of("document_id", 201L, "knowledge_base_id", 20L));
                    Object mapped = mapper.apply(readablePublicDoc, null);
                    when(fetch.all()).thenReturn(Flux.just(mapped));
                }
                return fetch;
            });
            return spec;
        });

        ChatRetrievalReader realReader = new ChatRetrievalReader(db, json);
        StepVerifier.create(realReader.inspectConversationAccess(convId, userId, false, false))
                .assertNext(summary -> {
                    assertThat(summary.restrictedTurnIds())
                            .containsExactlyInAnyOrder("t1-legacy-internal", "t2-legacy-public-after-restricted");
                    assertThat(summary.restrictedMessageIds())
                            .containsExactlyInAnyOrder(1L, 2L, 3L, 4L);
                }).verifyComplete();
    }

    @Test
    void historyRecallToolIsDisabledWhenArchivedMemorySummaryIsTrimmedByTightBudget() {
        Long userId = 42L;
        Long convId = 805L;
        MessageRepository messageRepo = mock(MessageRepository.class);
        ConversationMemoryService memoryService = mock(ConversationMemoryService.class);
        ChatRetrievalReader reader = mock(ChatRetrievalReader.class);

        ConversationMemoryProperties memProps = new ConversationMemoryProperties();
        memProps.setEnabled(true);
        memProps.setMemoryMaxRatio(0.4D);
        when(memoryService.properties()).thenReturn(memProps);

        // 构造较长归档摘要 + 紧凑输入预算，使摘要在预算裁剪阶段被移除（block = null）
        String longSummary = "归档内部排障摘要：".repeat(300);
        ConversationMemory archive = new ConversationMemory(1, 5L, longSummary, List.of());
        when(memoryService.load(convId)).thenReturn(Mono.just(archive));
        when(messageRepo.findCompletedContext(convId)).thenReturn(Flux.empty());
        when(messageRepo.findCompletedContextAfter(convId, 5L, 100)).thenReturn(Flux.empty());
        when(messageRepo.findLegacyContext(convId)).thenReturn(Flux.empty());

        RetrievalSnapshot.Source archivedInternalSource = new RetrievalSnapshot.Source(10L, 101L, 1L, 1001L);
        when(reader.inspectConversationAccess(convId, userId, false, true))
                .thenReturn(Mono.just(new ChatRetrievalReader.ConversationAccessSummary(
                        Set.of(), Set.of(), Map.of("archived-turn-1", List.of(archivedInternalSource)))));

        // 先用极短归档摘要（保留完全相同的 ConversationHistoryTools 工具开销）测出无长摘要时的精确 token 基线
        ConversationMemoryService tinyMemService = mock(ConversationMemoryService.class);
        when(tinyMemService.properties()).thenReturn(memProps);
        when(tinyMemService.load(convId)).thenReturn(Mono.just(new ConversationMemory(1, 5L, "ok", List.of())));

        ModelCatalogProperties models = new ModelCatalogProperties();
        ModelCatalogProperties.ModelConfig probeConfig = new ModelCatalogProperties.ModelConfig();
        probeConfig.setInputBudgetTokens(20_000);
        probeConfig.setToolOutputReserveTokens(128);
        models.setModels(Map.of("probe-model", probeConfig));

        String prompt = "这是一个占满剩余预算的问题。".repeat(30);
        ChatRequest probeReq = ChatRequest.builder()
                .conversationId(convId).userId(userId).model("probe-model").prompt(prompt)
                .agentMode(true).adminRequest(false).maintainerRequest(true).build();
        new ConversationContextLoader(messageRepo, models, tinyMemService, reader).prepare(probeReq, prompt).block();
        int tokensWithTinyBlock = probeReq.getEstimatedInputTokens();

        // 预算设为 tokensWithTinyBlock + 20：包含完整工具与问题，但放不下 40% 比例的长归档摘要 -> 强制触发 select() 裁掉 block
        ModelCatalogProperties.ModelConfig tightConfig = new ModelCatalogProperties.ModelConfig();
        tightConfig.setInputBudgetTokens(tokensWithTinyBlock + 20);
        tightConfig.setToolOutputReserveTokens(128);
        models.setModels(Map.of("tight-model", tightConfig));

        ConversationContextLoader loader = new ConversationContextLoader(messageRepo, models, memoryService, reader);
        ChatRequest req = ChatRequest.builder()
                .conversationId(convId)
                .userId(userId)
                .model("tight-model")
                .prompt(prompt)
                .agentMode(true)
                .adminRequest(false)
                .maintainerRequest(true)
                .build();

        StepVerifier.create(loader.prepare(req, req.getPrompt()))
                .assertNext(prepared -> {
                    assertThat(req.getMemoryBlock()).isNull();
                    assertThat(req.isHistoryRecallAvailable()).isFalse();
                }).verifyComplete();
    }

    private static <T> ObjectProvider<T> providerOf(T value) {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private static Map<String, Object> mapWithNulls(Object... pairs) {
        Map<String, Object> map = new java.util.HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static Message msg(Long id, Long conversationId, String sender, String content) {
        Message m = new Message();
        m.setId(id);
        m.setConversationId(conversationId);
        m.setSender(sender);
        m.setContent(content);
        m.setTimestamp(LocalDateTime.now());
        return m;
    }

    private static Row row(Map<String, Object> values) {
        Row row = mock(Row.class);
        when(row.get(anyString(), any())).thenAnswer(call -> values.get((String) call.getArgument(0)));
        return row;
    }

    private static Part textPart(String value) {
        Part part = mock(Part.class);
        when(part.content()).thenReturn(Flux.just(
                new DefaultDataBufferFactory().wrap(value.getBytes(StandardCharsets.UTF_8))));
        return part;
    }

    private static FilePart filePart(String filename, String content) {
        FilePart part = mock(FilePart.class);
        when(part.filename()).thenReturn(filename);
        when(part.content()).thenReturn(Flux.just(
                new DefaultDataBufferFactory().wrap(content.getBytes(StandardCharsets.UTF_8))));
        return part;
    }
}
