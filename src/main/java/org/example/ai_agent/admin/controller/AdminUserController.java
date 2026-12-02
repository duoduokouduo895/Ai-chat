package org.example.ai_agent.admin.controller;

import jakarta.validation.Valid;
import org.example.ai_agent.admin.dto.AdminCreateUserDto;
import org.example.ai_agent.admin.dto.AdminUpdateUserRolesDto;
import org.example.ai_agent.admin.dto.AdminUserItemDto;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.auth.service.TeamRoleService;
import org.example.ai_agent.chat.dto.ConversationWithPreview;
import org.example.ai_agent.common.domain.TeamRole;
import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseDto;
import org.example.ai_agent.admin.service.AdminUserQuery;
import org.example.ai_agent.chat.service.ConversationService;
import org.example.ai_agent.document.service.DocumentService;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.example.ai_agent.auth.service.UserService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {

    private final AdminUserQuery adminUserQuery;
    private final ConversationService conversationService;
    private final DocumentService documentService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final UserService userService;
    private final TeamRoleService teamRoleService;
    private final RequestActorResolver requestActorResolver;

    public AdminUserController(AdminUserQuery adminUserQuery,
                               ConversationService conversationService,
                               DocumentService documentService,
                               KnowledgeBaseService knowledgeBaseService,
                               UserService userService) {
        this(adminUserQuery, conversationService, documentService, knowledgeBaseService, userService,
                (TeamRoleService) null, (RequestActorResolver) null);
    }

    @Autowired
    public AdminUserController(AdminUserQuery adminUserQuery,
                               ConversationService conversationService,
                               DocumentService documentService,
                               KnowledgeBaseService knowledgeBaseService,
                               UserService userService,
                               ObjectProvider<TeamRoleService> teamRoleServiceProvider,
                               ObjectProvider<RequestActorResolver> requestActorResolverProvider) {
        this(adminUserQuery, conversationService, documentService, knowledgeBaseService, userService,
                teamRoleServiceProvider != null ? teamRoleServiceProvider.getIfAvailable() : null,
                requestActorResolverProvider != null ? requestActorResolverProvider.getIfAvailable() : null);
    }

    AdminUserController(AdminUserQuery adminUserQuery,
                        ConversationService conversationService,
                        DocumentService documentService,
                        KnowledgeBaseService knowledgeBaseService,
                        UserService userService,
                        TeamRoleService teamRoleService,
                        RequestActorResolver requestActorResolver) {
        this.adminUserQuery = adminUserQuery;
        this.conversationService = conversationService;
        this.documentService = documentService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.userService = userService;
        this.teamRoleService = teamRoleService;
        this.requestActorResolver = requestActorResolver;
    }

    @GetMapping
    public Mono<Map<String, Object>> getUsers(@RequestParam(defaultValue = "0") Integer page,
                                              @RequestParam(defaultValue = "10") Integer size,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) Boolean guestOnly) {
        int finalPage = page != null && page >= 0 ? page : 0;
        int finalSize = size != null && size > 0 && size <= 100 ? size : 10;
        return adminUserQuery.getUsers(finalPage, finalSize, keyword, guestOnly);
    }

    /** 管理员开通团队成员账号并分配初始角色。 */
    @PostMapping
    public Mono<AdminUserItemDto> createTeamUser(@Valid @RequestBody AdminCreateUserDto createDto,
                                                 Authentication authentication) {
        Set<TeamRole> roles = parseRoles(createDto.getRoles(), true);
        Mono<Long> operatorIdMono = resolveOperatorUserId(authentication);
        return operatorIdMono.flatMap(operatorId -> userService.createTeamUserAsAdmin(
                createDto.getUsername(),
                createDto.getPassword(),
                createDto.getEmail(),
                roles,
                operatorId > 0 ? operatorId : null
        ));
    }

    /** 管理员实时调整团队成员角色（撤销 MAINTAINER/ADMIN 后下一次请求即刻生效）。 */
    @PutMapping("/{userId}/roles")
    public Mono<Map<String, Object>> updateUserRoles(@PathVariable Long userId,
                                                     @Valid @RequestBody AdminUpdateUserRolesDto dto,
                                                     Authentication authentication) {
        if (teamRoleService == null) {
            return Mono.error(new IllegalStateException("角色服务未启用"));
        }
        Set<TeamRole> targetRoles = parseRoles(dto.getRoles(), false);
        Mono<RequestActorResolver.RequestActor> actorMono = (authentication != null && requestActorResolver != null)
                ? requestActorResolver.resolve(authentication)
                : Mono.just(new RequestActorResolver.RequestActor(null, null, false, true));

        return actorMono.flatMap(actor -> guardLastTeamAdmin(actor, userId, targetRoles)
                .then(teamRoleService.replaceUserRoles(userId, targetRoles, actor.userId()))
                .map(saved -> Map.<String, Object>of(
                        "userId", userId,
                        "roles", saved.stream().map(Enum::name).sorted().toList()
                )));
    }

    @GetMapping("/{userId}/conversations")
    public Flux<ConversationWithPreview> getUserConversations(@PathVariable Long userId,
                                                              @RequestParam(defaultValue = "0") Integer page,
                                                              @RequestParam(defaultValue = "10") Integer size,
                                                              Authentication authentication) {
        if (authentication == null || requestActorResolver == null) {
            return Flux.error(new SecurityException("当前用户未认证"));
        }
        return requestActorResolver.resolve(authentication)
                .flatMapMany(actor -> {
                    if (!actor.admin()) {
                        return Flux.error(new SecurityException("当前用户无权访问管理员资源"));
                    }
                    Flux<ConversationWithPreview> previews =
                            conversationService.getConversationsForAdminByUserId(userId, page, size);
                    return actor.isRecoveryAdmin()
                            ? previews
                            : previews.map(AdminUserController::metadataOnlyPreview);
                });
    }

    @GetMapping("/{userId}/documents")
    public Flux<DocumentDto> getUserDocuments(@PathVariable Long userId,
                                              @RequestParam(defaultValue = "0") Integer page,
                                              @RequestParam(defaultValue = "10") Integer size,
                                              Authentication authentication) {
        if (authentication == null || requestActorResolver == null) {
            return Flux.error(new SecurityException("当前用户未认证"));
        }
        return requestActorResolver.resolve(authentication)
                .flatMapMany(actor -> {
                    if (!actor.admin()) {
                        return Flux.error(new SecurityException("当前用户无权访问管理员资源"));
                    }
                    if (actor.isRecoveryAdmin()) {
                        return documentService.getDocumentsByUploaderId(userId, page, size);
                    }
                    return documentService.getVisibleDocumentsByUploaderId(
                            userId, actor.userId(), actor.isMaintainer(), page, size);
                });
    }

    @GetMapping("/{userId}/knowledge-bases")
    public Flux<KnowledgeBaseDto> getUserKnowledgeBases(@PathVariable Long userId,
                                                        @RequestParam(defaultValue = "0") Integer page,
                                                        @RequestParam(defaultValue = "10") Integer size,
                                                        Authentication authentication) {
        if (authentication == null || requestActorResolver == null) {
            return Flux.error(new SecurityException("当前用户未认证"));
        }
        return requestActorResolver.resolve(authentication)
                .flatMapMany(actor -> {
                    if (!actor.admin()) {
                        return Flux.error(new SecurityException("当前用户无权访问管理员资源"));
                    }
                    if (actor.isRecoveryAdmin()) {
                        return knowledgeBaseService.getKnowledgeBasesByCreatorId(userId, page, size);
                    }
                    return knowledgeBaseService.getVisibleKnowledgeBasesByCreatorId(
                            userId, actor.userId(), actor.isMaintainer(), page, size);
                });
    }

    private static ConversationWithPreview metadataOnlyPreview(ConversationWithPreview item) {
        if (item == null) {
            return null;
        }
        return new ConversationWithPreview(
                item.getId(),
                item.getTitle(),
                item.getCreatedAt(),
                item.getUpdatedAt(),
                item.getUserId(),
                null,
                null);
    }

    @DeleteMapping("/{userId}")
    public Mono<Map<String, Object>> deleteUser(@PathVariable Long userId) {
        return userService.deleteRegisteredUserAsAdmin(userId)
                .thenReturn(Map.of("message", "用户删除成功"));
    }

    private Mono<Void> guardLastTeamAdmin(RequestActorResolver.RequestActor actor, Long targetUserId, Set<TeamRole> targetRoles) {
        if (actor.isRecoveryAdmin() || targetRoles.contains(TeamRole.ADMIN)) {
            return Mono.empty();
        }
        if (actor.userId() != null && actor.userId().equals(targetUserId)) {
            return teamRoleService.countAdmins()
                    .flatMap(count -> count != null && count <= 1
                            ? Mono.error(new IllegalArgumentException("不能撤销最后一个团队管理员的 ADMIN 角色"))
                            : Mono.empty());
        }
        return Mono.empty();
    }

    private Mono<Long> resolveOperatorUserId(Authentication authentication) {
        if (authentication == null || requestActorResolver == null) {
            return Mono.just(0L);
        }
        return requestActorResolver.resolve(authentication)
                .map(actor -> actor.userId() != null ? actor.userId() : 0L)
                .onErrorReturn(0L);
    }

    private Set<TeamRole> parseRoles(List<String> rawRoles, boolean defaultMemberWhenEmpty) {
        if (rawRoles == null || rawRoles.isEmpty()) {
            return defaultMemberWhenEmpty ? EnumSet.of(TeamRole.MEMBER) : Set.of();
        }
        EnumSet<TeamRole> parsed = EnumSet.noneOf(TeamRole.class);
        for (String raw : rawRoles) {
            TeamRole role = TeamRole.parse(raw)
                    .orElseThrow(() -> new IllegalArgumentException("无效的团队角色: " + raw));
            parsed.add(role);
        }
        return parsed;
    }
}
