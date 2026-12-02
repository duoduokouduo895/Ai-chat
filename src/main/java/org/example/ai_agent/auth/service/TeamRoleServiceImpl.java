package org.example.ai_agent.auth.service;

import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.repository.UserRoleRepository;
import org.example.ai_agent.common.domain.TeamRole;
import org.example.ai_agent.common.persistence.CacheConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

@Service
public class TeamRoleServiceImpl implements TeamRoleService {

    private final UserRoleRepository userRoleRepository;
    private final UserRepository userRepository;
    private final CacheManager cacheManager;

    public TeamRoleServiceImpl(UserRoleRepository userRoleRepository, UserRepository userRepository) {
        this(userRoleRepository, userRepository, (CacheManager) null);
    }

    @Autowired
    public TeamRoleServiceImpl(UserRoleRepository userRoleRepository,
                               UserRepository userRepository,
                               ObjectProvider<CacheManager> cacheManagerProvider) {
        this(userRoleRepository, userRepository,
                cacheManagerProvider != null ? cacheManagerProvider.getIfAvailable() : null);
    }

    public TeamRoleServiceImpl(UserRoleRepository userRoleRepository,
                               UserRepository userRepository,
                               CacheManager cacheManager) {
        this.userRoleRepository = userRoleRepository;
        this.userRepository = userRepository;
        this.cacheManager = cacheManager;
    }

    @Override
    public Mono<Set<TeamRole>> findRolesByUserId(Long userId) {
        return userRoleRepository.findRolesByUserId(userId);
    }

    @Override
    public Mono<Map<Long, Set<TeamRole>>> findRolesByUserIds(Collection<Long> userIds) {
        return userRoleRepository.findRolesByUserIds(userIds);
    }

    @Override
    @Transactional
    public Mono<Set<TeamRole>> replaceUserRoles(Long userId, Set<TeamRole> roles, Long operatorUserId) {
        if (userId == null || userId <= 0) {
            return Mono.error(new IllegalArgumentException("用户ID无效"));
        }
        Set<TeamRole> normalized = roles == null || roles.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(roles));

        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new IllegalArgumentException("用户不存在: userId=" + userId)))
                .flatMap(user -> {
                    if (Boolean.TRUE.equals(user.getIsGuest()) && !normalized.isEmpty()) {
                        return Mono.error(new IllegalArgumentException("游客账号不能授予团队角色"));
                    }
                    return userRoleRepository.replaceRoles(userId, normalized, operatorUserId)
                            .then(evictUserPreviewCache(userId))
                            .thenReturn(normalized);
                });
    }

    private Mono<Void> evictUserPreviewCache(Long userId) {
        if (cacheManager == null || userId == null) {
            return Mono.empty();
        }
        Cache cache = cacheManager.getCache(CacheConfig.CacheNames.CONVERSATIONS);
        if (cache == null) {
            return Mono.empty();
        }
        return Mono.fromRunnable(() -> {
            cache.evict(userId.toString());
            cache.evict(userId + ":M");
            cache.evict(userId + ":U");
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    @Override
    @Transactional
    public Mono<Void> grantRoles(Long userId, Set<TeamRole> roles, Long operatorUserId) {
        if (userId == null || userId <= 0 || roles == null || roles.isEmpty()) {
            return Mono.empty();
        }
        return reactor.core.publisher.Flux.fromIterable(roles)
                .concatMap(role -> userRoleRepository.grantRole(userId, role, operatorUserId))
                .then();
    }

    @Override
    public Mono<Long> countAdmins() {
        return userRoleRepository.countUsersWithRole(TeamRole.ADMIN);
    }
}
