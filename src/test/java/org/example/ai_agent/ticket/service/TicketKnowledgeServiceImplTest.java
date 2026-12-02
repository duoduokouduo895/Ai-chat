package org.example.ai_agent.ticket.service;

import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.chat.service.ChatRetrievalReader;
import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.document.service.DocumentService;
import org.example.ai_agent.knowledge.entity.KnowledgeBase;
import org.example.ai_agent.knowledge.repository.KnowledgeBaseRepository;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.example.ai_agent.ticket.domain.TicketCommentVisibility;
import org.example.ai_agent.ticket.domain.TicketStatus;
import org.example.ai_agent.ticket.dto.PublishTicketKnowledgeRequest;
import org.example.ai_agent.ticket.dto.TicketKnowledgePreviewDto;
import org.example.ai_agent.ticket.entity.SupportTicket;
import org.example.ai_agent.ticket.entity.TicketComment;
import org.example.ai_agent.ticket.entity.TicketEvent;
import org.example.ai_agent.ticket.entity.TicketKnowledgePublication;
import org.example.ai_agent.ticket.repository.SupportTicketRepository;
import org.example.ai_agent.ticket.repository.TicketCommentRepository;
import org.example.ai_agent.ticket.repository.TicketEventRepository;
import org.example.ai_agent.ticket.repository.TicketKnowledgePublicationRepository;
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
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketKnowledgeServiceImplTest {

    @Mock private SupportTicketRepository ticketRepository;
    @Mock private TicketCommentRepository commentRepository;
    @Mock private TicketEventRepository eventRepository;
    @Mock private TicketKnowledgePublicationRepository publicationRepository;
    @Mock private KnowledgeBaseService knowledgeBaseService;
    @Mock private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock private DocumentService documentService;
    @Mock private UserRepository userRepository;
    @Mock private ChatRetrievalReader retrievalReader;
    @Mock private TransactionalOperator transactionalOperator;

    private TicketKnowledgeServiceImpl service;

    @BeforeEach
    void setUp() {
        lenient().when(transactionalOperator.transactional(any(Mono.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        service = new TicketKnowledgeServiceImpl(
                ticketRepository,
                commentRepository,
                eventRepository,
                publicationRepository,
                knowledgeBaseService,
                knowledgeBaseRepository,
                documentService,
                userRepository,
                retrievalReader,
                transactionalOperator,
                "unit-test-preview-signing-secret"
        );
    }

    @Test
    void nonMaintainerIsRejectedAcrossAllM3Endpoints() {
        PublishTicketKnowledgeRequest pubReq = new PublishTicketKnowledgeRequest();
        pubReq.setTargetKnowledgeBaseId(10L);
        pubReq.setTitle("手册标题");
        pubReq.setMarkdownContent("# 正文");
        pubReq.setIdempotencyKey("idem-1");
        pubReq.setPreviewToken("fake.token");

        StepVerifier.create(service.buildPreview(1L, 100L, false, 10L))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(service.publishKnowledge(1L, 100L, false, pubReq))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(service.listPublications(1L, 100L, false))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(service.retryPublication(1L, 5L, 100L, false))
                .expectError(SecurityException.class).verify();
    }

    @Test
    void nonClosedTicketCannotBuildPreviewOrPublish() {
        SupportTicket openTicket = ticket(10L, TicketStatus.IN_PROGRESS);
        when(ticketRepository.findById(10L)).thenReturn(Mono.just(openTicket));

        PublishTicketKnowledgeRequest pubReq = new PublishTicketKnowledgeRequest();
        pubReq.setTargetKnowledgeBaseId(10L);
        pubReq.setTitle("标题");
        pubReq.setMarkdownContent("# 正文");
        pubReq.setIdempotencyKey("idem-open");
        pubReq.setPreviewToken("dummy.token");

        StepVerifier.create(service.buildPreview(10L, 20L, true, 1L))
                .expectErrorSatisfies(err -> {
                    assertTrue(err instanceof ResponseStatusException);
                    assertEquals(HttpStatus.CONFLICT, ((ResponseStatusException) err).getStatusCode());
                }).verify();

        StepVerifier.create(service.publishKnowledge(10L, 20L, true, pubReq))
                .expectErrorSatisfies(err -> {
                    assertTrue(err instanceof ResponseStatusException);
                    assertEquals(HttpStatus.CONFLICT, ((ResponseStatusException) err).getStatusCode());
                }).verify();
    }

    @Test
    void teamAllPreviewQueriesOnlyPublicCommentsAndStripsLegacyAutoSummary() {
        SupportTicket closedTicket = ticket(11L, TicketStatus.CLOSED);
        closedTicket.setTriedSteps("已查阅参考手册：内部运维手册.md\nAI 助手建议摘要：内部机密命令 reset-prod\n实际已尝试步骤与现象补充：重启本地代理无效");

        KnowledgeBase teamKb = kb(100L, "团队公开手册", "TEAM_ALL", 1L);
        TicketComment publicComment = comment(1L, 11L, 30L, TicketCommentVisibility.PUBLIC, "对外方案：清缓存后重新登录");

        User member = user(30L, "alice");

        when(ticketRepository.findById(11L)).thenReturn(Mono.just(closedTicket));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(100L, 20L, false, true, true))
                .thenReturn(Mono.just(teamKb));
        when(commentRepository.findPublicByTicketId(11L)).thenReturn(Flux.just(publicComment));
        when(userRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(member));

        StepVerifier.create(service.buildPreview(11L, 20L, true, 100L))
                .assertNext(preview -> {
                    assertEquals("TEAM_ALL", preview.targetVisibilityScope());
                    assertFalse(preview.includesInternalNotes());
                    assertNotNull(preview.previewToken());
                    assertTrue(preview.markdownContent().contains("对外方案：清缓存后重新登录"));
                    assertTrue(preview.markdownContent().contains("重启本地代理无效"));
                    assertFalse(preview.markdownContent().contains("内部机密命令"));
                    assertFalse(preview.markdownContent().contains("内部运维手册"));
                })
                .verifyComplete();

        verify(commentRepository, never()).findAllByTicketId(anyLong());
        verify(commentRepository, times(1)).findPublicByTicketId(11L);
    }

    @Test
    void maintainerOnlyPreviewIncludesInternalNotesButAlwaysStripsLegacyAutoSummary() {
        // 即使发布者本人就是原提单人且能访问自己的私库，共享 MAINTAINER_ONLY 草稿也不得带入早期自动复制的摘要
        SupportTicket closedTicket = ticket(12L, TicketStatus.CLOSED);
        closedTicket.setRequesterId(20L);
        closedTicket.setSourceConversationId(900L);
        closedTicket.setSourceTurnId("turn-private-1");
        closedTicket.setTriedSteps("AI 助手建议摘要：发布者本人私库机密内容\n实际已尝试步骤与现象补充：本地复现稳定");

        KnowledgeBase internalKb = kb(200L, "内部排障笔记", "MAINTAINER_ONLY", 1L);
        TicketComment publicComment = comment(1L, 12L, 30L, TicketCommentVisibility.PUBLIC, "已修复上线");
        TicketComment internalComment = comment(2L, 12L, 20L, TicketCommentVisibility.INTERNAL, "内部根因：索引分片未激活");

        when(ticketRepository.findById(12L)).thenReturn(Mono.just(closedTicket));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(200L, 20L, false, true, true))
                .thenReturn(Mono.just(internalKb));
        when(commentRepository.findAllByTicketId(12L)).thenReturn(Flux.just(publicComment, internalComment));
        when(userRepository.findAllById(any(Iterable.class)))
                .thenReturn(Flux.just(user(30L, "alice"), user(20L, "ops_bob")));

        StepVerifier.create(service.buildPreview(12L, 20L, true, 200L))
                .assertNext(preview -> {
                    assertEquals("MAINTAINER_ONLY", preview.targetVisibilityScope());
                    assertTrue(preview.includesInternalNotes());
                    assertTrue(preview.markdownContent().contains("内部根因：索引分片未激活"));
                    assertTrue(preview.markdownContent().contains("本地复现稳定"));
                    assertFalse(preview.markdownContent().contains("发布者本人私库机密内容"));
                })
                .verifyComplete();
    }

    @Test
    void publishRejectsStalePreviewTokenWhenTargetKbOrVisibilityChanged() {
        SupportTicket closedTicket = ticket(14L, TicketStatus.CLOSED);
        KnowledgeBase internalKb = kb(200L, "内部排障笔记", "MAINTAINER_ONLY", 1L);
        KnowledgeBase teamKb = kb(100L, "团队公开手册", "TEAM_ALL", 1L);

        when(ticketRepository.findById(14L)).thenReturn(Mono.just(closedTicket));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(200L, 20L, false, true, true))
                .thenReturn(Mono.just(internalKb));
        when(commentRepository.findAllByTicketId(14L)).thenReturn(Flux.empty());

        TicketKnowledgePreviewDto internalPreview = service.buildPreview(14L, 20L, true, 200L).block();
        assertNotNull(internalPreview);

        // 1) 用内部库预览凭证提交到团队手册库 -> 409 CONFLICT
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(100L, 20L, false, true, true))
                .thenReturn(Mono.just(teamKb));
        PublishTicketKnowledgeRequest switchedKbReq = new PublishTicketKnowledgeRequest();
        switchedKbReq.setTargetKnowledgeBaseId(100L);
        switchedKbReq.setTitle("内部排障草稿");
        switchedKbReq.setMarkdownContent("含内部备注的正文");
        switchedKbReq.setIdempotencyKey("idem-switched");
        switchedKbReq.setPreviewToken(internalPreview.previewToken());

        StepVerifier.create(service.publishKnowledge(14L, 20L, true, switchedKbReq))
                .expectErrorSatisfies(err -> {
                    assertTrue(err instanceof ResponseStatusException);
                    assertEquals(HttpStatus.CONFLICT, ((ResponseStatusException) err).getStatusCode());
                }).verify();

        // 2) 同一知识库 200 在预览后可见范围被改为 TEAM_ALL -> 409 CONFLICT
        KnowledgeBase broadenedKb = kb(200L, "原内部库已改公开", "TEAM_ALL", 1L);
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(200L, 20L, false, true, true))
                .thenReturn(Mono.just(broadenedKb));
        PublishTicketKnowledgeRequest broadenedReq = new PublishTicketKnowledgeRequest();
        broadenedReq.setTargetKnowledgeBaseId(200L);
        broadenedReq.setTitle("内部排障草稿");
        broadenedReq.setMarkdownContent("含内部备注的正文");
        broadenedReq.setIdempotencyKey("idem-broadened");
        broadenedReq.setPreviewToken(internalPreview.previewToken());

        StepVerifier.create(service.publishKnowledge(14L, 20L, true, broadenedReq))
                .expectErrorSatisfies(err -> {
                    assertTrue(err instanceof ResponseStatusException);
                    assertEquals(HttpStatus.CONFLICT, ((ResponseStatusException) err).getStatusCode());
                }).verify();

        verify(documentService, never()).createMarkdownDocumentTransactional(
                anyLong(), anyString(), anyString(), anyLong(), anyBoolean(), anyBoolean(), any(), any());
    }

    @Test
    void publishLocksTargetKbInTransactionAndAbortsIfScopeChangedDuringUpload() {
        SupportTicket closedTicket = ticket(19L, TicketStatus.CLOSED);
        KnowledgeBase internalKb = kb(200L, "内部排障笔记", "MAINTAINER_ONLY", 1L);
        KnowledgeBase changedToTeamKb = kb(200L, "内部排障笔记", "TEAM_ALL", 1L);

        when(ticketRepository.findById(19L)).thenReturn(Mono.just(closedTicket));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(200L, 20L, false, true, true))
                .thenReturn(Mono.just(internalKb));
        when(commentRepository.findAllByTicketId(19L)).thenReturn(Flux.empty());

        TicketKnowledgePreviewDto internalPreview = service.buildPreview(19L, 20L, true, 200L).block();
        assertNotNull(internalPreview);

        // 上传前仍是 MAINTAINER_ONLY，但进入最终事务锁行（FOR UPDATE）时已被改为 TEAM_ALL
        when(publicationRepository.findByIdempotencyKey("idem-toctou")).thenReturn(Mono.empty());
        when(knowledgeBaseRepository.lockActiveById(200L)).thenReturn(Mono.just(changedToTeamKb));
        when(documentService.createMarkdownDocumentTransactional(
                eq(200L), eq("内部草稿"), eq("# 内部内容"), eq(20L), eq(false), eq(true), any(), any()))
                .thenAnswer(inv -> {
                    Supplier<Mono<Void>> preCheck = inv.getArgument(6);
                    Function<DocumentService.CreatedMarkdownDocument, Mono<TicketKnowledgePublication>> cb = inv.getArgument(7);
                    return preCheck.get().then(Mono.defer(() -> cb.apply(
                            new DocumentService.CreatedMarkdownDocument(999L, 200L, 1L, "r1", "内部草稿", "内部草稿.md"))));
                });

        PublishTicketKnowledgeRequest req = new PublishTicketKnowledgeRequest();
        req.setTargetKnowledgeBaseId(200L);
        req.setTitle("内部草稿");
        req.setMarkdownContent("# 内部内容");
        req.setIdempotencyKey("idem-toctou");
        req.setPreviewToken(internalPreview.previewToken());

        StepVerifier.create(service.publishKnowledge(19L, 20L, true, req))
                .expectErrorSatisfies(err -> {
                    assertTrue(err instanceof ResponseStatusException);
                    assertEquals(HttpStatus.CONFLICT, ((ResponseStatusException) err).getStatusCode());
                })
                .verify();

        verify(knowledgeBaseRepository).lockActiveById(200L);
        verify(publicationRepository, never()).save(any());
        verify(eventRepository, never()).save(any());
    }

    @Test
    void publishWritesGenericTimelineEventWithoutDocumentTitle() {
        SupportTicket closedTicket = ticket(21L, TicketStatus.CLOSED);
        KnowledgeBase privateKb = kb(300L, "维护者私库", "PRIVATE", 20L);

        when(ticketRepository.findById(21L)).thenReturn(Mono.just(closedTicket));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(300L, 20L, false, true, true))
                .thenReturn(Mono.just(privateKb));
        when(commentRepository.findPublicByTicketId(21L)).thenReturn(Flux.empty());
        TicketKnowledgePreviewDto preview = service.buildPreview(21L, 20L, true, 300L).block();

        when(publicationRepository.findByIdempotencyKey("idem-event-note")).thenReturn(Mono.empty());
        when(knowledgeBaseRepository.lockActiveById(300L)).thenReturn(Mono.just(privateKb));
        when(documentService.createMarkdownDocumentTransactional(
                eq(300L), eq("绝对机密标题"), eq("# 正文"), eq(20L), eq(false), eq(true), any(), any()))
                .thenAnswer(inv -> {
                    Supplier<Mono<Void>> preCheck = inv.getArgument(6);
                    Function<DocumentService.CreatedMarkdownDocument, Mono<TicketKnowledgePublication>> cb = inv.getArgument(7);
                    return preCheck.get().then(Mono.defer(() -> cb.apply(
                            new DocumentService.CreatedMarkdownDocument(801L, 300L, 11L, "run-801", "绝对机密标题", "绝对机密标题.md"))));
                });
        when(publicationRepository.save(any(TicketKnowledgePublication.class))).thenAnswer(inv -> {
            TicketKnowledgePublication p = inv.getArgument(0);
            p.setId(55L);
            return Mono.just(p);
        });
        org.mockito.ArgumentCaptor<TicketEvent> eventCaptor = org.mockito.ArgumentCaptor.forClass(TicketEvent.class);
        when(eventRepository.save(eventCaptor.capture())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
        when(knowledgeBaseRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(privateKb));
        when(userRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(user(20L, "ops_bob")));
        when(documentService.getDocumentIngestionLifecycle(801L, 11L, "run-801"))
                .thenReturn(Mono.just(new DocumentService.DocumentIngestionLifecycle("INGESTING", null, 11L, "run-801")));

        PublishTicketKnowledgeRequest req = new PublishTicketKnowledgeRequest();
        req.setTargetKnowledgeBaseId(300L);
        req.setTitle("绝对机密标题");
        req.setMarkdownContent("# 正文");
        req.setIdempotencyKey("idem-event-note");
        req.setPreviewToken(preview.previewToken());

        StepVerifier.create(service.publishKnowledge(21L, 20L, true, req))
                .assertNext(dto -> assertEquals(55L, dto.id()))
                .verifyComplete();

        assertEquals("已发布知识条目", eventCaptor.getValue().getNote());
        assertFalse(eventCaptor.getValue().getNote().contains("绝对机密标题"));
    }

    @Test
    void publishKnowledgeIsIdempotentAndRejectsCrossTicketKeyReuse() {
        SupportTicket closedTicket = ticket(15L, TicketStatus.CLOSED);
        KnowledgeBase teamKb = kb(100L, "团队手册", "TEAM_ALL", 1L);

        when(ticketRepository.findById(15L)).thenReturn(Mono.just(closedTicket));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(100L, 20L, false, true, true))
                .thenReturn(Mono.just(teamKb));
        when(commentRepository.findPublicByTicketId(15L)).thenReturn(Flux.empty());
        TicketKnowledgePreviewDto preview15 = service.buildPreview(15L, 20L, true, 100L).block();

        TicketKnowledgePublication existing = new TicketKnowledgePublication();
        existing.setId(77L);
        existing.setTicketId(15L);
        existing.setIdempotencyKey("idem-same-ticket");
        existing.setTargetKnowledgeBaseId(100L);
        existing.setTargetVisibilityScope("TEAM_ALL");
        existing.setDocumentId(501L);
        existing.setVersionId(601L);
        existing.setRunId("run-1");
        existing.setTitle("客户端超时处理指南");
        existing.setPublisherId(20L);
        existing.setCreatedAt(LocalDateTime.now());
        existing.setUpdatedAt(LocalDateTime.now());

        when(publicationRepository.findByIdempotencyKey("idem-same-ticket")).thenReturn(Mono.just(existing));
        when(knowledgeBaseRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(teamKb));
        when(userRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(user(20L, "ops_bob")));
        when(documentService.getDocumentIngestionLifecycle(501L, 601L, "run-1"))
                .thenReturn(Mono.just(new DocumentService.DocumentIngestionLifecycle("ACTIVE", null, 601L, "run-1")));

        PublishTicketKnowledgeRequest req = new PublishTicketKnowledgeRequest();
        req.setTargetKnowledgeBaseId(100L);
        req.setTitle("客户端超时处理指南");
        req.setMarkdownContent("# 正文");
        req.setIdempotencyKey("idem-same-ticket");
        req.setPreviewToken(preview15.previewToken());

        StepVerifier.create(service.publishKnowledge(15L, 20L, true, req))
                .assertNext(dto -> {
                    assertEquals(77L, dto.id());
                    assertEquals(501L, dto.documentId());
                    assertEquals("ACTIVE", dto.ingestionStatus());
                })
                .verifyComplete();

        verify(documentService, never()).createMarkdownDocumentTransactional(
                anyLong(), anyString(), anyString(), anyLong(), anyBoolean(), anyBoolean(), any(), any());

        // Cross-ticket idempotency key reuse with ticket 16's own valid previewToken -> 409 CONFLICT
        SupportTicket otherTicket = ticket(16L, TicketStatus.CLOSED);
        when(ticketRepository.findById(16L)).thenReturn(Mono.just(otherTicket));
        when(commentRepository.findPublicByTicketId(16L)).thenReturn(Flux.empty());
        TicketKnowledgePreviewDto preview16 = service.buildPreview(16L, 20L, true, 100L).block();
        req.setPreviewToken(preview16.previewToken());

        StepVerifier.create(service.publishKnowledge(16L, 20L, true, req))
                .expectErrorSatisfies(err -> {
                    assertTrue(err instanceof ResponseStatusException);
                    assertEquals(HttpStatus.CONFLICT, ((ResponseStatusException) err).getStatusCode());
                }).verify();
    }

    @Test
    void publishKnowledgeUsesSingleAtomicTransactionAndRecoversOnDuplicateKeyRace() {
        SupportTicket closedTicket = ticket(18L, TicketStatus.CLOSED);
        KnowledgeBase teamKb = kb(100L, "团队手册", "TEAM_ALL", 1L);

        when(ticketRepository.findById(18L)).thenReturn(Mono.just(closedTicket));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(100L, 20L, false, true, true))
                .thenReturn(Mono.just(teamKb));
        when(commentRepository.findPublicByTicketId(18L)).thenReturn(Flux.empty());
        TicketKnowledgePreviewDto preview = service.buildPreview(18L, 20L, true, 100L).block();

        TicketKnowledgePublication winner = new TicketKnowledgePublication();
        winner.setId(88L);
        winner.setTicketId(18L);
        winner.setIdempotencyKey("idem-race");
        winner.setTargetKnowledgeBaseId(100L);
        winner.setTargetVisibilityScope("TEAM_ALL");
        winner.setDocumentId(700L);
        winner.setVersionId(800L);
        winner.setRunId("run-win");
        winner.setTitle("并发发布");
        winner.setPublisherId(20L);

        when(publicationRepository.findByIdempotencyKey("idem-race"))
                .thenReturn(Mono.empty())
                .thenReturn(Mono.just(winner));
        when(knowledgeBaseRepository.lockActiveById(100L)).thenReturn(Mono.just(teamKb));
        when(documentService.createMarkdownDocumentTransactional(
                eq(100L), eq("并发发布"), eq("# 内容"), eq(20L), eq(false), eq(true), any(), any()))
                .thenAnswer(inv -> {
                    Supplier<Mono<Void>> preCheck = inv.getArgument(6);
                    Function<DocumentService.CreatedMarkdownDocument, Mono<TicketKnowledgePublication>> cb = inv.getArgument(7);
                    return preCheck.get().then(Mono.defer(() -> cb.apply(
                            new DocumentService.CreatedMarkdownDocument(
                                    701L, 100L, 801L, "run-rolled-back", "并发发布", "并发发布.md"))));
                });
        when(publicationRepository.save(any(TicketKnowledgePublication.class)))
                .thenReturn(Mono.error(new DataIntegrityViolationException("uk_ticket_pub_idempotency")));
        when(knowledgeBaseRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(teamKb));
        when(userRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(user(20L, "ops_bob")));
        when(documentService.getDocumentIngestionLifecycle(700L, 800L, "run-win"))
                .thenReturn(Mono.just(new DocumentService.DocumentIngestionLifecycle("INGESTING", null, 800L, "run-win")));

        PublishTicketKnowledgeRequest req = new PublishTicketKnowledgeRequest();
        req.setTargetKnowledgeBaseId(100L);
        req.setTitle("并发发布");
        req.setMarkdownContent("# 内容");
        req.setIdempotencyKey("idem-race");
        req.setPreviewToken(preview.previewToken());

        StepVerifier.create(service.publishKnowledge(18L, 20L, true, req))
                .assertNext(dto -> {
                    assertEquals(88L, dto.id());
                    assertEquals(700L, dto.documentId());
                    assertEquals("INGESTING", dto.ingestionStatus());
                })
                .verifyComplete();
    }

    @Test
    void listPublicationsHidesOtherMaintainersPrivateKbAndMarksDeletedDocuments() {
        SupportTicket closedTicket = ticket(25L, TicketStatus.CLOSED);
        KnowledgeBase teamKb = kb(100L, "团队手册", "TEAM_ALL", 1L);
        KnowledgeBase privateKbOfAlice = kb(300L, "Alice 私库", "PRIVATE", 30L);

        TicketKnowledgePublication publicPub = new TicketKnowledgePublication();
        publicPub.setId(1L);
        publicPub.setTicketId(25L);
        publicPub.setTargetKnowledgeBaseId(100L);
        publicPub.setTargetVisibilityScope("TEAM_ALL");
        publicPub.setDocumentId(401L);
        publicPub.setTitle("公开手册条目");
        publicPub.setPublisherId(30L);

        TicketKnowledgePublication privatePub = new TicketKnowledgePublication();
        privatePub.setId(2L);
        privatePub.setTicketId(25L);
        privatePub.setTargetKnowledgeBaseId(300L);
        privatePub.setTargetVisibilityScope("PRIVATE");
        privatePub.setDocumentId(402L);
        privatePub.setTitle("私密文档标题-严禁泄露");
        privatePub.setPublisherId(30L);

        TicketKnowledgePublication deletedDocPub = new TicketKnowledgePublication();
        deletedDocPub.setId(3L);
        deletedDocPub.setTicketId(25L);
        deletedDocPub.setTargetKnowledgeBaseId(100L);
        deletedDocPub.setTargetVisibilityScope("TEAM_ALL");
        deletedDocPub.setDocumentId(null);
        deletedDocPub.setTitle("已删文档历史记录");
        deletedDocPub.setPublisherId(30L);

        when(ticketRepository.findById(25L)).thenReturn(Mono.just(closedTicket));
        when(publicationRepository.findByTicketIdOrderByCreatedAtDesc(25L))
                .thenReturn(Flux.just(publicPub, privatePub, deletedDocPub));
        when(knowledgeBaseRepository.findAllById(any(Iterable.class)))
                .thenReturn(Flux.just(teamKb, privateKbOfAlice));
        when(userRepository.findAllById(any(Iterable.class)))
                .thenReturn(Flux.just(user(30L, "alice")));
        when(documentService.getDocumentIngestionLifecycle(401L, null, null))
                .thenReturn(Mono.just(new DocumentService.DocumentIngestionLifecycle("ACTIVE", null, 10L, "r1")));

        // 另一位维护者 bob (userId=20) 查看列表：完全看不到 alice 私库条目，且能正常看到已删文档的历史状态
        StepVerifier.create(service.listPublications(25L, 20L, true).collectList())
                .assertNext(list -> {
                    assertEquals(2, list.size());
                    assertTrue(list.stream().noneMatch(p -> "私密文档标题-严禁泄露".equals(p.title())));
                    assertTrue(list.stream().noneMatch(p -> Long.valueOf(402L).equals(p.documentId())));
                    assertEquals("ACTIVE", list.get(0).ingestionStatus());
                    assertEquals("DELETED", list.get(1).ingestionStatus());
                    assertEquals("团队手册", list.get(1).targetKnowledgeBaseName());
                })
                .verifyComplete();

        // 对已删文档重试应返回 409 CONFLICT
        when(publicationRepository.findByIdAndTicketId(3L, 25L)).thenReturn(Mono.just(deletedDocPub));
        StepVerifier.create(service.retryPublication(25L, 3L, 20L, true))
                .expectErrorSatisfies(err -> {
                    assertTrue(err instanceof ResponseStatusException);
                    assertEquals(HttpStatus.CONFLICT, ((ResponseStatusException) err).getStatusCode());
                }).verify();
    }

    @Test
    void restrictingThenDeletingKnowledgeBaseDoesNotRestoreHistoricalAccess() {
        SupportTicket closedTicket = ticket(26L, TicketStatus.CLOSED);
        KnowledgeBase activeTeamKb = kb(100L, "现存团队库", "TEAM_ALL", 1L);

        TicketKnowledgePublication deletedTeamPub = new TicketKnowledgePublication();
        deletedTeamPub.setId(11L);
        deletedTeamPub.setTicketId(26L);
        deletedTeamPub.setIdempotencyKey("idem-deleted-kb");
        deletedTeamPub.setTargetKnowledgeBaseId(100L);
        deletedTeamPub.setTargetKnowledgeBaseName("原团队手册库");
        deletedTeamPub.setTargetVisibilityScope("TEAM_ALL");
        deletedTeamPub.setDocumentId(null);
        deletedTeamPub.setTitle("旧团队手册记录");
        deletedTeamPub.setPublisherId(30L);

        TicketKnowledgePublication deletedPrivatePubOfOther = new TicketKnowledgePublication();
        deletedPrivatePubOfOther.setId(12L);
        deletedPrivatePubOfOther.setTicketId(26L);
        deletedPrivatePubOfOther.setTargetKnowledgeBaseId(null);
        deletedPrivatePubOfOther.setTargetKnowledgeBaseName("Alice私库");
        deletedPrivatePubOfOther.setTargetVisibilityScope("PRIVATE");
        deletedPrivatePubOfOther.setDocumentId(null);
        deletedPrivatePubOfOther.setTitle("他人已删私库标题-不可见");
        deletedPrivatePubOfOther.setPublisherId(30L);

        when(ticketRepository.findById(26L)).thenReturn(Mono.just(closedTicket));
        when(publicationRepository.findByTicketIdOrderByCreatedAtDesc(26L))
                .thenReturn(Flux.just(deletedTeamPub, deletedPrivatePubOfOther));
        when(userRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(user(30L, "alice")));

        when(knowledgeBaseRepository.findAllById(any(Iterable.class)))
                .thenReturn(Flux.just(activeTeamKb), Flux.just(kb(100L, "已改为私有", "PRIVATE", 30L)));
        StepVerifier.create(service.listPublications(26L, 20L, true))
                .assertNext(dto -> assertEquals(11L, dto.id()))
                .verifyComplete();
        StepVerifier.create(service.listPublications(26L, 20L, true)).verifyComplete();
        deletedTeamPub.setTargetKnowledgeBaseId(null);
        StepVerifier.create(service.listPublications(26L, 20L, true)).verifyComplete();
        StepVerifier.create(service.listPublications(26L, 30L, true))
                .assertNext(dto -> assertEquals("原团队手册库（已删除）", dto.targetKnowledgeBaseName()))
                .assertNext(dto -> assertEquals("DELETED", dto.ingestionStatus()))
                .verifyComplete();

        when(knowledgeBaseService.getAuthorizedKnowledgeBase(100L, 20L, false, true, true))
                .thenReturn(Mono.just(activeTeamKb));
        when(commentRepository.findPublicByTicketId(26L)).thenReturn(Flux.empty());
        TicketKnowledgePreviewDto preview26 = service.buildPreview(26L, 20L, true, 100L).block();

        when(publicationRepository.findByIdempotencyKey("idem-deleted-kb")).thenReturn(Mono.just(deletedTeamPub));
        PublishTicketKnowledgeRequest replayReq = new PublishTicketKnowledgeRequest();
        replayReq.setTargetKnowledgeBaseId(100L);
        replayReq.setTitle("重试");
        replayReq.setMarkdownContent("# 正文");
        replayReq.setIdempotencyKey("idem-deleted-kb");
        replayReq.setPreviewToken(preview26.previewToken());

        StepVerifier.create(service.publishKnowledge(26L, 20L, true, replayReq))
                .expectErrorMatches(err -> err instanceof ResponseStatusException ex
                        && ex.getStatusCode().equals(HttpStatus.CONFLICT))
                .verify();
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(100L, 30L, false, true, true))
                .thenReturn(Mono.just(activeTeamKb));
        replayReq.setPreviewToken(service.buildPreview(26L, 30L, true, 100L).block().previewToken());
        StepVerifier.create(service.publishKnowledge(26L, 30L, true, replayReq))
                .assertNext(dto -> {
                    assertEquals(11L, dto.id());
                    assertEquals("DELETED", dto.ingestionStatus());
                    assertEquals("原团队手册库（已删除）", dto.targetKnowledgeBaseName());
                })
                .verifyComplete();
    }

    @Test
    void retryPublicationAllowsOnlyFailedStatusAndTriggersReparse() {
        TicketKnowledgePublication pub = new TicketKnowledgePublication();
        pub.setId(90L);
        pub.setTicketId(20L);
        pub.setTargetKnowledgeBaseId(100L);
        pub.setTargetVisibilityScope("TEAM_ALL");
        pub.setDocumentId(901L);
        pub.setVersionId(1001L);
        pub.setRunId("run-old");
        pub.setTitle("重试条目");
        pub.setPublisherId(20L);

        KnowledgeBase teamKb = kb(100L, "团队手册", "TEAM_ALL", 1L);
        when(publicationRepository.findByIdAndTicketId(90L, 20L)).thenReturn(Mono.just(pub));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(100L, 20L, false, true, true))
                .thenReturn(Mono.just(teamKb));

        // 1) ACTIVE -> 409 CONFLICT
        when(documentService.getDocumentIngestionLifecycle(901L, 1001L, "run-old"))
                .thenReturn(Mono.just(new DocumentService.DocumentIngestionLifecycle("ACTIVE", null, 1001L, "run-old")));

        StepVerifier.create(service.retryPublication(20L, 90L, 20L, true))
                .expectErrorSatisfies(err -> {
                    assertTrue(err instanceof ResponseStatusException);
                    assertEquals(HttpStatus.CONFLICT, ((ResponseStatusException) err).getStatusCode());
                }).verify();

        // 2) FAILED -> reparse + tracking update + INGESTING
        when(documentService.getDocumentIngestionLifecycle(eq(901L), any(), any()))
                .thenReturn(Mono.just(new DocumentService.DocumentIngestionLifecycle("FAILED", "embedding timeout", 1001L, "run-old")))
                .thenReturn(Mono.just(new DocumentService.DocumentIngestionLifecycle("INGESTING", null, 1002L, "run-new")))
                .thenReturn(Mono.just(new DocumentService.DocumentIngestionLifecycle("INGESTING", null, 1002L, "run-new")));
        when(documentService.reparseDocument(901L, 20L, false, true)).thenReturn(Mono.just(new DocumentDto()));
        when(publicationRepository.updateRunTracking(eq(90L), eq(1002L), eq("run-new"), any(LocalDateTime.class)))
                .thenReturn(Mono.just(1));
        when(knowledgeBaseRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(teamKb));
        when(userRepository.findAllById(any(Iterable.class))).thenReturn(Flux.just(user(20L, "ops_bob")));

        StepVerifier.create(service.retryPublication(20L, 90L, 20L, true))
                .assertNext(dto -> {
                    assertEquals("INGESTING", dto.ingestionStatus());
                    assertEquals("run-new", dto.runId());
                    assertEquals(1002L, dto.versionId());
                })
                .verifyComplete();

        verify(documentService).reparseDocument(901L, 20L, false, true);
    }

    private SupportTicket ticket(Long id, TicketStatus status) {
        SupportTicket t = new SupportTicket();
        t.setId(id);
        t.setTicketNo("TK-20261202-" + id);
        t.setTitle("测试工单-" + id);
        t.setDescription("工单现象描述");
        t.setStatus(status.name());
        t.setRequesterId(30L);
        t.setAssigneeId(20L);
        t.setVersion(2);
        return t;
    }

    private KnowledgeBase kb(Long id, String name, String scope, Long creatorId) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(id);
        kb.setName(name);
        kb.setVisibilityScope(scope);
        kb.setIsPublic("TEAM_ALL".equals(scope));
        kb.setCreatorId(creatorId);
        return kb;
    }

    private TicketComment comment(Long id, Long ticketId, Long authorId, TicketCommentVisibility vis, String content) {
        TicketComment c = new TicketComment();
        c.setId(id);
        c.setTicketId(ticketId);
        c.setAuthorId(authorId);
        c.setVisibility(vis.name());
        c.setContent(content);
        c.setCreatedAt(LocalDateTime.now());
        return c;
    }

    private User user(Long id, String username) {
        User u = new User();
        u.setUserId(id);
        u.setUsername(username);
        return u;
    }
}
