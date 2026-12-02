package org.example.ai_agent.knowledge.controller;

import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.auth.service.ActorIdentityLookup;
import org.example.ai_agent.common.domain.PrincipalSource;
import org.example.ai_agent.common.domain.TeamRole;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

@Component
public class KnowledgeAccessContextResolver {

    private final KnowledgeBaseService knowledgeBaseService;
    private final ActorIdentityLookup actorIdentityLookup;
    private final RequestActorResolver requestActorResolver;

    public KnowledgeAccessContextResolver(KnowledgeBaseService knowledgeBaseService,
                                          ActorIdentityLookup actorIdentityLookup,
                                          RequestActorResolver requestActorResolver) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.actorIdentityLookup = actorIdentityLookup;
        this.requestActorResolver = requestActorResolver;
    }

    public Mono<AccessContext> resolve(Authentication authentication) {
        return requestActorResolver.resolve(authentication)
                .map(actor -> new AccessContext(
                        actor.isRecoveryAdmin() ? actor.adminId() : actor.userId(),
                        actor.admin(),
                        actor.source(),
                        actor.roles()));
    }

    public Mono<AccessContext> requireUser(Authentication authentication) {
        return resolve(authentication)
                .flatMap(access -> {
                    if (access.isRecoveryAdmin()) {
                        return Mono.error(new SecurityException("管理员账号不能执行该操作"));
                    }
                    if (access.userId() == null || access.userId() <= 0) {
                        return Mono.error(new SecurityException("无法识别当前用户"));
                    }
                    return Mono.just(access);
                })
                .onErrorMap(error -> error instanceof SecurityException
                                && "当前用户不存在".equals(error.getMessage()),
                        error -> new SecurityException("无法识别当前用户"));
    }

    public Mono<Void> requireAdmin(Authentication authentication) {
        if (authentication == null || authentication.getAuthorities() == null
                || authentication.getAuthorities().stream()
                .noneMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()))) {
            return Mono.error(new SecurityException("当前用户无权访问管理员资源"));
        }
        return resolve(authentication)
                .flatMap(access -> access.isAdmin()
                        ? Mono.<Void>empty()
                        : Mono.error(new SecurityException("当前用户无权访问管理员资源")));
    }

    public Mono<Void> requireKnowledgeBaseWriteAccess(Long knowledgeBaseId,
                                                      Long requesterUserId,
                                                      boolean recoveryAdmin,
                                                      boolean maintainer) {
        if (recoveryAdmin) {
            return Mono.empty();
        }
        return (maintainer
                ? knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, requesterUserId, false, true, true)
                : knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, requesterUserId, false, true))
                .then();
    }

    public Mono<Long> resolveAdminUploaderId(Long knowledgeBaseId, Long uploaderId) {
        if (uploaderId != null) {
            return requireExistingUserId(uploaderId, "上传用户不存在");
        }

        return knowledgeBaseService.getKnowledgeBase(knowledgeBaseId)
                .flatMap(knowledgeBase -> requireExistingUserId(
                        knowledgeBase.getCreatorId(), "知识库归属用户不存在"));
    }

    public Mono<Long> requireExistingUserId(Long userId, String errorMessage) {
        if (userId == null || userId <= 0) {
            return Mono.error(new IllegalArgumentException(errorMessage));
        }

        return actorIdentityLookup.requireExistingUserId(userId, errorMessage);
    }

    public Long parseOptionalLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return Long.parseLong(value.trim());
    }

    public record AccessContext(Long userId,
                                boolean isAdmin,
                                PrincipalSource source,
                                Set<TeamRole> roles) {

        public AccessContext {
            roles = roles == null || roles.isEmpty()
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(EnumSet.copyOf(roles));
        }

        public AccessContext(Long userId, boolean isAdmin) {
            this(userId,
                    isAdmin,
                    isAdmin ? PrincipalSource.RECOVERY_ADMIN : PrincipalSource.USER,
                    isAdmin ? Set.of(TeamRole.ADMIN) : Set.of());
        }

        /** 仅显式实例恢复账号（admin_users）返回 true；业务账号即使带 ADMIN 角色也不具备绕过维护者边界的特权。 */
        public boolean isRecoveryAdmin() {
            return source == PrincipalSource.RECOVERY_ADMIN;
        }

        public boolean isMaintainer() {
            return roles.contains(TeamRole.MAINTAINER);
        }
    }
}
