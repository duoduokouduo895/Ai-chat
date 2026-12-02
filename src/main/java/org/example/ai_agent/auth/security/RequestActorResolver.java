package org.example.ai_agent.auth.security;

import org.example.ai_agent.auth.service.ActorIdentityLookup;
import org.example.ai_agent.common.domain.PrincipalSource;
import org.example.ai_agent.common.domain.TeamRole;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Resolves the authenticated request actor once at the HTTP seam.
 *
 * <p>Strictly separates principal origin ({@link PrincipalSource#USER} vs
 * {@link PrincipalSource#RECOVERY_ADMIN}) from granted {@link TeamRole}s.
 * A business user with {@code ROLE_ADMIN} keeps {@code source == USER} and
 * their {@code userId}, preventing cross-table ID collisions with {@code admin_users}.</p>
 */
@Component
public class RequestActorResolver {

    private final ActorIdentityLookup actorIdentityLookup;

    public RequestActorResolver(ActorIdentityLookup actorIdentityLookup) {
        this.actorIdentityLookup = actorIdentityLookup;
    }

    public Mono<RequestActor> resolve(Authentication authentication) {
        if (authentication == null) {
            return Mono.error(new SecurityException("当前用户未认证"));
        }

        boolean hasUserPrincipal = hasAuthority(authentication, "ROLE_USER");
        boolean hasRecoveryPrincipal = hasAuthority(authentication, SecurityConfig.PRINCIPAL_RECOVERY_ADMIN_AUTHORITY);
        boolean hasAdminRole = hasAuthority(authentication, "ROLE_ADMIN");
        boolean guest = hasAuthority(authentication, "ROLE_GUEST");
        Set<TeamRole> roles = extractTeamRoles(authentication);
        Long actorId = numericDetails(authentication.getDetails());

        boolean isRecoveryAdmin = hasRecoveryPrincipal || (hasAdminRole && !hasUserPrincipal);
        if (isRecoveryAdmin) {
            // Recovery admin tokens come exclusively from admin_users and never fall back to users.
            return Mono.just(RequestActor.recoveryAdmin(actorId, authentication.getName()));
        }

        if (actorId != null && actorId > 0) {
            return Mono.just(RequestActor.user(actorId, authentication.getName(), guest, roles));
        }

        return actorIdentityLookup.findByUsername(authentication.getName())
                .map(user -> RequestActor.user(user.userId(), authentication.getName(), guest || user.guest(), roles))
                .switchIfEmpty(Mono.error(new SecurityException("当前用户不存在")));
    }

    public Mono<org.example.ai_agent.common.domain.RequestActor> resolveDomainActor(Authentication authentication) {
        return resolve(authentication).flatMap(actor -> {
            Long id = actor.isRecoveryAdmin() ? actor.adminId() : actor.userId();
            if (id == null || id <= 0) {
                return Mono.error(new SecurityException("当前用户身份无效"));
            }
            org.example.ai_agent.common.domain.RequestActor.ActorType type = actor.isRecoveryAdmin()
                    ? org.example.ai_agent.common.domain.RequestActor.ActorType.ADMIN
                    : actor.guest()
                    ? org.example.ai_agent.common.domain.RequestActor.ActorType.GUEST
                    : org.example.ai_agent.common.domain.RequestActor.ActorType.USER;
            return Mono.just(new org.example.ai_agent.common.domain.RequestActor(
                    type,
                    actor.source(),
                    id,
                    actor.username(),
                    actor.roles()
            ));
        });
    }

    public Mono<Long> requireUserId(Authentication authentication) {
        return resolve(authentication)
                .flatMap(actor -> {
                    if (actor.isRecoveryAdmin()) {
                        return Mono.error(new SecurityException("管理员账号不能执行该用户操作"));
                    }
                    if (actor.userId() == null || actor.userId() <= 0) {
                        return Mono.error(new SecurityException("当前用户身份无效"));
                    }
                    return Mono.just(actor.userId());
                });
    }

    /**
     * Preserves the existing user-scoped endpoint contract for administrator tokens.
     * Business accounts (including those also holding ADMIN) always resolve to their userId;
     * recovery admin accounts resolve to their adminId.
     */
    public Mono<Long> requireLegacyUserScopedActorId(Authentication authentication) {
        return resolve(authentication)
                .flatMap(actor -> {
                    Long actorId = actor.userId() != null ? actor.userId() : actor.adminId();
                    if (actorId == null || actorId <= 0) {
                        return Mono.error(new SecurityException("当前用户身份无效"));
                    }
                    return Mono.just(actorId);
                });
    }

    private boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities() != null
                && authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(authority::equals);
    }

    private Set<TeamRole> extractTeamRoles(Authentication authentication) {
        if (authentication.getAuthorities() == null) {
            return Collections.emptySet();
        }
        EnumSet<TeamRole> roles = EnumSet.noneOf(TeamRole.class);
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            TeamRole.parse(authority.getAuthority()).ifPresent(roles::add);
        }
        return roles.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(roles);
    }

    private Long numericDetails(Object details) {
        if (details instanceof Number number) {
            return number.longValue();
        }
        if (details instanceof String value && !value.isBlank()) {
            try {
                return Long.parseLong(value.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public record RequestActor(Long userId,
                               Long adminId,
                               String username,
                               PrincipalSource source,
                               boolean guest,
                               Set<TeamRole> roles) {

        public RequestActor {
            roles = roles == null || roles.isEmpty()
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(EnumSet.copyOf(roles));
        }

        public RequestActor(Long userId, Long adminId, boolean guest, boolean admin) {
            this(userId,
                    adminId,
                    null,
                    admin && userId == null ? PrincipalSource.RECOVERY_ADMIN : PrincipalSource.USER,
                    guest,
                    admin ? Set.of(TeamRole.ADMIN) : Set.of());
        }

        /** 是否具备管理员权限（实例恢复管理员或被授予 ADMIN 角色的业务账号）。 */
        public boolean admin() {
            return source == PrincipalSource.RECOVERY_ADMIN || roles.contains(TeamRole.ADMIN);
        }

        public boolean isRecoveryAdmin() {
            return source == PrincipalSource.RECOVERY_ADMIN;
        }

        public boolean isUserAccount() {
            return source == PrincipalSource.USER;
        }

        public boolean isMaintainer() {
            return roles.contains(TeamRole.MAINTAINER);
        }

        public boolean isTeamMember() {
            return roles.contains(TeamRole.MEMBER) || roles.contains(TeamRole.MAINTAINER);
        }

        public boolean hasRole(TeamRole role) {
            return role != null && roles.contains(role);
        }

        static RequestActor user(Long userId, String username, boolean guest, Set<TeamRole> roles) {
            return new RequestActor(userId, null, username, PrincipalSource.USER, guest, roles);
        }

        static RequestActor recoveryAdmin(Long adminId, String username) {
            return new RequestActor(null, adminId, username, PrincipalSource.RECOVERY_ADMIN, false, Set.of(TeamRole.ADMIN));
        }
    }
}
