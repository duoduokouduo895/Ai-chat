package org.example.ai_agent.common.domain;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * 进入领域 Module 后唯一允许携带的请求主体。
 * HTTP、Spring Security 和 Redis 细节只允许存在于各自的 Adapter 中。
 * 显式区分账号来源（source）与所拥有的角色集合（roles）。
 */
public record RequestActor(ActorType type,
                           PrincipalSource source,
                           Long id,
                           String username,
                           Set<TeamRole> roles) {

    public RequestActor {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(id, "id must not be null");
        if (id <= 0) {
            throw new IllegalArgumentException("id must be positive");
        }
        Set<TeamRole> copy = roles == null || roles.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(roles));
        roles = copy;
    }

    public RequestActor(ActorType type, Long id, String username) {
        this(type,
                type == ActorType.ADMIN ? PrincipalSource.RECOVERY_ADMIN : PrincipalSource.USER,
                id,
                username,
                type == ActorType.ADMIN ? Set.of(TeamRole.ADMIN) : Set.of());
    }

    public boolean isAdministrator() {
        return source == PrincipalSource.RECOVERY_ADMIN || roles.contains(TeamRole.ADMIN);
    }

    public boolean isRecoveryAdmin() {
        return source == PrincipalSource.RECOVERY_ADMIN;
    }

    public boolean isUserAccount() {
        return source == PrincipalSource.USER;
    }

    public boolean isGuest() {
        return type == ActorType.GUEST;
    }

    public boolean hasRole(TeamRole role) {
        return role != null && roles.contains(role);
    }

    public boolean isTeamMember() {
        return roles.contains(TeamRole.MEMBER) || roles.contains(TeamRole.MAINTAINER);
    }

    public boolean isMaintainer() {
        return roles.contains(TeamRole.MAINTAINER);
    }

    public enum ActorType {
        USER,
        GUEST,
        ADMIN
    }
}
