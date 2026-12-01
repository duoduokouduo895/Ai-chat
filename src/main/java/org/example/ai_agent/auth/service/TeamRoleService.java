package org.example.ai_agent.auth.service;

import org.example.ai_agent.common.domain.TeamRole;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

/**
 * 团队业务账号角色管理服务。
 */
public interface TeamRoleService {

    Mono<Set<TeamRole>> findRolesByUserId(Long userId);

    Mono<Map<Long, Set<TeamRole>>> findRolesByUserIds(Collection<Long> userIds);

    Mono<Set<TeamRole>> replaceUserRoles(Long userId, Set<TeamRole> roles, Long operatorUserId);

    Mono<Void> grantRoles(Long userId, Set<TeamRole> roles, Long operatorUserId);

    Mono<Long> countAdmins();
}
