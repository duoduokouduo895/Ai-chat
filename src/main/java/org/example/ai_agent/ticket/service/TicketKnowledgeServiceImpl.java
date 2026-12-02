package org.example.ai_agent.ticket.service;

import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.chat.service.ChatRetrievalReader;
import org.example.ai_agent.document.service.DocumentService;
import org.example.ai_agent.knowledge.domain.KnowledgeVisibilityScope;
import org.example.ai_agent.knowledge.entity.KnowledgeBase;
import org.example.ai_agent.knowledge.repository.KnowledgeBaseRepository;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.example.ai_agent.ticket.domain.TicketCommentVisibility;
import org.example.ai_agent.ticket.domain.TicketEventType;
import org.example.ai_agent.ticket.domain.TicketKnowledgeDraftBuilder;
import org.example.ai_agent.ticket.domain.TicketStateMachine;
import org.example.ai_agent.ticket.domain.TicketStatus;
import org.example.ai_agent.ticket.dto.PublishTicketKnowledgeRequest;
import org.example.ai_agent.ticket.dto.TicketKnowledgePreviewDto;
import org.example.ai_agent.ticket.dto.TicketKnowledgePublicationDto;
import org.example.ai_agent.ticket.entity.SupportTicket;
import org.example.ai_agent.ticket.entity.TicketComment;
import org.example.ai_agent.ticket.entity.TicketEvent;
import org.example.ai_agent.ticket.entity.TicketKnowledgePublication;
import org.example.ai_agent.ticket.repository.SupportTicketRepository;
import org.example.ai_agent.ticket.repository.TicketCommentRepository;
import org.example.ai_agent.ticket.repository.TicketEventRepository;
import org.example.ai_agent.ticket.repository.TicketKnowledgePublicationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class TicketKnowledgeServiceImpl implements TicketKnowledgeService {

    private static final String LEGACY_DOCS_PREFIX = "已查阅参考手册：";
    private static final String LEGACY_AI_SUMMARY_PREFIX = "AI 助手建议摘要：";
    private static final String LEGACY_USER_SECTION_MARKER = "实际已尝试步骤与现象补充：";
    private static final long PREVIEW_TOKEN_TTL_SECONDS = Duration.ofHours(4).toSeconds();
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final SupportTicketRepository ticketRepository;
    private final TicketCommentRepository commentRepository;
    private final TicketEventRepository eventRepository;
    private final TicketKnowledgePublicationRepository publicationRepository;
    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final DocumentService documentService;
    private final UserRepository userRepository;
    private final ChatRetrievalReader retrievalReader;
    private final TransactionalOperator transactionalOperator;
    private final byte[] previewSigningKey;

    public TicketKnowledgeServiceImpl(SupportTicketRepository ticketRepository,
                                      TicketCommentRepository commentRepository,
                                      TicketEventRepository eventRepository,
                                      TicketKnowledgePublicationRepository publicationRepository,
                                      KnowledgeBaseService knowledgeBaseService,
                                      KnowledgeBaseRepository knowledgeBaseRepository,
                                      DocumentService documentService,
                                      UserRepository userRepository,
                                      ChatRetrievalReader retrievalReader,
                                      TransactionalOperator transactionalOperator) {
        this(ticketRepository, commentRepository, eventRepository, publicationRepository,
                knowledgeBaseService, knowledgeBaseRepository, documentService, userRepository,
                retrievalReader, transactionalOperator, "");
    }

    @Autowired
    public TicketKnowledgeServiceImpl(SupportTicketRepository ticketRepository,
                                      TicketCommentRepository commentRepository,
                                      TicketEventRepository eventRepository,
                                      TicketKnowledgePublicationRepository publicationRepository,
                                      KnowledgeBaseService knowledgeBaseService,
                                      KnowledgeBaseRepository knowledgeBaseRepository,
                                      DocumentService documentService,
                                      UserRepository userRepository,
                                      ChatRetrievalReader retrievalReader,
                                      TransactionalOperator transactionalOperator,
                                      @Value("${jwt.secret:}") String signingSecret) {
        this.ticketRepository = ticketRepository;
        this.commentRepository = commentRepository;
        this.eventRepository = eventRepository;
        this.publicationRepository = publicationRepository;
        this.knowledgeBaseService = knowledgeBaseService;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.documentService = documentService;
        this.userRepository = userRepository;
        this.retrievalReader = retrievalReader;
        this.transactionalOperator = transactionalOperator;
        this.previewSigningKey = deriveSigningKey(signingSecret);
    }

    @Override
    public Mono<TicketKnowledgePreviewDto> buildPreview(Long ticketId,
                                                        Long actorUserId,
                                                        boolean isMaintainer,
                                                        Long targetKnowledgeBaseId) {
        if (!isMaintainer) {
            return Mono.error(new SecurityException("仅维护者可以预览和发布工单知识回流"));
        }
        if (targetKnowledgeBaseId == null || targetKnowledgeBaseId <= 0) {
            return Mono.error(new IllegalArgumentException("请先选择有效的目标知识库"));
        }
        return requireTicket(ticketId)
                .flatMap(ticket -> assertCanPublish(ticket, true)
                        .then(Mono.defer(() -> knowledgeBaseService
                                .getAuthorizedKnowledgeBase(targetKnowledgeBaseId, actorUserId, false, true, true)
                                .flatMap(targetKb -> {
                                    KnowledgeVisibilityScope targetScope = KnowledgeVisibilityScope.resolve(
                                            targetKb.getVisibilityScope(), targetKb.getIsPublic());
                                    boolean includeInternal = TicketKnowledgeDraftBuilder.allowsInternalNotes(targetScope);
                                    // 目标为 TEAM_ALL 或 PRIVATE 时，SQL 层直接排除 INTERNAL 备注，绝不把内部笔记带入公开草稿
                                    Flux<TicketComment> commentsFlux = includeInternal
                                            ? commentRepository.findAllByTicketId(ticket.getId())
                                            : commentRepository.findPublicByTicketId(ticket.getId());

                                    // 共享草稿及所有回流草稿统一剔除早期自动带入的引用摘要，防止发布者私库或受限来源经草稿外泄
                                    String safeTriedSteps = resolveSafeTriedStepsForPreview(ticket.getTriedSteps());

                                    return commentsFlux.collectList()
                                            .flatMap(comments -> {
                                                Set<Long> authorIds = new LinkedHashSet<>();
                                                comments.forEach(c -> {
                                                    if (c.getAuthorId() != null) {
                                                        authorIds.add(c.getAuthorId());
                                                    }
                                                });
                                                return resolveUsernames(authorIds).map(names -> {
                                                    List<TicketKnowledgeDraftBuilder.CommentEntry> entries = comments.stream()
                                                            .map(c -> new TicketKnowledgeDraftBuilder.CommentEntry(
                                                                    names.getOrDefault(c.getAuthorId(), "团队成员"),
                                                                    parseCommentVisibility(c.getVisibility()),
                                                                    c.getContent()))
                                                            .toList();
                                                    String suggestedTitle = normalizeTitle(ticket.getTitle());
                                                    String markdown = TicketKnowledgeDraftBuilder.buildMarkdown(
                                                            ticket.getTicketNo(),
                                                            suggestedTitle,
                                                            ticket.getDescription(),
                                                            safeTriedSteps,
                                                            entries,
                                                            targetScope);
                                                    String previewToken = issuePreviewToken(
                                                            ticket.getId(), actorUserId, targetKb.getId(), targetScope);
                                                    return new TicketKnowledgePreviewDto(
                                                            ticket.getId(),
                                                            targetKb.getId(),
                                                            targetKb.getName(),
                                                            targetScope.name(),
                                                            includeInternal,
                                                            suggestedTitle,
                                                            markdown,
                                                            previewToken);
                                                });
                                            });
                                }))));
    }

    @Override
    public Mono<TicketKnowledgePublicationDto> publishKnowledge(Long ticketId,
                                                                Long actorUserId,
                                                                boolean isMaintainer,
                                                                PublishTicketKnowledgeRequest request) {
        if (!isMaintainer) {
            return Mono.error(new SecurityException("仅维护者可以发布工单知识回流"));
        }
        if (request == null || request.getTargetKnowledgeBaseId() == null || request.getTargetKnowledgeBaseId() <= 0) {
            return Mono.error(new IllegalArgumentException("请先选择有效的目标知识库"));
        }
        String idempotencyKey = request.getIdempotencyKey() == null ? "" : request.getIdempotencyKey().trim();
        String title = request.getTitle() == null ? "" : request.getTitle().trim();
        String markdownContent = request.getMarkdownContent() == null ? "" : request.getMarkdownContent();
        String previewToken = request.getPreviewToken() == null ? "" : request.getPreviewToken().trim();
        if (!StringUtils.hasText(idempotencyKey)) {
            return Mono.error(new IllegalArgumentException("缺少幂等键 idempotencyKey"));
        }
        if (!StringUtils.hasText(title)) {
            return Mono.error(new IllegalArgumentException("知识条目标题不能为空"));
        }
        if (!StringUtils.hasText(markdownContent)) {
            return Mono.error(new IllegalArgumentException("知识条目正文不能为空"));
        }
        if (!StringUtils.hasText(previewToken)) {
            return Mono.error(new ResponseStatusException(
                    HttpStatus.CONFLICT, "缺少预览校验凭证，请先选择目标知识库并重新预览"));
        }
        if (title.length() > 200) {
            title = title.substring(0, 200);
        }
        final String finalTitle = title;

        return requireTicket(ticketId)
                .flatMap(ticket -> assertCanPublish(ticket, true)
                        .then(Mono.defer(() -> knowledgeBaseService
                                .getAuthorizedKnowledgeBase(request.getTargetKnowledgeBaseId(), actorUserId, false, true, true)
                                .flatMap(targetKb -> {
                                    KnowledgeVisibilityScope liveScope = KnowledgeVisibilityScope.resolve(
                                            targetKb.getVisibilityScope(), targetKb.getIsPublic());
                                    verifyPreviewToken(previewToken, ticket.getId(), actorUserId, targetKb.getId(), liveScope);

                                    return publicationRepository.findByIdempotencyKey(idempotencyKey)
                                            .flatMap(existing -> verifyExistingIdempotentPublication(existing, ticket.getId(), actorUserId))
                                            .switchIfEmpty(Mono.defer(() -> createAndPersistPublicationAtomically(
                                                    ticket, targetKb, liveScope, actorUserId,
                                                    finalTitle, markdownContent, idempotencyKey, previewToken)));
                                }))));
    }

    @Override
    public Flux<TicketKnowledgePublicationDto> listPublications(Long ticketId,
                                                                Long actorUserId,
                                                                boolean isMaintainer) {
        if (!isMaintainer) {
            return Flux.error(new SecurityException("仅维护者可以查看工单知识回流记录"));
        }
        return requireTicket(ticketId)
                .thenMany(Flux.defer(() -> publicationRepository.findByTicketIdOrderByCreatedAtDesc(ticketId).collectList()
                        .flatMapMany(publications -> {
                            if (publications.isEmpty()) {
                                return Flux.empty();
                            }
                            Set<Long> kbIds = new LinkedHashSet<>();
                            Set<Long> publisherIds = new LinkedHashSet<>();
                            for (TicketKnowledgePublication pub : publications) {
                                if (pub.getTargetKnowledgeBaseId() != null) kbIds.add(pub.getTargetKnowledgeBaseId());
                                if (pub.getPublisherId() != null) publisherIds.add(pub.getPublisherId());
                            }
                            Mono<Map<Long, KnowledgeBase>> kbMapMono = resolveKnowledgeBases(kbIds);
                            Mono<Map<Long, String>> userMapMono = resolveUsernames(publisherIds);

                            return Mono.zip(kbMapMono, userMapMono)
                                    .flatMapMany(tuple -> {
                                        Map<Long, KnowledgeBase> kbMap = tuple.getT1();
                                        Map<Long, String> userMap = tuple.getT2();
                                        // 严格按当前查看者对目标知识库的读权限裁剪发布记录，彻底隐藏他人私库条目的标题/ID/入库错误
                                        List<TicketKnowledgePublication> visible = publications.stream()
                                                .filter(pub -> canViewPublication(
                                                        pub,
                                                        lookupKb(kbMap, pub.getTargetKnowledgeBaseId()),
                                                        actorUserId))
                                                .toList();
                                        return Flux.fromIterable(visible)
                                                .concatMap(pub -> toPublicationDto(pub, kbMap, userMap));
                                    });
                        })));
    }

    @Override
    public Mono<TicketKnowledgePublicationDto> retryPublication(Long ticketId,
                                                                Long publicationId,
                                                                Long actorUserId,
                                                                boolean isMaintainer) {
        if (!isMaintainer) {
            return Mono.error(new SecurityException("仅维护者可以重试知识回流入库"));
        }
        return publicationRepository.findByIdAndTicketId(publicationId, ticketId)
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "知识回流记录不存在")))
                .flatMap(pub -> {
                    if (pub.getDocumentId() == null || pub.getTargetKnowledgeBaseId() == null) {
                        return Mono.error(new ResponseStatusException(
                                HttpStatus.CONFLICT, "关联知识文档或目标知识库已被删除，无法重试入库"));
                    }
                    return knowledgeBaseService
                            .getAuthorizedKnowledgeBase(pub.getTargetKnowledgeBaseId(), actorUserId, false, true, true)
                            .then(Mono.defer(() -> documentService.getDocumentIngestionLifecycle(
                                    pub.getDocumentId(), pub.getVersionId(), pub.getRunId())))
                            .flatMap(lifecycle -> {
                                if (!"FAILED".equalsIgnoreCase(lifecycle.status())) {
                                    return Mono.error(new ResponseStatusException(
                                            HttpStatus.CONFLICT, "仅入库失败的知识条目允许重试"));
                                }
                                return documentService.reparseDocument(pub.getDocumentId(), actorUserId, false, true)
                                        .then(Mono.defer(() -> documentService.getDocumentIngestionLifecycle(
                                                pub.getDocumentId(), pub.getVersionId(), pub.getRunId())))
                                        .flatMap(refreshed -> {
                                            Mono<Void> updateMono = Mono.empty();
                                            if (refreshed.latestRunId() != null || refreshed.activeVersionId() != null) {
                                                pub.setRunId(refreshed.latestRunId() != null ? refreshed.latestRunId() : pub.getRunId());
                                                pub.setVersionId(refreshed.activeVersionId() != null ? refreshed.activeVersionId() : pub.getVersionId());
                                                pub.setUpdatedAt(LocalDateTime.now());
                                                updateMono = publicationRepository.updateRunTracking(
                                                        pub.getId(), pub.getVersionId(), pub.getRunId(), pub.getUpdatedAt()).then();
                                            }
                                            return updateMono.then(Mono.defer(() -> enrichSinglePublication(pub)));
                                        });
                            });
                });
    }

    /**
     * 在单一数据库事务内先锁定目标知识库（FOR UPDATE）并按最新可见范围复核预览凭证，
     * 再完成文档落库、计数更新、异步入库启动、发布记录落库和工单事件写入；
     * 若任一步骤失败或上传期间目标库范围被修改，整笔 R2DBC 事务原子回滚且自动清理已上传对象。
     */
    private Mono<TicketKnowledgePublicationDto> createAndPersistPublicationAtomically(SupportTicket ticket,
                                                                                      KnowledgeBase targetKb,
                                                                                      KnowledgeVisibilityScope targetScope,
                                                                                      Long actorUserId,
                                                                                      String title,
                                                                                      String markdownContent,
                                                                                      String idempotencyKey,
                                                                                      String previewToken) {
        AtomicReference<KnowledgeBase> lockedKbRef = new AtomicReference<>(targetKb);
        AtomicReference<KnowledgeVisibilityScope> lockedScopeRef = new AtomicReference<>(targetScope);

        return documentService.createMarkdownDocumentTransactional(
                        targetKb.getId(),
                        title,
                        markdownContent,
                        actorUserId,
                        false,
                        true,
                        () -> lockAndReverifyTargetKnowledgeBase(
                                targetKb.getId(), ticket.getId(), actorUserId, previewToken, lockedKbRef, lockedScopeRef),
                        created -> persistPublicationInCurrentTransaction(
                                ticket, lockedKbRef.get(), lockedScopeRef.get(), actorUserId, created, idempotencyKey))
                .flatMap(this::enrichSinglePublication)
                .onErrorResume(DataIntegrityViolationException.class, dupErr ->
                        publicationRepository.findByIdempotencyKey(idempotencyKey)
                                .flatMap(existing -> verifyExistingIdempotentPublication(existing, ticket.getId(), actorUserId))
                                .switchIfEmpty(Mono.error(dupErr)));
    }

    private Mono<Void> lockAndReverifyTargetKnowledgeBase(Long targetKnowledgeBaseId,
                                                          Long ticketId,
                                                          Long actorUserId,
                                                          String previewToken,
                                                          AtomicReference<KnowledgeBase> lockedKbRef,
                                                          AtomicReference<KnowledgeVisibilityScope> lockedScopeRef) {
        return knowledgeBaseRepository.lockActiveById(targetKnowledgeBaseId)
                .switchIfEmpty(Mono.error(new ResponseStatusException(
                        HttpStatus.CONFLICT, "目标知识库已不存在或正在删除，请重新选择后再发布")))
                .flatMap(lockedKb -> {
                    KnowledgeVisibilityScope lockedScope = KnowledgeVisibilityScope.resolve(
                            lockedKb.getVisibilityScope(), lockedKb.getIsPublic());
                    if (lockedScope == KnowledgeVisibilityScope.PRIVATE
                            && !Objects.equals(lockedKb.getCreatorId(), actorUserId)) {
                        return Mono.error(new SecurityException("当前用户无权写入该私有知识库"));
                    }
                    verifyPreviewToken(previewToken, ticketId, actorUserId, lockedKb.getId(), lockedScope);
                    lockedKbRef.set(lockedKb);
                    lockedScopeRef.set(lockedScope);
                    return Mono.empty();
                });
    }

    private Mono<TicketKnowledgePublication> persistPublicationInCurrentTransaction(
            SupportTicket ticket,
            KnowledgeBase targetKb,
            KnowledgeVisibilityScope targetScope,
            Long actorUserId,
            DocumentService.CreatedMarkdownDocument created,
            String idempotencyKey) {
        LocalDateTime now = LocalDateTime.now();
        TicketKnowledgePublication publication = new TicketKnowledgePublication();
        publication.setTicketId(ticket.getId());
        publication.setIdempotencyKey(idempotencyKey);
        publication.setTargetKnowledgeBaseId(created.knowledgeBaseId());
        publication.setTargetKnowledgeBaseName(truncate(targetKb.getName(), 120));
        publication.setTargetVisibilityScope(targetScope.name());
        publication.setDocumentId(created.documentId());
        publication.setVersionId(created.versionId());
        publication.setRunId(created.runId());
        publication.setTitle(created.title());
        publication.setPublisherId(actorUserId);
        publication.setCreatedAt(now);
        publication.setUpdatedAt(now);

        TicketEvent event = new TicketEvent();
        event.setTicketId(ticket.getId());
        event.setEventType(TicketEventType.KNOWLEDGE_PUBLISHED.name());
        event.setFromStatus(TicketStatus.CLOSED.name());
        event.setToStatus(TicketStatus.CLOSED.name());
        event.setOperatorId(actorUserId);
        // 时间线不记录文档标题，防止私库或内部排障笔记标题向普通提单人或其他维护者泄露
        event.setNote("已发布知识条目");
        event.setCreatedAt(now);

        return publicationRepository.save(publication)
                .flatMap(saved -> eventRepository.save(event).thenReturn(saved));
    }

    private Mono<TicketKnowledgePublicationDto> verifyExistingIdempotentPublication(TicketKnowledgePublication existing,
                                                                                   Long expectedTicketId,
                                                                                   Long viewerUserId) {
        if (!Objects.equals(existing.getTicketId(), expectedTicketId)) {
            return Mono.error(new ResponseStatusException(
                    HttpStatus.CONFLICT, "该幂等键已被其他工单使用，请刷新后重新生成"));
        }
        Mono<Map<Long, KnowledgeBase>> kbMapMono = existing.getTargetKnowledgeBaseId() == null
                ? Mono.just(Collections.emptyMap())
                : resolveKnowledgeBases(List.of(existing.getTargetKnowledgeBaseId()));
        return kbMapMono.flatMap(kbMap -> {
            KnowledgeBase kb = lookupKb(kbMap, existing.getTargetKnowledgeBaseId());
            if (!canViewPublication(existing, kb, viewerUserId)) {
                return Mono.error(new ResponseStatusException(
                        HttpStatus.CONFLICT, "该幂等键对应的发布记录不可访问，请重新预览生成"));
            }
            Mono<Map<Long, String>> userMapMono = existing.getPublisherId() == null
                    ? Mono.just(Collections.emptyMap())
                    : resolveUsernames(List.of(existing.getPublisherId()));
            return userMapMono.flatMap(userMap -> toPublicationDto(existing, kbMap, userMap));
        });
    }

    private Mono<TicketKnowledgePublicationDto> enrichSinglePublication(TicketKnowledgePublication pub) {
        Mono<Map<Long, KnowledgeBase>> kbMapMono = pub.getTargetKnowledgeBaseId() == null
                ? Mono.just(Collections.emptyMap())
                : resolveKnowledgeBases(List.of(pub.getTargetKnowledgeBaseId()));
        Mono<Map<Long, String>> userMapMono = pub.getPublisherId() == null
                ? Mono.just(Collections.emptyMap())
                : resolveUsernames(List.of(pub.getPublisherId()));
        return Mono.zip(kbMapMono, userMapMono)
                .flatMap(tuple -> toPublicationDto(pub, tuple.getT1(), tuple.getT2()));
    }

    private KnowledgeBase lookupKb(Map<Long, KnowledgeBase> kbMap, Long kbId) {
        if (kbId == null || kbMap == null || kbMap.isEmpty()) {
            return null;
        }
        return kbMap.get(kbId);
    }

    private Mono<TicketKnowledgePublicationDto> toPublicationDto(TicketKnowledgePublication pub,
                                                                 Map<Long, KnowledgeBase> kbMap,
                                                                 Map<Long, String> userMap) {
        KnowledgeBase kb = pub.getTargetKnowledgeBaseId() == null ? null : kbMap.get(pub.getTargetKnowledgeBaseId());
        KnowledgeVisibilityScope scope = resolvePublicationScope(pub, kb);
        String kbName;
        if (kb != null) {
            kbName = kb.getName();
        } else if (StringUtils.hasText(pub.getTargetKnowledgeBaseName())) {
            kbName = pub.getTargetKnowledgeBaseName() + "（已删除）";
        } else {
            kbName = "已删除知识库";
        }
        String scopeName = scope != null ? scope.name() : pub.getTargetVisibilityScope();

        Mono<DocumentService.DocumentIngestionLifecycle> lifecycleMono;
        if (pub.getDocumentId() == null) {
            lifecycleMono = Mono.just(new DocumentService.DocumentIngestionLifecycle(
                    "DELETED", "关联知识文档已被删除", pub.getVersionId(), pub.getRunId()));
        } else {
            lifecycleMono = documentService
                    .getDocumentIngestionLifecycle(pub.getDocumentId(), pub.getVersionId(), pub.getRunId())
                    .defaultIfEmpty(new DocumentService.DocumentIngestionLifecycle(
                            "INGESTING", null, pub.getVersionId(), pub.getRunId()));
        }

        return lifecycleMono.map(lifecycle -> new TicketKnowledgePublicationDto(
                pub.getId(),
                pub.getTicketId(),
                pub.getIdempotencyKey(),
                pub.getTargetKnowledgeBaseId(),
                kbName,
                scopeName,
                pub.getDocumentId(),
                lifecycle.activeVersionId() != null ? lifecycle.activeVersionId() : pub.getVersionId(),
                lifecycle.latestRunId() != null ? lifecycle.latestRunId() : pub.getRunId(),
                pub.getTitle(),
                pub.getPublisherId(),
                userMap.getOrDefault(pub.getPublisherId(), "维护者"),
                lifecycle.status(),
                lifecycle.errorMessage(),
                pub.getCreatedAt(),
                pub.getUpdatedAt()
        ));
    }

    private boolean canViewPublication(TicketKnowledgePublication pub, KnowledgeBase kb, Long viewerUserId) {
        if (viewerUserId == null) {
            return false;
        }
        // 删库后无法确认删除前的可见范围。发布时的范围只用于本人查看历史记录。
        if (kb == null) {
            return viewerUserId.equals(pub.getPublisherId());
        }
        KnowledgeVisibilityScope scope = KnowledgeVisibilityScope.resolve(kb.getVisibilityScope(), kb.getIsPublic());
        return scope == KnowledgeVisibilityScope.TEAM_ALL || scope == KnowledgeVisibilityScope.MAINTAINER_ONLY
                || viewerUserId.equals(kb.getCreatorId());
    }

    private KnowledgeVisibilityScope resolvePublicationScope(TicketKnowledgePublication pub, KnowledgeBase kb) {
        if (kb != null) {
            return KnowledgeVisibilityScope.resolve(kb.getVisibilityScope(), kb.getIsPublic());
        }
        return KnowledgeVisibilityScope.parse(pub.getTargetVisibilityScope())
                .orElse(KnowledgeVisibilityScope.PRIVATE);
    }

    /**
     * 知识回流草稿绝不复用早期工单自动复制进 tried_steps 的文档名/AI 回答摘要，
     * 统一仅保留成员手工补充部分，防止提单人或发布者的个人私库内容经由共享草稿外泄。
     */
    private static String resolveSafeTriedStepsForPreview(String triedSteps) {
        if (!hasLegacyAutoCopiedSummary(triedSteps)) {
            return triedSteps == null ? "" : triedSteps;
        }
        return extractUserAuthoredSectionOnly(triedSteps);
    }

    private static boolean hasLegacyAutoCopiedSummary(String triedSteps) {
        return StringUtils.hasText(triedSteps)
                && (triedSteps.contains(LEGACY_DOCS_PREFIX) || triedSteps.contains(LEGACY_AI_SUMMARY_PREFIX));
    }

    private static String extractUserAuthoredSectionOnly(String triedSteps) {
        if (!StringUtils.hasText(triedSteps)) {
            return "";
        }
        int markerIdx = triedSteps.indexOf(LEGACY_USER_SECTION_MARKER);
        if (markerIdx < 0) {
            return "";
        }
        return triedSteps.substring(markerIdx + LEGACY_USER_SECTION_MARKER.length()).trim();
    }

    private String issuePreviewToken(Long ticketId,
                                     Long actorUserId,
                                     Long targetKnowledgeBaseId,
                                     KnowledgeVisibilityScope targetScope) {
        long issuedAt = Instant.now().getEpochSecond();
        String payload = ticketId + ":" + actorUserId + ":" + targetKnowledgeBaseId + ":" + targetScope.name() + ":" + issuedAt;
        String encodedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signature = signHmac(encodedPayload);
        return encodedPayload + "." + signature;
    }

    private void verifyPreviewToken(String token,
                                    Long expectedTicketId,
                                    Long expectedActorUserId,
                                    Long expectedTargetKbId,
                                    KnowledgeVisibilityScope liveTargetScope) {
        String[] parts = token.split("\\.");
        if (parts.length != 2) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "预览校验凭证无效，请重新预览后再发布");
        }
        String encodedPayload = parts[0];
        String expectedSig = signHmac(encodedPayload);
        if (!MessageDigest.isEqual(
                expectedSig.getBytes(StandardCharsets.UTF_8),
                parts[1].getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "预览校验凭证已失效，请重新预览后再发布");
        }
        String decoded;
        try {
            decoded = new String(Base64.getUrlDecoder().decode(encodedPayload), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "预览校验凭证格式错误，请重新预览后再发布");
        }
        String[] fields = decoded.split(":");
        if (fields.length != 5) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "预览校验凭证格式错误，请重新预览后再发布");
        }
        try {
            long tokenTicketId = Long.parseLong(fields[0]);
            long tokenActorId = Long.parseLong(fields[1]);
            long tokenKbId = Long.parseLong(fields[2]);
            String tokenScope = fields[3];
            long issuedAt = Long.parseLong(fields[4]);

            long now = Instant.now().getEpochSecond();
            if (now - issuedAt > PREVIEW_TOKEN_TTL_SECONDS || issuedAt - now > 300) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "预览草稿已过期，请重新预览后再发布");
            }
            if (tokenTicketId != expectedTicketId || tokenActorId != expectedActorUserId) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "预览草稿与当前工单或操作人不一致，请重新预览");
            }
            if (tokenKbId != expectedTargetKbId) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "目标知识库已切换，请重新预览目标库草稿后再发布");
            }
            if (!liveTargetScope.name().equals(tokenScope)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "目标知识库可见范围已变更，请重新预览后再发布");
            }
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "预览校验凭证解析失败，请重新预览后再发布");
        }
    }

    private String signHmac(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(previewSigningKey, HMAC_ALGORITHM));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("预览凭证签名失败", e);
        }
    }

    private static byte[] deriveSigningKey(String configuredSecret) {
        if (StringUtils.hasText(configuredSecret)) {
            return ("ticket-kb-preview:" + configuredSecret.trim()).getBytes(StandardCharsets.UTF_8);
        }
        byte[] randomKey = new byte[32];
        new SecureRandom().nextBytes(randomKey);
        return randomKey;
    }

    private Mono<SupportTicket> requireTicket(Long ticketId) {
        if (ticketId == null || ticketId <= 0) {
            return Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "工单不存在"));
        }
        return ticketRepository.findById(ticketId)
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "工单不存在")));
    }

    private Mono<Void> assertCanPublish(SupportTicket ticket, boolean isMaintainer) {
        try {
            TicketStatus status = TicketStatus.parse(ticket.getStatus()).orElse(TicketStatus.OPEN);
            TicketStateMachine.assertCanPublishKnowledge(status, isMaintainer);
            return Mono.empty();
        } catch (IllegalStateException conflict) {
            return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, conflict.getMessage()));
        } catch (SecurityException denied) {
            return Mono.error(denied);
        }
    }

    private TicketCommentVisibility parseCommentVisibility(String stored) {
        if (TicketCommentVisibility.INTERNAL.name().equalsIgnoreCase(stored)) {
            return TicketCommentVisibility.INTERNAL;
        }
        return TicketCommentVisibility.PUBLIC;
    }

    private String normalizeTitle(String title) {
        if (!StringUtils.hasText(title)) {
            return "故障排查记录";
        }
        String trimmed = title.trim();
        return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
    }

    private String truncate(String text, int maxLen) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }

    private Mono<Map<Long, KnowledgeBase>> resolveKnowledgeBases(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Mono.just(Collections.emptyMap());
        }
        return knowledgeBaseRepository.findAllById(ids)
                .collectList()
                .map(list -> {
                    Map<Long, KnowledgeBase> map = new HashMap<>();
                    for (KnowledgeBase kb : list) {
                        map.put(kb.getId(), kb);
                    }
                    return map;
                });
    }

    private Mono<Map<Long, String>> resolveUsernames(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Mono.just(Collections.emptyMap());
        }
        return userRepository.findAllById(userIds)
                .collectList()
                .map(users -> {
                    Map<Long, String> map = new HashMap<>();
                    for (User user : users) {
                        String display = StringUtils.hasText(user.getUsername()) ? user.getUsername() : ("用户#" + user.getUserId());
                        map.put(user.getUserId(), display);
                    }
                    return map;
                });
    }
}
