package org.example.ai_agent.ticket.controller;

import jakarta.validation.Valid;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.ticket.dto.CreateTicketRequest;
import org.example.ai_agent.ticket.dto.PublishTicketKnowledgeRequest;
import org.example.ai_agent.ticket.dto.TicketActionRequests;
import org.example.ai_agent.ticket.dto.TicketCommentDto;
import org.example.ai_agent.ticket.dto.TicketDetailDto;
import org.example.ai_agent.ticket.dto.TicketDraftDto;
import org.example.ai_agent.ticket.dto.TicketDraftRequest;
import org.example.ai_agent.ticket.dto.TicketKnowledgePreviewDto;
import org.example.ai_agent.ticket.dto.TicketKnowledgePreviewRequest;
import org.example.ai_agent.ticket.dto.TicketKnowledgePublicationDto;
import org.example.ai_agent.ticket.dto.TicketPageDto;
import org.example.ai_agent.ticket.service.SupportTicketService;
import org.example.ai_agent.ticket.service.TicketKnowledgeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/tickets")
public class SupportTicketController {

    private final SupportTicketService ticketService;
    private final RequestActorResolver requestActorResolver;
    private final TicketKnowledgeService ticketKnowledgeService;

    public SupportTicketController(SupportTicketService ticketService,
                                   RequestActorResolver requestActorResolver) {
        this(ticketService, requestActorResolver, (TicketKnowledgeService) null);
    }

    public SupportTicketController(SupportTicketService ticketService,
                                   RequestActorResolver requestActorResolver,
                                   TicketKnowledgeService ticketKnowledgeService) {
        this.ticketService = ticketService;
        this.requestActorResolver = requestActorResolver;
        this.ticketKnowledgeService = ticketKnowledgeService;
    }

    @Autowired
    public SupportTicketController(SupportTicketService ticketService,
                                   RequestActorResolver requestActorResolver,
                                   ObjectProvider<TicketKnowledgeService> ticketKnowledgeServiceProvider) {
        this(ticketService, requestActorResolver,
                ticketKnowledgeServiceProvider != null ? ticketKnowledgeServiceProvider.getIfAvailable() : null);
    }

    @PostMapping("/draft-from-turn")
    public Mono<TicketDraftDto> buildDraftFromTurn(@Valid @RequestBody TicketDraftRequest request,
                                                   Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.buildDraftFromTurn(
                        actor.userId(), actor.isMaintainer(), request.getConversationId(), request.getTurnId()));
    }

    @PostMapping
    public Mono<TicketDetailDto> createTicket(@Valid @RequestBody CreateTicketRequest request,
                                              Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.createTicket(actor.userId(), actor.isMaintainer(), request));
    }

    @GetMapping
    public Mono<TicketPageDto> listTickets(@RequestParam(defaultValue = "mine") String scope,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(defaultValue = "0") Integer page,
                                           @RequestParam(defaultValue = "20") Integer size,
                                           Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.listTickets(
                        actor.userId(), actor.isMaintainer(), scope, status, page, size));
    }

    @GetMapping("/{id}")
    public Mono<TicketDetailDto> getTicketDetail(@PathVariable Long id, Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.getTicketDetail(id, actor.userId(), actor.isMaintainer()));
    }

    @PostMapping("/{id}/claim")
    public Mono<TicketDetailDto> claimTicket(@PathVariable Long id,
                                             @RequestBody(required = false) TicketActionRequests.ClaimRequest request,
                                             Authentication authentication) {
        Integer expectedVersion = request != null ? request.getVersion() : null;
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.claimTicket(id, actor.userId(), actor.isMaintainer(), expectedVersion));
    }

    @PostMapping("/{id}/takeover")
    public Mono<TicketDetailDto> takeoverTicket(@PathVariable Long id,
                                                @RequestBody(required = false) TicketActionRequests.ClaimRequest request,
                                                Authentication authentication) {
        Integer expectedVersion = request != null ? request.getVersion() : null;
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.takeoverTicket(id, actor.userId(), actor.isMaintainer(), expectedVersion));
    }

    @PostMapping("/{id}/comments")
    public Mono<TicketCommentDto> addComment(@PathVariable Long id,
                                             @Valid @RequestBody TicketActionRequests.CommentRequest request,
                                             Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.addComment(id, actor.userId(), actor.isMaintainer(), request));
    }

    @PostMapping("/{id}/mark-pending")
    public Mono<TicketDetailDto> markPendingConfirmation(@PathVariable Long id,
                                                         @Valid @RequestBody(required = false) TicketActionRequests.MarkPendingRequest request,
                                                         Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.markPendingConfirmation(
                        id, actor.userId(), actor.isMaintainer(), request));
    }

    @PostMapping("/{id}/confirm-close")
    public Mono<TicketDetailDto> confirmClose(@PathVariable Long id,
                                              @Valid @RequestBody(required = false) TicketActionRequests.ConfirmCloseRequest request,
                                              Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.confirmClose(id, actor.userId(), actor.isMaintainer(), request));
    }

    @PostMapping("/{id}/reopen")
    public Mono<TicketDetailDto> reopenTicket(@PathVariable Long id,
                                              @Valid @RequestBody TicketActionRequests.ReopenRequest request,
                                              Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> ticketService.reopenTicket(id, actor.userId(), actor.isMaintainer(), request));
    }

    @PostMapping("/{id}/knowledge-preview")
    public Mono<TicketKnowledgePreviewDto> previewKnowledge(@PathVariable Long id,
                                                            @Valid @RequestBody TicketKnowledgePreviewRequest request,
                                                            Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> requireKnowledgeService().buildPreview(
                        id, actor.userId(), actor.isMaintainer(), request.getTargetKnowledgeBaseId()));
    }

    @PostMapping("/{id}/publish-knowledge")
    public Mono<TicketKnowledgePublicationDto> publishKnowledge(@PathVariable Long id,
                                                                @Valid @RequestBody PublishTicketKnowledgeRequest request,
                                                                Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> requireKnowledgeService().publishKnowledge(
                        id, actor.userId(), actor.isMaintainer(), request));
    }

    @GetMapping("/{id}/knowledge-publications")
    public Flux<TicketKnowledgePublicationDto> listPublications(@PathVariable Long id,
                                                                Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMapMany(actor -> requireKnowledgeService().listPublications(
                        id, actor.userId(), actor.isMaintainer()));
    }

    @PostMapping("/{id}/knowledge-publications/{publicationId}/retry")
    public Mono<TicketKnowledgePublicationDto> retryPublication(@PathVariable Long id,
                                                                @PathVariable Long publicationId,
                                                                Authentication authentication) {
        return requireBusinessUser(authentication)
                .flatMap(actor -> requireKnowledgeService().retryPublication(
                        id, publicationId, actor.userId(), actor.isMaintainer()));
    }

    private TicketKnowledgeService requireKnowledgeService() {
        if (ticketKnowledgeService == null) {
            throw new IllegalStateException("知识回流服务未初始化");
        }
        return ticketKnowledgeService;
    }

    /**
     * 工单仅面向团队业务账号（PrincipalSource.USER），实例恢复管理员（admin_users）不可进入工单流程，
     * 防止与 users 同号 ID 串号接单或冒充提单人。
     */
    private Mono<RequestActorResolver.RequestActor> requireBusinessUser(Authentication authentication) {
        return requestActorResolver.resolve(authentication)
                .flatMap(actor -> {
                    if (actor.isRecoveryAdmin() || actor.userId() == null || actor.userId() <= 0) {
                        return Mono.error(new SecurityException("实例恢复管理员账号不能操作团队工单，请使用团队业务账号"));
                    }
                    if (actor.guest() || !actor.isTeamMember()) {
                        return Mono.error(new SecurityException("当前账号未开通团队成员或维护者角色，无法操作工单"));
                    }
                    return Mono.just(actor);
                });
    }
}
