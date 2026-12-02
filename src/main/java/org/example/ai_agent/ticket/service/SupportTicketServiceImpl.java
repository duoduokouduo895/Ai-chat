package org.example.ai_agent.ticket.service;

import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.service.TeamRoleService;
import org.example.ai_agent.chat.entity.ChatTurnRow;
import org.example.ai_agent.chat.entity.Message;
import org.example.ai_agent.chat.repository.ChatTurnRepository;
import org.example.ai_agent.chat.repository.MessageRepository;
import org.example.ai_agent.chat.service.ChatRetrievalReader;
import org.example.ai_agent.common.domain.TeamRole;
import org.example.ai_agent.ticket.domain.TicketCommentVisibility;
import org.example.ai_agent.ticket.domain.TicketEventType;
import org.example.ai_agent.ticket.domain.TicketStateMachine;
import org.example.ai_agent.ticket.domain.TicketStatus;
import org.example.ai_agent.ticket.dto.CreateTicketRequest;
import org.example.ai_agent.ticket.dto.TicketActionRequests;
import org.example.ai_agent.ticket.dto.TicketCommentDto;
import org.example.ai_agent.ticket.dto.TicketDetailDto;
import org.example.ai_agent.ticket.dto.TicketDraftDto;
import org.example.ai_agent.ticket.dto.TicketEventDto;
import org.example.ai_agent.ticket.dto.TicketPageDto;
import org.example.ai_agent.ticket.dto.TicketSummaryDto;
import org.example.ai_agent.ticket.entity.SupportTicket;
import org.example.ai_agent.ticket.entity.TicketComment;
import org.example.ai_agent.ticket.entity.TicketEvent;
import org.example.ai_agent.ticket.repository.SupportTicketRepository;
import org.example.ai_agent.ticket.repository.TicketCommentRepository;
import org.example.ai_agent.ticket.repository.TicketEventRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
public class SupportTicketServiceImpl implements SupportTicketService {

    private static final DateTimeFormatter TICKET_DATE_FMT = DateTimeFormatter.BASIC_ISO_DATE;
    private static final String LEGACY_DOCS_PREFIX = "已查阅参考手册：";
    private static final String LEGACY_AI_SUMMARY_PREFIX = "AI 助手建议摘要：";
    private static final String LEGACY_USER_SECTION_MARKER = "实际已尝试步骤与现象补充：";
    public static final String REDACTED_LEGACY_SUMMARY_PLACEHOLDER = "（系统早期自动带入的参考摘要因当前权限限制已隐藏）";

    private final SupportTicketRepository ticketRepository;
    private final TicketCommentRepository commentRepository;
    private final TicketEventRepository eventRepository;
    private final ChatTurnRepository chatTurnRepository;
    private final MessageRepository messageRepository;
    private final UserRepository userRepository;
    private final ChatRetrievalReader retrievalReader;
    private final TransactionalOperator transactionalOperator;
    private final TeamRoleService teamRoleService;

    public SupportTicketServiceImpl(SupportTicketRepository ticketRepository,
                                    TicketCommentRepository commentRepository,
                                    TicketEventRepository eventRepository,
                                    ChatTurnRepository chatTurnRepository,
                                    MessageRepository messageRepository,
                                    UserRepository userRepository,
                                    ChatRetrievalReader retrievalReader,
                                    TransactionalOperator transactionalOperator) {
        this(ticketRepository, commentRepository, eventRepository, chatTurnRepository,
                messageRepository, userRepository, retrievalReader, transactionalOperator, (TeamRoleService) null);
    }

    @Autowired
    public SupportTicketServiceImpl(SupportTicketRepository ticketRepository,
                                    TicketCommentRepository commentRepository,
                                    TicketEventRepository eventRepository,
                                    ChatTurnRepository chatTurnRepository,
                                    MessageRepository messageRepository,
                                    UserRepository userRepository,
                                    ChatRetrievalReader retrievalReader,
                                    TransactionalOperator transactionalOperator,
                                    ObjectProvider<TeamRoleService> teamRoleServiceProvider) {
        this(ticketRepository, commentRepository, eventRepository, chatTurnRepository,
                messageRepository, userRepository, retrievalReader, transactionalOperator,
                teamRoleServiceProvider != null ? teamRoleServiceProvider.getIfAvailable() : null);
    }

    public SupportTicketServiceImpl(SupportTicketRepository ticketRepository,
                                    TicketCommentRepository commentRepository,
                                    TicketEventRepository eventRepository,
                                    ChatTurnRepository chatTurnRepository,
                                    MessageRepository messageRepository,
                                    UserRepository userRepository,
                                    ChatRetrievalReader retrievalReader,
                                    TransactionalOperator transactionalOperator,
                                    TeamRoleService teamRoleService) {
        this.ticketRepository = ticketRepository;
        this.commentRepository = commentRepository;
        this.eventRepository = eventRepository;
        this.chatTurnRepository = chatTurnRepository;
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.retrievalReader = retrievalReader;
        this.transactionalOperator = transactionalOperator;
        this.teamRoleService = teamRoleService;
    }

    @Override
    public Mono<TicketDraftDto> buildDraftFromTurn(Long actorUserId, boolean isMaintainer,
                                                   Long conversationId, String turnId) {
        if (!StringUtils.hasText(turnId)) {
            return Mono.error(new IllegalArgumentException("轮次ID不能为空"));
        }
        String normalizedTurnId = turnId.trim();
        return loadOwnedTurnForTicket(actorUserId, isMaintainer, conversationId, normalizedTurnId)
                .flatMap(turn -> {
                    Mono<Message> userMsgMono = turn.getUserMessageId() == null
                            ? Mono.empty()
                            : messageRepository.findById(turn.getUserMessageId());
                    Mono<CitationResolution> citationsMono =
                            resolveCitations(turn.getRetrievalJson(), actorUserId, isMaintainer);
                    Mono<SupportTicket> existingMono = ticketRepository.findBySourceTurn(
                            actorUserId, turn.getConversationId(), turn.getId());

                    return Mono.zip(
                            userMsgMono.map(Message::getContent).defaultIfEmpty(""),
                            citationsMono,
                            existingMono.map(java.util.Optional::of).defaultIfEmpty(java.util.Optional.empty())
                    ).map(tuple -> {
                        String question = tuple.getT1().trim();
                        List<ChatRetrievalReader.SourceView> citations = tuple.getT2().sources();
                        SupportTicket existing = tuple.getT3().orElse(null);

                        // “已尝试步骤”仅保存成员主动填写的文本，不再把文档名或 AI 回答正文复制进普通字段，
                        // 避免跨角色泄露私库摘要或在提单人降权后读回内部笔记内容。
                        return new TicketDraftDto(
                                suggestTitle(question),
                                question,
                                "",
                                turn.getConversationId(),
                                turn.getId(),
                                citations,
                                existing != null ? existing.getId() : null,
                                existing != null ? existing.getTicketNo() : null
                        );
                    });
                });
    }

    @Override
    public Mono<TicketDetailDto> createTicket(Long actorUserId, boolean isMaintainer, CreateTicketRequest request) {
        String title = request.getTitle().trim();
        String description = request.getDescription().trim();
        String triedSteps = StringUtils.hasText(request.getTriedSteps()) ? request.getTriedSteps().trim() : null;
        String turnId = StringUtils.hasText(request.getSourceTurnId()) ? request.getSourceTurnId().trim() : null;

        if (turnId == null) {
            return persistNewTicket(actorUserId, title, description, triedSteps, null, null, null)
                    .flatMap(saved -> assembleDetail(saved, actorUserId, isMaintainer));
        }

        return loadOwnedTurnForTicket(actorUserId, isMaintainer, request.getSourceConversationId(), turnId)
                .flatMap(turn -> ticketRepository.findBySourceTurn(actorUserId, turn.getConversationId(), turn.getId())
                        .flatMap(existing -> assembleDetail(existing, actorUserId, isMaintainer))
                        .switchIfEmpty(Mono.defer(() -> persistNewTicket(
                                actorUserId,
                                title,
                                description,
                                triedSteps,
                                turn.getConversationId(),
                                turn.getId(),
                                turn.getRetrievalJson())
                                .onErrorResume(DataIntegrityViolationException.class, duplicate ->
                                        ticketRepository.findBySourceTurn(actorUserId, turn.getConversationId(), turn.getId())
                                                .switchIfEmpty(Mono.error(duplicate)))
                                .flatMap(saved -> assembleDetail(saved, actorUserId, isMaintainer)))));
    }

    @Override
    public Mono<TicketPageDto> listTickets(Long actorUserId, boolean isMaintainer,
                                           String scope, String status, Integer page, Integer size) {
        String normalizedScope = StringUtils.hasText(scope) ? scope.trim().toLowerCase(Locale.ROOT) : "mine";
        int finalPage = page != null && page >= 0 ? page : 0;
        int finalSize = size != null && size > 0 && size <= 100 ? size : 20;
        long offset = (long) finalPage * finalSize;

        String normalizedStatus = null;
        if (StringUtils.hasText(status)) {
            normalizedStatus = TicketStatus.parse(status)
                    .orElseThrow(() -> new IllegalArgumentException("无效的工单状态: " + status))
                    .name();
        }

        if (!"mine".equals(normalizedScope) && !isMaintainer) {
            return Mono.error(new SecurityException("仅维护者可查看待办队列与团队工单"));
        }

        final String finalStatus = normalizedStatus;
        Flux<SupportTicket> rowsFlux;
        Mono<Long> countMono;
        switch (normalizedScope) {
            case "mine" -> {
                rowsFlux = ticketRepository.findByRequester(actorUserId, finalStatus, finalSize, offset);
                countMono = ticketRepository.countByRequester(actorUserId, finalStatus);
            }
            case "queue" -> {
                rowsFlux = ticketRepository.findOpenQueue(finalSize, offset);
                countMono = ticketRepository.countOpenQueue();
            }
            case "assigned" -> {
                rowsFlux = ticketRepository.findByAssignee(actorUserId, finalStatus, finalSize, offset);
                countMono = ticketRepository.countByAssignee(actorUserId, finalStatus);
            }
            case "all" -> {
                rowsFlux = ticketRepository.findAllFiltered(finalStatus, finalSize, offset);
                countMono = ticketRepository.countAllFiltered(finalStatus);
            }
            default -> {
                return Mono.error(new IllegalArgumentException("不支持的工单视图范围: " + normalizedScope));
            }
        }

        return Mono.zip(rowsFlux.collectList(), countMono)
                .flatMap(tuple -> {
                    List<SupportTicket> tickets = tuple.getT1();
                    long total = tuple.getT2();
                    Set<Long> userIds = new LinkedHashSet<>();
                    Set<Long> assigneeIds = new LinkedHashSet<>();
                    for (SupportTicket t : tickets) {
                        if (t.getRequesterId() != null) userIds.add(t.getRequesterId());
                        if (t.getAssigneeId() != null) {
                            userIds.add(t.getAssigneeId());
                            assigneeIds.add(t.getAssigneeId());
                        }
                    }
                    return Mono.zip(resolveUsernames(userIds), resolveActiveMaintainers(assigneeIds))
                            .map(resolved -> new TicketPageDto(
                                    tickets.stream().map(t -> toSummary(t, resolved.getT1(), resolved.getT2())).toList(),
                                    total,
                                    finalPage,
                                    finalSize));
                });
    }

    @Override
    public Mono<TicketDetailDto> getTicketDetail(Long ticketId, Long actorUserId, boolean isMaintainer) {
        return requireTicket(ticketId)
                .flatMap(ticket -> {
                    TicketStateMachine.assertCanView(actorUserId, ticket.getRequesterId(), isMaintainer);
                    return assembleDetail(ticket, actorUserId, isMaintainer);
                });
    }

    @Override
    public Mono<TicketDetailDto> claimTicket(Long ticketId, Long actorUserId, boolean isMaintainer,
                                             Integer expectedVersion) {
        if (!isMaintainer) {
            return Mono.error(new SecurityException("仅维护者可以接单处理工单"));
        }
        return requireTicket(ticketId)
                .flatMap(ticket -> {
                    TicketStatus current = parseStatus(ticket);
                    try {
                        TicketStateMachine.assertCanClaim(current, ticket.getAssigneeId(), true);
                    } catch (IllegalStateException conflict) {
                        return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, conflict.getMessage()));
                    }
                    int versionToMatch = expectedVersion != null
                            ? expectedVersion
                            : (ticket.getVersion() != null ? ticket.getVersion() : 0);

                    return transactionalOperator.transactional(
                            ticketRepository.claimOptimistically(ticketId, actorUserId, versionToMatch)
                                    .flatMap(updated -> {
                                        if (updated == null || updated == 0) {
                                            return Mono.error(new ResponseStatusException(
                                                    HttpStatus.CONFLICT, "该工单已被其他维护者接单或状态已变更，请刷新后重试"));
                                        }
                                        return saveEvent(ticketId, TicketEventType.CLAIMED,
                                                TicketStatus.OPEN, TicketStatus.IN_PROGRESS, actorUserId, null);
                                    })
                    ).then(Mono.defer(() -> getTicketDetail(ticketId, actorUserId, true)));
                });
    }

    @Override
    public Mono<TicketDetailDto> takeoverTicket(Long ticketId, Long actorUserId, boolean isMaintainer,
                                                Integer expectedVersion) {
        if (!isMaintainer) {
            return Mono.error(new SecurityException("仅维护者可以接管处理中工单"));
        }
        return requireTicket(ticketId)
                .flatMap(ticket -> isActiveMaintainer(ticket.getAssigneeId())
                        .flatMap(assigneeActive -> {
                            TicketStatus current = parseStatus(ticket);
                            try {
                                TicketStateMachine.assertCanTakeOver(
                                        current, actorUserId, ticket.getAssigneeId(), true, assigneeActive);
                            } catch (IllegalStateException conflict) {
                                return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, conflict.getMessage()));
                            }
                            int versionToMatch = expectedVersion != null
                                    ? expectedVersion
                                    : (ticket.getVersion() != null ? ticket.getVersion() : 0);
                            Long previousAssigneeId = ticket.getAssigneeId();
                            String note = previousAssigneeId == null
                                    ? "工单无有效负责人，已由新维护者接管"
                                    : "原接单维护者(#" + previousAssigneeId + ")已无维护者权限，已由新维护者接管";

                            return transactionalOperator.transactional(
                                    ticketRepository.takeoverOptimistically(ticketId, actorUserId, versionToMatch)
                                            .flatMap(updated -> {
                                                if (updated == null || updated == 0) {
                                                    return Mono.error(new ResponseStatusException(
                                                            HttpStatus.CONFLICT, "该工单已被其他维护者接管或状态已变更，请刷新后重试"));
                                                }
                                                return saveEvent(ticketId, TicketEventType.TAKEN_OVER,
                                                        TicketStatus.IN_PROGRESS, TicketStatus.IN_PROGRESS,
                                                        actorUserId, note);
                                            })
                            ).then(Mono.defer(() -> getTicketDetail(ticketId, actorUserId, true)));
                        }));
    }

    @Override
    public Mono<TicketCommentDto> addComment(Long ticketId, Long actorUserId, boolean isMaintainer,
                                             TicketActionRequests.CommentRequest request) {
        if (ticketId == null || ticketId <= 0) {
            return Mono.error(new IllegalArgumentException("工单ID必须为正数"));
        }
        TicketCommentVisibility visibility = TicketCommentVisibility.parse(
                        StringUtils.hasText(request.getVisibility()) ? request.getVisibility() : "PUBLIC")
                .orElseThrow(() -> new IllegalArgumentException("无效的回复可见性: " + request.getVisibility()));
        String content = request.getContent().trim();

        // 在同一事务内先 FOR UPDATE 锁定工单行并复核状态，避免与并发确认关闭（CLOSED）发生竞态写入。
        return transactionalOperator.transactional(
                ticketRepository.lockById(ticketId)
                        .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "工单不存在")))
                        .flatMap(ticket -> {
                            TicketStatus current = parseStatus(ticket);
                            try {
                                TicketStateMachine.assertCanComment(
                                        current, actorUserId, ticket.getRequesterId(), isMaintainer, visibility);
                            } catch (IllegalStateException conflict) {
                                return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, conflict.getMessage()));
                            }

                            TicketComment comment = new TicketComment();
                            comment.setTicketId(ticketId);
                            comment.setAuthorId(actorUserId);
                            comment.setVisibility(visibility.name());
                            comment.setContent(content);
                            comment.setCreatedAt(LocalDateTime.now());

                            return commentRepository.save(comment)
                                    .flatMap(saved -> ticketRepository.touchUpdatedAt(ticketId).thenReturn(saved));
                        })
        ).flatMap(saved -> resolveUsernames(Set.of(actorUserId))
                .map(names -> toCommentDto(saved, names)));
    }

    @Override
    public Mono<TicketDetailDto> markPendingConfirmation(Long ticketId, Long actorUserId, boolean isMaintainer,
                                                         TicketActionRequests.MarkPendingRequest request) {
        return requireTicket(ticketId)
                .flatMap(ticket -> {
                    TicketStatus current = parseStatus(ticket);
                    try {
                        TicketStateMachine.assertCanMarkPendingConfirmation(
                                current, actorUserId, ticket.getAssigneeId(), isMaintainer);
                    } catch (IllegalStateException conflict) {
                        return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, conflict.getMessage()));
                    }

                    int expectedVersion = ticket.getVersion() != null ? ticket.getVersion() : 0;
                    String summary = request != null && StringUtils.hasText(request.getResolutionSummary())
                            ? request.getResolutionSummary().trim()
                            : null;
                    String note = request != null && StringUtils.hasText(request.getNote())
                            ? request.getNote().trim()
                            : (summary != null ? truncate(summary, 200) : null);

                    return transactionalOperator.transactional(
                            ticketRepository.transitionStatus(
                                            ticketId, TicketStatus.IN_PROGRESS.name(),
                                            TicketStatus.PENDING_CONFIRMATION.name(), expectedVersion)
                                    .flatMap(updated -> {
                                        if (updated == null || updated == 0) {
                                            return Mono.error(new ResponseStatusException(
                                                    HttpStatus.CONFLICT, "工单状态已发生变化，请刷新后重试"));
                                        }
                                        Mono<Void> commentStep = summary == null
                                                ? Mono.empty()
                                                : savePublicComment(ticketId, actorUserId, summary).then();
                                        return commentStep.then(saveEvent(
                                                ticketId,
                                                TicketEventType.MARKED_PENDING_CONFIRMATION,
                                                TicketStatus.IN_PROGRESS,
                                                TicketStatus.PENDING_CONFIRMATION,
                                                actorUserId,
                                                note));
                                    })
                    ).then(Mono.defer(() -> getTicketDetail(ticketId, actorUserId, isMaintainer)));
                });
    }

    @Override
    public Mono<TicketDetailDto> confirmClose(Long ticketId, Long actorUserId, boolean isMaintainer,
                                              TicketActionRequests.ConfirmCloseRequest request) {
        return requireTicket(ticketId)
                .flatMap(ticket -> {
                    TicketStatus current = parseStatus(ticket);
                    try {
                        TicketStateMachine.assertCanConfirmClose(current, actorUserId, ticket.getRequesterId());
                    } catch (IllegalStateException conflict) {
                        return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, conflict.getMessage()));
                    }

                    int expectedVersion = ticket.getVersion() != null ? ticket.getVersion() : 0;
                    String note = request != null && StringUtils.hasText(request.getNote())
                            ? request.getNote().trim()
                            : null;

                    return transactionalOperator.transactional(
                            ticketRepository.transitionStatus(
                                            ticketId, TicketStatus.PENDING_CONFIRMATION.name(),
                                            TicketStatus.CLOSED.name(), expectedVersion)
                                    .flatMap(updated -> {
                                        if (updated == null || updated == 0) {
                                            return Mono.error(new ResponseStatusException(
                                                    HttpStatus.CONFLICT, "工单状态已发生变化，请刷新后重试"));
                                        }
                                        return saveEvent(
                                                ticketId,
                                                TicketEventType.CONFIRMED_CLOSED,
                                                TicketStatus.PENDING_CONFIRMATION,
                                                TicketStatus.CLOSED,
                                                actorUserId,
                                                note);
                                    })
                    ).then(Mono.defer(() -> getTicketDetail(ticketId, actorUserId, isMaintainer)));
                });
    }

    @Override
    public Mono<TicketDetailDto> reopenTicket(Long ticketId, Long actorUserId, boolean isMaintainer,
                                              TicketActionRequests.ReopenRequest request) {
        String reason = request.getReason().trim();
        return requireTicket(ticketId)
                .flatMap(ticket -> {
                    TicketStatus current = parseStatus(ticket);
                    try {
                        TicketStateMachine.assertCanReopen(current, actorUserId, ticket.getRequesterId());
                    } catch (IllegalStateException conflict) {
                        return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT, conflict.getMessage()));
                    }

                    int expectedVersion = ticket.getVersion() != null ? ticket.getVersion() : 0;
                    return transactionalOperator.transactional(
                            ticketRepository.transitionStatus(
                                            ticketId, TicketStatus.PENDING_CONFIRMATION.name(),
                                            TicketStatus.IN_PROGRESS.name(), expectedVersion)
                                    .flatMap(updated -> {
                                        if (updated == null || updated == 0) {
                                            return Mono.error(new ResponseStatusException(
                                                    HttpStatus.CONFLICT, "工单状态已发生变化，请刷新后重试"));
                                        }
                                        return savePublicComment(ticketId, actorUserId, reason)
                                                .then(saveEvent(
                                                        ticketId,
                                                        TicketEventType.REOPENED_BY_REQUESTER,
                                                        TicketStatus.PENDING_CONFIRMATION,
                                                        TicketStatus.IN_PROGRESS,
                                                        actorUserId,
                                                        truncate(reason, 200)));
                                    })
                    ).then(Mono.defer(() -> getTicketDetail(ticketId, actorUserId, isMaintainer)));
                });
    }

    private Mono<ChatTurnRow> loadOwnedTurnForTicket(Long actorUserId, boolean isMaintainer,
                                                     Long expectedConversationId, String turnId) {
        return chatTurnRepository.findCompletedByIdAndActor(turnId, "USER", actorUserId)
                .switchIfEmpty(Mono.error(new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "未找到属于当前账号的已完成对话轮次")))
                .flatMap(turn -> {
                    if (expectedConversationId != null && !Objects.equals(expectedConversationId, turn.getConversationId())) {
                        return Mono.error(new SecurityException("对话轮次与会话归属不匹配"));
                    }
                    if (retrievalReader == null) {
                        return Mono.just(turn);
                    }
                    Mono<ChatRetrievalReader.ConversationAccessSummary> rawAccess =
                            retrievalReader.inspectConversationAccess(
                                    turn.getConversationId(), actorUserId, false, isMaintainer);
                    Mono<ChatRetrievalReader.ConversationAccessSummary> accessMono = rawAccess == null
                            ? Mono.just(ChatRetrievalReader.ConversationAccessSummary.EMPTY)
                            : rawAccess.defaultIfEmpty(ChatRetrievalReader.ConversationAccessSummary.EMPTY);
                    return accessMono.flatMap(access -> {
                        if (access.restrictedTurnIds().contains(turn.getId())) {
                            return Mono.error(new SecurityException("该轮回答引用了当前不可用的受限来源，无法直接转单"));
                        }
                        return Mono.just(turn);
                    });
                });
    }

    private Mono<SupportTicket> persistNewTicket(Long requesterId, String title, String description,
                                                 String triedSteps, Long sourceConversationId,
                                                 String sourceTurnId, String citationSnapshotJson) {
        LocalDateTime now = LocalDateTime.now();
        SupportTicket ticket = new SupportTicket();
        ticket.setTicketNo(generateTicketNo());
        ticket.setTitle(title);
        ticket.setDescription(description);
        ticket.setTriedSteps(triedSteps);
        ticket.setStatus(TicketStatus.OPEN.name());
        ticket.setRequesterId(requesterId);
        ticket.setSourceConversationId(sourceConversationId);
        ticket.setSourceTurnId(sourceTurnId);
        ticket.setCitationSnapshotJson(citationSnapshotJson);
        ticket.setVersion(0);
        ticket.setCreatedAt(now);
        ticket.setUpdatedAt(now);

        return transactionalOperator.transactional(
                ticketRepository.save(ticket)
                        .flatMap(saved -> saveEvent(
                                saved.getId(), TicketEventType.CREATED, null, TicketStatus.OPEN, requesterId, null)
                                .thenReturn(saved))
        );
    }

    private Mono<TicketDetailDto> assembleDetail(SupportTicket ticket, Long viewerUserId, boolean viewerIsMaintainer) {
        Flux<TicketComment> commentsFlux = viewerIsMaintainer
                ? commentRepository.findAllByTicketId(ticket.getId())
                : commentRepository.findPublicByTicketId(ticket.getId());
        Flux<TicketEvent> eventsFlux = eventRepository.findByTicketIdOrderByCreatedAtAsc(ticket.getId());
        Mono<CitationResolution> citationsMono =
                resolveCitations(ticket.getCitationSnapshotJson(), viewerUserId, viewerIsMaintainer);
        Mono<Boolean> assigneeActiveMono = ticket.getAssigneeId() == null
                ? Mono.just(!TicketStatus.IN_PROGRESS.name().equals(ticket.getStatus()))
                : isActiveMaintainer(ticket.getAssigneeId());

        return Mono.zip(commentsFlux.collectList(), eventsFlux.collectList(), citationsMono, assigneeActiveMono)
                .flatMap(tuple -> {
                    List<TicketComment> comments = tuple.getT1();
                    List<TicketEvent> events = tuple.getT2();
                    CitationResolution citationRes = tuple.getT3();
                    boolean assigneeActive = tuple.getT4();

                    return shouldRedactLegacyTriedSteps(ticket, citationRes, viewerUserId, viewerIsMaintainer)
                            .flatMap(mustRedactLegacy -> {
                                Set<Long> userIds = new LinkedHashSet<>();
                                if (ticket.getRequesterId() != null) userIds.add(ticket.getRequesterId());
                                if (ticket.getAssigneeId() != null) userIds.add(ticket.getAssigneeId());
                                comments.forEach(c -> {
                                    if (c.getAuthorId() != null) userIds.add(c.getAuthorId());
                                });
                                events.forEach(e -> {
                                    if (e.getOperatorId() != null) userIds.add(e.getOperatorId());
                                });

                                boolean isRequester = Objects.equals(viewerUserId, ticket.getRequesterId());
                                String safeTriedSteps = sanitizeLegacyTriedSteps(ticket.getTriedSteps(), mustRedactLegacy);

                                return resolveUsernames(userIds).map(names -> new TicketDetailDto(
                                        ticket.getId(),
                                        ticket.getTicketNo(),
                                        ticket.getTitle(),
                                        ticket.getDescription(),
                                        safeTriedSteps,
                                        ticket.getStatus(),
                                        ticket.getRequesterId(),
                                        names.get(ticket.getRequesterId()),
                                        ticket.getAssigneeId(),
                                        ticket.getAssigneeId() != null ? names.get(ticket.getAssigneeId()) : null,
                                        assigneeActive,
                                        // 仅提单成员本人可见原始会话ID，防止维护者借工单反向探测私人会话
                                        isRequester ? ticket.getSourceConversationId() : null,
                                        isRequester ? ticket.getSourceTurnId() : null,
                                        ticket.getVersion(),
                                        ticket.getClosedAt(),
                                        ticket.getCreatedAt(),
                                        ticket.getUpdatedAt(),
                                        citationRes.sources(),
                                        comments.stream().map(c -> toCommentDto(c, names)).toList(),
                                        events.stream().map(e -> toEventDto(e, names)).toList()
                                ));
                            });
                });
    }

    /**
     * 对包含早期自动带入摘要（文档名/AI 回答摘要）的旧工单，与 M1 原会话按轮判权保持完全一致：
     * 1. 若本轮引用快照中存在当前查看者无权访问的来源 -> 隐藏；
     * 2. 否则复核原会话与原轮次：若原会话/轮次缺失无法核验，或被 M1 判权标记为受限（含缺少 inheritedSources 的旧版复述）-> 隐藏。
     */
    private Mono<Boolean> shouldRedactLegacyTriedSteps(SupportTicket ticket,
                                                       CitationResolution citationRes,
                                                       Long viewerUserId,
                                                       boolean viewerIsMaintainer) {
        if (!hasLegacyAutoCopiedSummary(ticket.getTriedSteps())) {
            return Mono.just(false);
        }
        if (citationRes.containsRestrictedSource()) {
            return Mono.just(true);
        }
        if (ticket.getSourceConversationId() == null || !StringUtils.hasText(ticket.getSourceTurnId()) || retrievalReader == null) {
            return Mono.just(true);
        }
        Mono<ChatRetrievalReader.ConversationAccessSummary> rawAccess = retrievalReader.inspectConversationAccess(
                ticket.getSourceConversationId(), viewerUserId, false, viewerIsMaintainer);
        if (rawAccess == null) {
            return Mono.just(true);
        }
        return rawAccess
                .map(access -> access.restrictedTurnIds().contains(ticket.getSourceTurnId())
                        || !access.containsScannedTurn(ticket.getSourceTurnId()))
                .defaultIfEmpty(true);
    }

    private static boolean hasLegacyAutoCopiedSummary(String triedSteps) {
        return StringUtils.hasText(triedSteps)
                && (triedSteps.contains(LEGACY_DOCS_PREFIX) || triedSteps.contains(LEGACY_AI_SUMMARY_PREFIX));
    }

    private Mono<CitationResolution> resolveCitations(String snapshotJson,
                                                      Long viewerUserId,
                                                      boolean viewerIsMaintainer) {
        if (!StringUtils.hasText(snapshotJson) || retrievalReader == null) {
            return Mono.just(CitationResolution.EMPTY);
        }
        Mono<ChatRetrievalReader.View> viewMono = retrievalReader.read(snapshotJson, viewerUserId, false, viewerIsMaintainer);
        if (viewMono == null) {
            return Mono.just(CitationResolution.EMPTY);
        }
        return viewMono
                .map(view -> new CitationResolution(view.sources(), view.containsRestrictedSource()))
                .defaultIfEmpty(CitationResolution.EMPTY);
    }

    /**
     * 保护早期版本已把文档名/AI 回答摘要复制进 tried_steps 的历史工单：
     * 当当前查看者无权访问该工单关联来源（或来源快照缺失无法证明有权）时，隐藏自动带入的前缀摘要，保留用户自己补充的内容。
     */
    static String sanitizeLegacyTriedSteps(String triedSteps, boolean mustRedactAutoSummary) {
        if (!mustRedactAutoSummary || !StringUtils.hasText(triedSteps)) {
            return triedSteps;
        }
        boolean hasLegacyAutoPrefix = triedSteps.contains(LEGACY_DOCS_PREFIX)
                || triedSteps.contains(LEGACY_AI_SUMMARY_PREFIX);
        if (!hasLegacyAutoPrefix) {
            return triedSteps;
        }
        int markerIdx = triedSteps.indexOf(LEGACY_USER_SECTION_MARKER);
        if (markerIdx >= 0) {
            String userPart = triedSteps.substring(markerIdx).trim();
            return REDACTED_LEGACY_SUMMARY_PLACEHOLDER + "\n" + userPart;
        }
        return REDACTED_LEGACY_SUMMARY_PLACEHOLDER;
    }

    private Mono<Boolean> isActiveMaintainer(Long userId) {
        if (userId == null) {
            return Mono.just(false);
        }
        if (teamRoleService == null) {
            return Mono.just(true);
        }
        return teamRoleService.findRolesByUserId(userId)
                .map(roles -> roles != null && roles.contains(TeamRole.MAINTAINER))
                .defaultIfEmpty(false);
    }

    private Mono<Set<Long>> resolveActiveMaintainers(Collection<Long> assigneeIds) {
        if (assigneeIds == null || assigneeIds.isEmpty()) {
            return Mono.just(Set.of());
        }
        if (teamRoleService == null) {
            return Mono.just(Set.copyOf(assigneeIds));
        }
        return teamRoleService.findRolesByUserIds(assigneeIds)
                .map(roleMap -> {
                    Set<Long> active = new HashSet<>();
                    if (roleMap != null) {
                        for (var entry : roleMap.entrySet()) {
                            if (entry.getKey() != null && entry.getValue() != null
                                    && entry.getValue().contains(TeamRole.MAINTAINER)) {
                                active.add(entry.getKey());
                            }
                        }
                    }
                    return active;
                })
                .defaultIfEmpty(Set.of());
    }

    private Mono<SupportTicket> requireTicket(Long ticketId) {
        if (ticketId == null || ticketId <= 0) {
            return Mono.error(new IllegalArgumentException("工单ID必须为正数"));
        }
        return ticketRepository.findById(ticketId)
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "工单不存在")));
    }

    private Mono<TicketComment> savePublicComment(Long ticketId, Long authorId, String content) {
        TicketComment comment = new TicketComment();
        comment.setTicketId(ticketId);
        comment.setAuthorId(authorId);
        comment.setVisibility(TicketCommentVisibility.PUBLIC.name());
        comment.setContent(content);
        comment.setCreatedAt(LocalDateTime.now());
        return commentRepository.save(comment);
    }

    private Mono<Void> saveEvent(Long ticketId, TicketEventType eventType, TicketStatus fromStatus,
                                 TicketStatus toStatus, Long operatorId, String note) {
        TicketEvent event = new TicketEvent();
        event.setTicketId(ticketId);
        event.setEventType(eventType.name());
        event.setFromStatus(fromStatus != null ? fromStatus.name() : null);
        event.setToStatus(toStatus != null ? toStatus.name() : null);
        event.setOperatorId(operatorId);
        event.setNote(note);
        event.setCreatedAt(LocalDateTime.now());
        return eventRepository.save(event).then();
    }

    private Mono<Map<Long, String>> resolveUsernames(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Mono.just(Map.of());
        }
        return userRepository.findAllById(userIds)
                .collectList()
                .map(users -> {
                    Map<Long, String> map = new HashMap<>();
                    for (User user : users) {
                        if (user.getUserId() != null) {
                            map.put(user.getUserId(), user.getUsername());
                        }
                    }
                    return map;
                });
    }

    private TicketSummaryDto toSummary(SupportTicket t, Map<Long, String> names, Set<Long> activeMaintainers) {
        boolean assigneeActive = t.getAssigneeId() == null
                ? !TicketStatus.IN_PROGRESS.name().equals(t.getStatus())
                : activeMaintainers.contains(t.getAssigneeId());
        return new TicketSummaryDto(
                t.getId(),
                t.getTicketNo(),
                t.getTitle(),
                t.getStatus(),
                t.getRequesterId(),
                names.get(t.getRequesterId()),
                t.getAssigneeId(),
                t.getAssigneeId() != null ? names.get(t.getAssigneeId()) : null,
                assigneeActive,
                StringUtils.hasText(t.getSourceTurnId()),
                t.getVersion(),
                t.getClosedAt(),
                t.getCreatedAt(),
                t.getUpdatedAt()
        );
    }

    private TicketCommentDto toCommentDto(TicketComment c, Map<Long, String> names) {
        return new TicketCommentDto(
                c.getId(),
                c.getTicketId(),
                c.getAuthorId(),
                names.get(c.getAuthorId()),
                c.getVisibility(),
                c.getContent(),
                c.getCreatedAt()
        );
    }

    private TicketEventDto toEventDto(TicketEvent e, Map<Long, String> names) {
        // 知识回流事件时间线对提单成员与其他维护者均可见，统一隐藏文档标题（含历史已写入标题的旧事件），标题仅在按目标库鉴权过滤后的发布记录中展示
        String safeNote = TicketEventType.KNOWLEDGE_PUBLISHED.name().equals(e.getEventType())
                ? "已发布知识条目"
                : e.getNote();
        return new TicketEventDto(
                e.getId(),
                e.getEventType(),
                e.getFromStatus(),
                e.getToStatus(),
                e.getOperatorId(),
                names.get(e.getOperatorId()),
                safeNote,
                e.getCreatedAt()
        );
    }

    private static TicketStatus parseStatus(SupportTicket ticket) {
        return TicketStatus.parse(ticket.getStatus())
                .orElseThrow(() -> new IllegalStateException("工单状态数据异常: " + ticket.getStatus()));
    }

    private static String generateTicketNo() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT);
        return "TK-" + LocalDate.now().format(TICKET_DATE_FMT) + "-" + suffix;
    }

    private static String suggestTitle(String question) {
        if (!StringUtils.hasText(question)) {
            return "待协助排查问题";
        }
        String firstLine = question.split("\\R", 2)[0].trim();
        return truncate(firstLine, 80);
    }

    private static String truncate(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength) + "...";
    }

    private record CitationResolution(List<ChatRetrievalReader.SourceView> sources, boolean containsRestrictedSource) {
        static final CitationResolution EMPTY = new CitationResolution(List.of(), false);
    }
}
