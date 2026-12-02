package org.example.ai_agent.ticket.service;

import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.service.TeamRoleService;
import org.example.ai_agent.chat.entity.ChatTurnRow;
import org.example.ai_agent.chat.entity.Message;
import org.example.ai_agent.chat.repository.ChatTurnRepository;
import org.example.ai_agent.chat.repository.MessageRepository;
import org.example.ai_agent.chat.service.ChatRetrievalReader;
import org.example.ai_agent.common.domain.TeamRole;
import org.example.ai_agent.knowledge.domain.RetrievalOutcome;
import org.example.ai_agent.ticket.dto.CreateTicketRequest;
import org.example.ai_agent.ticket.dto.TicketActionRequests;
import org.example.ai_agent.ticket.entity.SupportTicket;
import org.example.ai_agent.ticket.entity.TicketComment;
import org.example.ai_agent.ticket.entity.TicketEvent;
import org.example.ai_agent.ticket.repository.SupportTicketRepository;
import org.example.ai_agent.ticket.repository.TicketCommentRepository;
import org.example.ai_agent.ticket.repository.TicketEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupportTicketServiceImplTest {

    @Mock private SupportTicketRepository ticketRepository;
    @Mock private TicketCommentRepository commentRepository;
    @Mock private TicketEventRepository eventRepository;
    @Mock private ChatTurnRepository chatTurnRepository;
    @Mock private MessageRepository messageRepository;
    @Mock private UserRepository userRepository;
    @Mock private ChatRetrievalReader retrievalReader;
    @Mock private TransactionalOperator transactionalOperator;
    @Mock private TeamRoleService teamRoleService;

    private SupportTicketServiceImpl service;

    @BeforeEach
    void setUp() {
        lenient().when(transactionalOperator.transactional(any(Mono.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(eventRepository.save(any(TicketEvent.class)))
                .thenAnswer(inv -> Mono.just(inv.getArgument(0)));
        lenient().when(eventRepository.findByTicketIdOrderByCreatedAtAsc(anyLong()))
                .thenReturn(Flux.empty());
        lenient().when(teamRoleService.findRolesByUserId(anyLong()))
                .thenReturn(Mono.just(Set.of(TeamRole.MEMBER, TeamRole.MAINTAINER)));
        lenient().when(userRepository.findAllById(any(Iterable.class)))
                .thenAnswer(inv -> {
                    User u10 = new User(); u10.setUserId(10L); u10.setUsername("member_alice");
                    User u20 = new User(); u20.setUserId(20L); u20.setUsername("maintainer_bob");
                    User u21 = new User(); u21.setUserId(21L); u21.setUsername("maintainer_carol");
                    return Flux.just(u10, u20, u21);
                });
        service = new SupportTicketServiceImpl(
                ticketRepository, commentRepository, eventRepository,
                chatTurnRepository, messageRepository, userRepository,
                retrievalReader, transactionalOperator, teamRoleService);
    }

    @Test
    void draftFromTurnDoesNotCopyDocTitlesOrAiAnswerIntoTriedStepsAndBlocksRestrictedTurn() {
        ChatTurnRow turn = new ChatTurnRow();
        turn.setId("turn-1");
        turn.setConversationId(500L);
        turn.setActorType("USER");
        turn.setActorId(10L);
        turn.setUserMessageId(1001L);
        turn.setAssistantMessageId(1002L);
        turn.setRetrievalJson("{\"status\":\"FOUND\",\"channels\":[],\"sources\":[],\"inheritedSources\":[]}");

        Message uMsg = new Message(); uMsg.setId(1001L); uMsg.setContent("VPN 无法连接公司内网\n报错 619");

        when(chatTurnRepository.findCompletedByIdAndActor("turn-1", "USER", 10L))
                .thenReturn(Mono.just(turn));
        when(retrievalReader.inspectConversationAccess(500L, 10L, false, false))
                .thenReturn(Mono.just(ChatRetrievalReader.ConversationAccessSummary.EMPTY));
        when(messageRepository.findById(1001L)).thenReturn(Mono.just(uMsg));
        when(ticketRepository.findBySourceTurn(10L, 500L, "turn-1")).thenReturn(Mono.empty());
        ChatRetrievalReader.SourceView handbook = new ChatRetrievalReader.SourceView(
                1L, 2L, 3L, 4L, true, "个人私有密文手册", "私有库", ChatRetrievalReader.STATUS_AVAILABLE);
        when(retrievalReader.read(turn.getRetrievalJson(), 10L, false, false))
                .thenReturn(Mono.just(new ChatRetrievalReader.View(
                        RetrievalOutcome.Status.FOUND, List.of(), List.of(handbook), false)));

        StepVerifier.create(service.buildDraftFromTurn(10L, false, 500L, "turn-1"))
                .assertNext(draft -> {
                    assertThat(draft.title()).isEqualTo("VPN 无法连接公司内网");
                    assertThat(draft.description()).contains("报错 619");
                    // P1-1: triedSteps 留空由用户主动填写，绝不把文档名或 AI 回答正文复制进普通字段
                    assertThat(draft.triedSteps()).isEmpty();
                    assertThat(draft.citations()).hasSize(1);
                    assertThat(draft.existingTicketId()).isNull();
                }).verifyComplete();

        verify(messageRepository, never()).findById(1002L);

        // 若该轮对当前用户已受限（如降权后），禁止抽草稿
        when(retrievalReader.inspectConversationAccess(500L, 10L, false, false))
                .thenReturn(Mono.just(new ChatRetrievalReader.ConversationAccessSummary(
                        Set.of("turn-1"), Set.of(1001L, 1002L), java.util.Map.of())));
        StepVerifier.create(service.buildDraftFromTurn(10L, false, 500L, "turn-1"))
                .expectError(SecurityException.class).verify();
    }

    @Test
    void legacyTicketWithAutoCopiedSummaryRedactsAutoPrefixWhenViewerLacksCitationAccess() {
        SupportTicket legacyTicket = ticket(66L, "OPEN", 10L, null, 0);
        legacyTicket.setSourceConversationId(500L);
        legacyTicket.setSourceTurnId("turn-old");
        legacyTicket.setCitationSnapshotJson("{\"status\":\"FOUND\",\"channels\":[],\"sources\":[{\"knowledgeBaseId\":9,\"documentId\":99,\"versionId\":1,\"chunkId\":999}],\"inheritedSources\":[]}");
        legacyTicket.setTriedSteps("已查阅参考手册：提单人私密笔记\nAI 助手建议摘要：内部机密步骤 SECRET-XYZ\n实际已尝试步骤与现象补充：我重启过客户端仍失败");

        when(ticketRepository.findById(66L)).thenReturn(Mono.just(legacyTicket));
        when(commentRepository.findAllByTicketId(66L)).thenReturn(Flux.empty());
        when(commentRepository.findPublicByTicketId(66L)).thenReturn(Flux.empty());

        ChatRetrievalReader.SourceView unavailableSource = new ChatRetrievalReader.SourceView(
                9L, 99L, 1L, 999L, false, null, null, ChatRetrievalReader.STATUS_UNAVAILABLE);
        // 其他维护者无权看提单人私库 -> containsRestrictedSource = true
        when(retrievalReader.read(legacyTicket.getCitationSnapshotJson(), 20L, false, true))
                .thenReturn(Mono.just(new ChatRetrievalReader.View(
                        RetrievalOutcome.Status.FOUND, List.of(), List.of(unavailableSource), true)));
        // 提单人降权后同样无权看内部笔记 -> containsRestrictedSource = true
        when(retrievalReader.read(legacyTicket.getCitationSnapshotJson(), 10L, false, false))
                .thenReturn(Mono.just(new ChatRetrievalReader.View(
                        RetrievalOutcome.Status.FOUND, List.of(), List.of(unavailableSource), true)));

        StepVerifier.create(service.getTicketDetail(66L, 20L, true))
                .assertNext(detail -> {
                    assertThat(detail.triedSteps()).doesNotContain("提单人私密笔记").doesNotContain("SECRET-XYZ");
                    assertThat(detail.triedSteps()).contains(SupportTicketServiceImpl.REDACTED_LEGACY_SUMMARY_PLACEHOLDER);
                    assertThat(detail.triedSteps()).contains("我重启过客户端仍失败");
                }).verifyComplete();

        StepVerifier.create(service.getTicketDetail(66L, 10L, false))
                .assertNext(detail -> {
                    assertThat(detail.triedSteps()).doesNotContain("SECRET-XYZ");
                    assertThat(detail.triedSteps()).contains(SupportTicketServiceImpl.REDACTED_LEGACY_SUMMARY_PLACEHOLDER);
                }).verifyComplete();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void legacyTicketParaphraseWithPublicDirectSourceRedactsSimultaneouslyInChatAndTicketDetail() {
        Long userId = 10L;
        Long convId = 505L;
        // 真实旧版快照（均缺少 inheritedSources）：t1 引用内部笔记，t2 直接引用公开手册但复述了 t1
        String legacyInternalTurn1 = "{\"status\":\"FOUND\",\"channels\":[],\"sources\":[{\"knowledgeBaseId\":10,\"documentId\":101,\"versionId\":1,\"chunkId\":1001}]}";
        String legacyPublicTurn2 = "{\"status\":\"FOUND\",\"channels\":[],\"sources\":[{\"knowledgeBaseId\":20,\"documentId\":201,\"versionId\":1,\"chunkId\":2001}]}";

        io.r2dbc.spi.Row rowT1 = mockRow(java.util.Map.of(
                "id", "t1-internal", "user_message_id", 1L, "assistant_message_id", 2L, "retrieval_json", legacyInternalTurn1));
        io.r2dbc.spi.Row rowT2 = mockRow(java.util.Map.of(
                "id", "t2-public-paraphrase", "user_message_id", 3L, "assistant_message_id", 4L, "retrieval_json", legacyPublicTurn2));
        java.util.concurrent.atomic.AtomicBoolean conversationDeleted = new java.util.concurrent.atomic.AtomicBoolean(false);

        org.springframework.r2dbc.core.DatabaseClient db = org.mockito.Mockito.mock(org.springframework.r2dbc.core.DatabaseClient.class);
        when(db.sql(org.mockito.ArgumentMatchers.anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            org.springframework.r2dbc.core.DatabaseClient.GenericExecuteSpec spec =
                    org.mockito.Mockito.mock(org.springframework.r2dbc.core.DatabaseClient.GenericExecuteSpec.class);
            final Long[] boundMsgId = new Long[1];
            when(spec.bind(org.mockito.ArgumentMatchers.anyString(), any())).thenAnswer(b -> {
                if ("messageId".equals(b.getArgument(0))) {
                    boundMsgId[0] = b.getArgument(1);
                }
                return spec;
            });
            when(spec.map(any(java.util.function.BiFunction.class))).thenAnswer(call -> {
                java.util.function.BiFunction<io.r2dbc.spi.Row, io.r2dbc.spi.RowMetadata, Object> mapper = call.getArgument(0);
                org.springframework.r2dbc.core.RowsFetchSpec fetch =
                        org.mockito.Mockito.mock(org.springframework.r2dbc.core.RowsFetchSpec.class);
                if (sql.contains("WHERE conversation_id = :conversationId")) {
                    if (conversationDeleted.get()) {
                        when(fetch.all()).thenReturn(Flux.empty());
                    } else {
                        List<Object> mapped = List.of(mapper.apply(rowT1, null), mapper.apply(rowT2, null));
                        when(fetch.all()).thenReturn(Flux.fromIterable(mapped));
                    }
                } else if (sql.contains("WHERE assistant_message_id = :messageId")) {
                    io.r2dbc.spi.Row matched = Long.valueOf(2L).equals(boundMsgId[0]) ? rowT1
                            : Long.valueOf(4L).equals(boundMsgId[0]) ? rowT2 : null;
                    Object mapped = matched == null ? null : mapper.apply(matched, null);
                    when(fetch.one()).thenReturn(Mono.justOrEmpty(mapped));
                } else if (sql.contains("AS readable")) {
                    // 单轮 read() 查询：公开文档 doc 201 (kb 20) 对降权成员仍可读
                    java.util.Map<String, Object> docRow = new java.util.HashMap<>();
                    docRow.put("document_id", 201L);
                    docRow.put("knowledge_base_id", 20L);
                    docRow.put("title", "团队公开手册");
                    docRow.put("file_name", "public.md");
                    docRow.put("knowledge_base_name", "团队手册");
                    docRow.put("chunk_id", 2001L);
                    docRow.put("version_id", 1L);
                    docRow.put("readable", 1);
                    Object mapped = mapper.apply(mockRow(docRow), null);
                    when(fetch.all()).thenReturn(Flux.just(mapped));
                } else {
                    // inspectConversationAccess 文档可读查询：仅 doc 201 可读，doc 101 不可读
                    Object mapped = mapper.apply(mockRow(java.util.Map.of("document_id", 201L, "knowledge_base_id", 20L)), null);
                    when(fetch.all()).thenReturn(Flux.just(mapped));
                }
                return fetch;
            });
            return spec;
        });

        ChatRetrievalReader realReader = new ChatRetrievalReader(db, new com.fasterxml.jackson.databind.ObjectMapper());

        // 1. 聊天详情（M1）：降权成员查看原会话，t2 虽直接引用公开手册但缺少 inheritedSources，被保守隐藏
        org.example.ai_agent.chat.repository.ConversationRepository convRepo =
                org.mockito.Mockito.mock(org.example.ai_agent.chat.repository.ConversationRepository.class);
        org.example.ai_agent.chat.entity.Conversation conv = new org.example.ai_agent.chat.entity.Conversation();
        conv.setId(convId);
        conv.setUserId(userId);
        when(convRepo.findByIdAndUserId(convId, userId)).thenReturn(Mono.just(conv));

        Message m1u = new Message(); m1u.setId(1L); m1u.setConversationId(convId); m1u.setSender("user"); m1u.setContent("内部问题");
        Message m1a = new Message(); m1a.setId(2L); m1a.setConversationId(convId); m1a.setSender("ai"); m1a.setContent("内部原文");
        Message m2u = new Message(); m2u.setId(3L); m2u.setConversationId(convId); m2u.setSender("user"); m2u.setContent("结合公开手册总结");
        Message m2a = new Message(); m2a.setId(4L); m2a.setConversationId(convId); m2a.setSender("ai"); m2a.setContent("复述的内部密文 SECRET-FROM-T1");
        when(messageRepository.findByConversationIdOrderByTimestampAsc(convId)).thenReturn(Flux.just(m1u, m1a, m2u, m2a));

        org.example.ai_agent.chat.service.ConversationServiceImpl convService =
                new org.example.ai_agent.chat.service.ConversationServiceImpl(
                        convRepo, messageRepository,
                        org.mockito.Mockito.mock(org.example.ai_agent.search.service.ConversationSearchIndexQueue.class),
                        new org.springframework.cache.concurrent.ConcurrentMapCacheManager(),
                        org.mockito.Mockito.mock(org.example.ai_agent.chat.repository.RedisChatMemoryStore.class),
                        realReader);

        StepVerifier.create(convService.getMessagesByConversationId(convId, userId, false, false).collectList())
                .assertNext(msgs -> {
                    assertThat(msgs.get(1).getContent()).isEqualTo(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                    assertThat(msgs.get(3).getContent()).isEqualTo(ChatRetrievalReader.RESTRICTED_ANSWER_PLACEHOLDER);
                }).verifyComplete();

        // 2. 工单详情（M2）：同一降权成员查看源自 t2 的旧工单，自动摘要与聊天详情同步隐藏
        SupportTicketServiceImpl realReaderTicketService = new SupportTicketServiceImpl(
                ticketRepository, commentRepository, eventRepository,
                chatTurnRepository, messageRepository, userRepository,
                realReader, transactionalOperator, teamRoleService);

        SupportTicket legacyParaphraseTicket = ticket(67L, "OPEN", userId, null, 0);
        legacyParaphraseTicket.setSourceConversationId(convId);
        legacyParaphraseTicket.setSourceTurnId("t2-public-paraphrase");
        legacyParaphraseTicket.setCitationSnapshotJson(legacyPublicTurn2);
        legacyParaphraseTicket.setTriedSteps(
                "已查阅参考手册：团队公开手册\nAI 助手建议摘要：复述的内部密文 SECRET-FROM-T1\n实际已尝试步骤与现象补充：我重启过服务");

        when(ticketRepository.findById(67L)).thenReturn(Mono.just(legacyParaphraseTicket));
        when(commentRepository.findPublicByTicketId(67L)).thenReturn(Flux.empty());

        StepVerifier.create(realReaderTicketService.getTicketDetail(67L, userId, false))
                .assertNext(detail -> {
                    assertThat(detail.triedSteps()).doesNotContain("SECRET-FROM-T1");
                    assertThat(detail.triedSteps()).contains(SupportTicketServiceImpl.REDACTED_LEGACY_SUMMARY_PLACEHOLDER);
                    assertThat(detail.triedSteps()).contains("我重启过服务");
                }).verifyComplete();

        // 3. 原会话被删除导致原轮次无法核验时，同样 fail-closed 隐藏旧工单自动摘要
        conversationDeleted.set(true);
        StepVerifier.create(realReaderTicketService.getTicketDetail(67L, userId, false))
                .assertNext(detail -> {
                    assertThat(detail.triedSteps()).doesNotContain("SECRET-FROM-T1");
                    assertThat(detail.triedSteps()).contains(SupportTicketServiceImpl.REDACTED_LEGACY_SUMMARY_PLACEHOLDER);
                }).verifyComplete();
    }

    private static io.r2dbc.spi.Row mockRow(java.util.Map<String, Object> values) {
        io.r2dbc.spi.Row row = org.mockito.Mockito.mock(io.r2dbc.spi.Row.class);
        lenient().when(row.get(org.mockito.ArgumentMatchers.anyString(), any()))
                .thenAnswer(call -> values.get((String) call.getArgument(0)));
        return row;
    }

    @Test
    void createTicketFromTurnIsIdempotentUnderDuplicateSubmission() {
        ChatTurnRow turn = new ChatTurnRow();
        turn.setId("turn-dup");
        turn.setConversationId(500L);
        turn.setActorType("USER");
        turn.setActorId(10L);
        turn.setRetrievalJson("{\"status\":\"FOUND\",\"channels\":[],\"sources\":[],\"inheritedSources\":[]}");

        SupportTicket existing = ticket(77L, "OPEN", 10L, null, 0);
        existing.setSourceConversationId(500L);
        existing.setSourceTurnId("turn-dup");

        when(chatTurnRepository.findCompletedByIdAndActor("turn-dup", "USER", 10L))
                .thenReturn(Mono.just(turn));
        when(retrievalReader.inspectConversationAccess(500L, 10L, false, false))
                .thenReturn(Mono.just(ChatRetrievalReader.ConversationAccessSummary.EMPTY));
        when(ticketRepository.findBySourceTurn(10L, 500L, "turn-dup"))
                .thenReturn(Mono.empty(), Mono.just(existing));
        when(ticketRepository.save(any(SupportTicket.class)))
                .thenReturn(Mono.error(new DataIntegrityViolationException("uk_ticket_source_turn")));
        when(commentRepository.findPublicByTicketId(77L)).thenReturn(Flux.empty());

        CreateTicketRequest req = new CreateTicketRequest();
        req.setTitle("重复转单测试");
        req.setDescription("问题详情");
        req.setSourceConversationId(500L);
        req.setSourceTurnId("turn-dup");

        StepVerifier.create(service.createTicket(10L, false, req))
                .assertNext(detail -> {
                    assertThat(detail.id()).isEqualTo(77L);
                    assertThat(detail.ticketNo()).isEqualTo("TK-TEST-0077");
                }).verifyComplete();
    }

    @Test
    void concurrentBarrierClaimAllowsStrictlyOneWinnerAndNMinusOneConflictsWithSingleClaimedEvent() throws Exception {
        int threads = 16;
        // 用原子 CAS 状态模拟数据库 WHERE status='OPEN' AND assignee_id IS NULL AND version=:expectedVersion
        AtomicReference<SupportTicket> dbRow = new AtomicReference<>(ticket(88L, "OPEN", 10L, null, 0));
        CopyOnWriteArrayList<TicketEvent> persistedEvents = new CopyOnWriteArrayList<>();

        when(ticketRepository.findById(88L)).thenAnswer(inv -> Mono.just(copyOf(dbRow.get())));
        when(ticketRepository.claimOptimistically(eq(88L), anyLong(), anyInt())).thenAnswer(inv -> {
            Long assigneeId = inv.getArgument(1);
            int expectedVersion = inv.getArgument(2);
            synchronized (dbRow) {
                SupportTicket cur = dbRow.get();
                if ("OPEN".equals(cur.getStatus())
                        && cur.getAssigneeId() == null
                        && Integer.valueOf(expectedVersion).equals(cur.getVersion())) {
                    SupportTicket next = copyOf(cur);
                    next.setStatus("IN_PROGRESS");
                    next.setAssigneeId(assigneeId);
                    next.setVersion(cur.getVersion() + 1);
                    dbRow.set(next);
                    return Mono.just(1);
                }
                return Mono.just(0);
            }
        });
        when(eventRepository.save(any(TicketEvent.class))).thenAnswer(inv -> {
            TicketEvent ev = inv.getArgument(0);
            persistedEvents.add(ev);
            return Mono.just(ev);
        });
        when(commentRepository.findAllByTicketId(88L)).thenReturn(Flux.empty());

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Object>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final long maintainerId = 100L + i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    return service.claimTicket(88L, maintainerId, true, 0).block();
                } catch (Throwable err) {
                    return err;
                }
            }));
        }
        ready.await();
        start.countDown();

        int successCount = 0;
        int conflictCount = 0;
        Long winnerId = null;
        for (Future<Object> f : futures) {
            Object result = f.get();
            if (result instanceof org.example.ai_agent.ticket.dto.TicketDetailDto detail) {
                successCount++;
                winnerId = detail.assigneeId();
            } else if (result instanceof ResponseStatusException rse && rse.getStatusCode() == HttpStatus.CONFLICT) {
                conflictCount++;
            } else {
                throw new AssertionError("Unexpected concurrent claim result: " + result);
            }
        }
        pool.shutdownNow();

        assertThat(successCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(threads - 1);
        assertThat(persistedEvents).hasSize(1);
        assertThat(persistedEvents.getFirst().getEventType()).isEqualTo("CLAIMED");
        assertThat(persistedEvents.getFirst().getOperatorId()).isEqualTo(winnerId);
        assertThat(dbRow.get().getStatus()).isEqualTo("IN_PROGRESS");
        assertThat(dbRow.get().getAssigneeId()).isEqualTo(winnerId);
        assertThat(dbRow.get().getVersion()).isEqualTo(1);
    }

    @Test
    void takeoverRecoversStuckTicketsAfterAssigneeRevokedInBothInProgressAndReopenPaths() throws Exception {
        // 路径 A：处理中撤权 -> 原接单人 20 失去 MAINTAINER -> 多名活跃维护者并发接管，仅 1 人成功且记录 TAKEN_OVER
        // 使用单条按 userId 返回角色的桩覆盖竞争双方，避免因并发胜者不同触发 Mockito UnnecessaryStubbingException
        when(teamRoleService.findRolesByUserId(anyLong())).thenAnswer(inv -> {
            Long uid = inv.getArgument(0);
            return Long.valueOf(20L).equals(uid)
                    ? Mono.just(Set.of(TeamRole.MEMBER))
                    : Mono.just(Set.of(TeamRole.MEMBER, TeamRole.MAINTAINER));
        });

        AtomicReference<SupportTicket> dbRow = new AtomicReference<>(ticket(90L, "IN_PROGRESS", 10L, 20L, 1));
        CopyOnWriteArrayList<TicketEvent> events = new CopyOnWriteArrayList<>();

        when(ticketRepository.findById(90L)).thenAnswer(inv -> Mono.just(copyOf(dbRow.get())));
        when(ticketRepository.takeoverOptimistically(eq(90L), anyLong(), anyInt())).thenAnswer(inv -> {
            Long newAssignee = inv.getArgument(1);
            int expectedVersion = inv.getArgument(2);
            synchronized (dbRow) {
                SupportTicket cur = dbRow.get();
                if ("IN_PROGRESS".equals(cur.getStatus())
                        && Integer.valueOf(expectedVersion).equals(cur.getVersion())
                        && Long.valueOf(20L).equals(cur.getAssigneeId())) {
                    SupportTicket next = copyOf(cur);
                    next.setAssigneeId(newAssignee);
                    next.setVersion(cur.getVersion() + 1);
                    dbRow.set(next);
                    return Mono.just(1);
                }
                return Mono.just(0);
            }
        });
        when(eventRepository.save(any(TicketEvent.class))).thenAnswer(inv -> {
            TicketEvent ev = inv.getArgument(0);
            events.add(ev);
            return Mono.just(ev);
        });
        when(commentRepository.findAllByTicketId(90L)).thenReturn(Flux.empty());

        // 详情接口准确标出原负责人已无维护者权限
        StepVerifier.create(service.getTicketDetail(90L, 21L, true))
                .assertNext(detail -> assertThat(detail.assigneeMaintainerActive()).isFalse())
                .verifyComplete();

        // 21 与 22 并发接管 version=1：恰好 1 成功、1 冲突、1 条 TAKEN_OVER 事件
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<Object> f21 = pool.submit(() -> {
            ready.countDown(); start.await();
            try { return service.takeoverTicket(90L, 21L, true, 1).block(); } catch (Throwable e) { return e; }
        });
        Future<Object> f22 = pool.submit(() -> {
            ready.countDown(); start.await();
            try { return service.takeoverTicket(90L, 22L, true, 1).block(); } catch (Throwable e) { return e; }
        });
        ready.await();
        start.countDown();
        List<Object> results = List.of(f21.get(), f22.get());
        pool.shutdownNow();

        long wins = results.stream().filter(r -> r instanceof org.example.ai_agent.ticket.dto.TicketDetailDto).count();
        long conflicts = results.stream()
                .filter(r -> r instanceof ResponseStatusException rse && rse.getStatusCode() == HttpStatus.CONFLICT)
                .count();
        assertThat(wins).isEqualTo(1);
        assertThat(conflicts).isEqualTo(1);
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().getEventType()).isEqualTo("TAKEN_OVER");
        assertThat(dbRow.get().getVersion()).isEqualTo(2);

        // 路径 B：待确认退回时原负责人 20 已撤权 -> 退回 IN_PROGRESS 后可立即被活跃维护者 21 接管并继续流转
        SupportTicket pendingWithRevoked = ticket(91L, "PENDING_CONFIRMATION", 10L, 20L, 2);
        SupportTicket reopenedWithRevoked = ticket(91L, "IN_PROGRESS", 10L, 20L, 3);
        SupportTicket takenOverAfterReopen = ticket(91L, "IN_PROGRESS", 10L, 21L, 4);

        when(ticketRepository.findById(91L)).thenReturn(
                Mono.just(pendingWithRevoked),
                Mono.just(reopenedWithRevoked),
                Mono.just(reopenedWithRevoked),
                Mono.just(takenOverAfterReopen));
        when(ticketRepository.transitionStatus(91L, "PENDING_CONFIRMATION", "IN_PROGRESS", 2)).thenReturn(Mono.just(1));
        when(commentRepository.save(any(TicketComment.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
        when(commentRepository.findPublicByTicketId(91L)).thenReturn(Flux.empty());
        when(commentRepository.findAllByTicketId(91L)).thenReturn(Flux.empty());
        when(ticketRepository.takeoverOptimistically(91L, 21L, 3)).thenReturn(Mono.just(1));

        TicketActionRequests.ReopenRequest reopenReq = new TicketActionRequests.ReopenRequest();
        reopenReq.setReason("重启后依然复现");
        StepVerifier.create(service.reopenTicket(91L, 10L, false, reopenReq))
                .assertNext(detail -> {
                    assertThat(detail.status()).isEqualTo("IN_PROGRESS");
                    assertThat(detail.assigneeMaintainerActive()).isFalse();
                }).verifyComplete();

        StepVerifier.create(service.takeoverTicket(91L, 21L, true, 3))
                .assertNext(detail -> {
                    assertThat(detail.assigneeId()).isEqualTo(21L);
                    assertThat(detail.assigneeMaintainerActive()).isTrue();
                }).verifyComplete();
    }

    @Test
    void addCommentLocksTicketRowInsideTransactionAndRejectsClosedTicket() {
        SupportTicket closedLocked = ticket(105L, "CLOSED", 10L, 20L, 3);
        when(ticketRepository.lockById(105L)).thenReturn(Mono.just(closedLocked));

        TicketActionRequests.CommentRequest req = new TicketActionRequests.CommentRequest();
        req.setContent("关闭后迟到的回复");
        req.setVisibility("PUBLIC");

        StepVerifier.create(service.addComment(105L, 20L, true, req))
                .expectErrorSatisfies(err -> {
                    assertThat(err).isInstanceOf(ResponseStatusException.class);
                    assertThat(((ResponseStatusException) err).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                }).verify();

        verify(ticketRepository).lockById(105L);
        verify(ticketRepository, never()).findById(105L);
        verify(commentRepository, never()).save(any());
    }

    @Test
    void memberCannotSeeInternalCommentsOrQueueAndMaintainerCannotSeePrivateConversationId() {
        SupportTicket ticket = ticket(99L, "IN_PROGRESS", 10L, 20L, 1);
        ticket.setSourceConversationId(500L);
        ticket.setSourceTurnId("turn-priv");
        ticket.setCitationSnapshotJson("{\"status\":\"FOUND\",\"channels\":[],\"sources\":[],\"inheritedSources\":[]}");

        TicketComment publicComment = new TicketComment();
        publicComment.setId(1L); publicComment.setTicketId(99L); publicComment.setAuthorId(20L);
        publicComment.setVisibility("PUBLIC"); publicComment.setContent("公开处理回复");

        TicketComment internalComment = new TicketComment();
        internalComment.setId(2L); internalComment.setTicketId(99L); internalComment.setAuthorId(20L);
        internalComment.setVisibility("INTERNAL"); internalComment.setContent("内部排查备注-不应给成员看");

        when(ticketRepository.findById(99L)).thenReturn(Mono.just(ticket));
        when(commentRepository.findPublicByTicketId(99L)).thenReturn(Flux.just(publicComment));
        when(commentRepository.findAllByTicketId(99L)).thenReturn(Flux.just(publicComment, internalComment));
        when(retrievalReader.read(eq(ticket.getCitationSnapshotJson()), eq(10L), eq(false), eq(false)))
                .thenReturn(Mono.just(new ChatRetrievalReader.View(RetrievalOutcome.Status.FOUND, List.of(), List.of(), false)));
        when(retrievalReader.read(eq(ticket.getCitationSnapshotJson()), eq(20L), eq(false), eq(true)))
                .thenReturn(Mono.just(new ChatRetrievalReader.View(RetrievalOutcome.Status.FOUND, List.of(), List.of(), false)));

        StepVerifier.create(service.getTicketDetail(99L, 10L, false))
                .assertNext(detail -> {
                    assertThat(detail.comments()).hasSize(1);
                    assertThat(detail.comments().getFirst().visibility()).isEqualTo("PUBLIC");
                    assertThat(detail.sourceConversationId()).isEqualTo(500L);
                }).verifyComplete();
        verify(commentRepository, never()).findAllByTicketId(99L);

        StepVerifier.create(service.listTickets(10L, false, "queue", null, 0, 20))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(service.getTicketDetail(99L, 999L, false))
                .expectError(SecurityException.class).verify();

        StepVerifier.create(service.getTicketDetail(99L, 20L, true))
                .assertNext(detail -> {
                    assertThat(detail.comments()).hasSize(2);
                    assertThat(detail.sourceConversationId()).isNull();
                    assertThat(detail.sourceTurnId()).isNull();
                }).verifyComplete();
    }

    @Test
    void fullFourStateLifecycleIncludingReopenAndClose() {
        SupportTicket inProgress = ticket(100L, "IN_PROGRESS", 10L, 20L, 1);
        SupportTicket pending = ticket(100L, "PENDING_CONFIRMATION", 10L, 20L, 2);
        SupportTicket reopened = ticket(100L, "IN_PROGRESS", 10L, 20L, 3);
        SupportTicket pendingAgain = ticket(100L, "PENDING_CONFIRMATION", 10L, 20L, 4);
        SupportTicket closed = ticket(100L, "CLOSED", 10L, 20L, 5);

        when(commentRepository.save(any(TicketComment.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
        when(commentRepository.findAllByTicketId(100L)).thenReturn(Flux.empty());
        when(commentRepository.findPublicByTicketId(100L)).thenReturn(Flux.empty());
        when(ticketRepository.transitionStatus(eq(100L), any(), any(), anyInt())).thenReturn(Mono.just(1));

        when(ticketRepository.findById(100L)).thenReturn(Mono.just(inProgress), Mono.just(pending));
        TicketActionRequests.MarkPendingRequest markReq = new TicketActionRequests.MarkPendingRequest();
        markReq.setResolutionSummary("已重建证书，请重新连接验证");
        StepVerifier.create(service.markPendingConfirmation(100L, 20L, true, markReq))
                .assertNext(d -> assertThat(d.status()).isEqualTo("PENDING_CONFIRMATION"))
                .verifyComplete();

        when(ticketRepository.findById(100L)).thenReturn(Mono.just(pending), Mono.just(reopened));
        TicketActionRequests.ReopenRequest reopenReq = new TicketActionRequests.ReopenRequest();
        reopenReq.setReason("依然报 619 错误");
        StepVerifier.create(service.reopenTicket(100L, 10L, false, reopenReq))
                .assertNext(d -> assertThat(d.status()).isEqualTo("IN_PROGRESS"))
                .verifyComplete();

        when(ticketRepository.findById(100L)).thenReturn(Mono.just(pendingAgain), Mono.just(closed));
        StepVerifier.create(service.confirmClose(100L, 10L, false, new TicketActionRequests.ConfirmCloseRequest()))
                .assertNext(d -> assertThat(d.status()).isEqualTo("CLOSED"))
                .verifyComplete();
    }

    @Test
    void inProgressTicketWithNullAssigneeReportsInactiveForTakeover() {
        SupportTicket orphaned = ticket(95L, "IN_PROGRESS", 10L, null, 1);
        SupportTicket openTicket = ticket(96L, "OPEN", 10L, null, 0);

        when(ticketRepository.findById(95L)).thenReturn(Mono.just(orphaned));
        when(commentRepository.findAllByTicketId(95L)).thenReturn(Flux.empty());
        when(eventRepository.findByTicketIdOrderByCreatedAtAsc(95L)).thenReturn(Flux.empty());
        when(ticketRepository.findOpenQueue(20, 0L)).thenReturn(Flux.just(orphaned, openTicket));
        when(ticketRepository.countOpenQueue()).thenReturn(Mono.just(2L));

        StepVerifier.create(service.getTicketDetail(95L, 21L, true))
                .assertNext(detail -> {
                    assertThat(detail.assigneeId()).isNull();
                    assertThat(detail.assigneeMaintainerActive()).isFalse();
                })
                .verifyComplete();

        StepVerifier.create(service.listTickets(21L, true, "queue", null, 0, 20))
                .assertNext(page -> {
                    assertThat(page.items()).hasSize(2);
                    assertThat(page.items().get(0).assigneeMaintainerActive()).isFalse();
                    assertThat(page.items().get(1).assigneeMaintainerActive()).isTrue();
                })
                .verifyComplete();
    }

    @Test
    void knowledgePublishedEventAlwaysHidesDocumentTitleFromMemberAndOtherMaintainers() {
        SupportTicket closed = ticket(98L, "CLOSED", 10L, 20L, 3);
        TicketEvent legacyEvent = new TicketEvent();
        legacyEvent.setId(501L);
        legacyEvent.setTicketId(98L);
        legacyEvent.setEventType("KNOWLEDGE_PUBLISHED");
        legacyEvent.setFromStatus("CLOSED");
        legacyEvent.setToStatus("CLOSED");
        legacyEvent.setOperatorId(20L);
        legacyEvent.setNote("已发布知识条目《私库机密文档标题-严禁暴露》");
        legacyEvent.setCreatedAt(LocalDateTime.now());

        when(ticketRepository.findById(98L)).thenReturn(Mono.just(closed));
        when(commentRepository.findPublicByTicketId(98L)).thenReturn(Flux.empty());
        when(commentRepository.findAllByTicketId(98L)).thenReturn(Flux.empty());
        when(eventRepository.findByTicketIdOrderByCreatedAtAsc(98L)).thenReturn(Flux.just(legacyEvent));

        // 普通提单成员查看详情：不暴露旧事件中的文档标题
        StepVerifier.create(service.getTicketDetail(98L, 10L, false))
                .assertNext(detail -> {
                    assertThat(detail.events()).hasSize(1);
                    assertThat(detail.events().getFirst().note()).isEqualTo("已发布知识条目");
                    assertThat(detail.events().getFirst().note()).doesNotContain("私库机密文档标题");
                })
                .verifyComplete();

        // 其他维护者查看详情：同样不通过时间线暴露标题
        StepVerifier.create(service.getTicketDetail(98L, 21L, true))
                .assertNext(detail -> {
                    assertThat(detail.events()).hasSize(1);
                    assertThat(detail.events().getFirst().note()).isEqualTo("已发布知识条目");
                })
                .verifyComplete();
    }

    private static SupportTicket ticket(Long id, String status, Long requesterId, Long assigneeId, int version) {
        SupportTicket t = new SupportTicket();
        t.setId(id);
        t.setTicketNo("TK-TEST-00" + id);
        t.setTitle("测试工单");
        t.setDescription("测试描述");
        t.setStatus(status);
        t.setRequesterId(requesterId);
        t.setAssigneeId(assigneeId);
        t.setVersion(version);
        t.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        t.setUpdatedAt(LocalDateTime.now());
        return t;
    }

    private static SupportTicket copyOf(SupportTicket src) {
        SupportTicket c = new SupportTicket();
        c.setId(src.getId());
        c.setTicketNo(src.getTicketNo());
        c.setTitle(src.getTitle());
        c.setDescription(src.getDescription());
        c.setTriedSteps(src.getTriedSteps());
        c.setStatus(src.getStatus());
        c.setRequesterId(src.getRequesterId());
        c.setAssigneeId(src.getAssigneeId());
        c.setSourceConversationId(src.getSourceConversationId());
        c.setSourceTurnId(src.getSourceTurnId());
        c.setCitationSnapshotJson(src.getCitationSnapshotJson());
        c.setVersion(src.getVersion());
        c.setClosedAt(src.getClosedAt());
        c.setCreatedAt(src.getCreatedAt());
        c.setUpdatedAt(src.getUpdatedAt());
        return c;
    }
}
