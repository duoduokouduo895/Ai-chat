package org.example.ai_agent.admin.service;

import org.example.ai_agent.admin.dto.AdminUserItemDto;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.service.TeamRoleService;
import org.example.ai_agent.common.domain.TeamRole;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class RepositoryAdminUserQuery implements AdminUserQuery {

    private final UserRepository userRepository;
    private final TeamRoleService teamRoleService;

    public RepositoryAdminUserQuery(UserRepository userRepository) {
        this(userRepository, (TeamRoleService) null);
    }

    @Autowired
    public RepositoryAdminUserQuery(UserRepository userRepository,
                                    ObjectProvider<TeamRoleService> teamRoleServiceProvider) {
        this(userRepository, teamRoleServiceProvider != null ? teamRoleServiceProvider.getIfAvailable() : null);
    }

    RepositoryAdminUserQuery(UserRepository userRepository, TeamRoleService teamRoleService) {
        this.userRepository = userRepository;
        this.teamRoleService = teamRoleService;
    }

    @Override
    public Mono<Map<String, Object>> getUsers(int page, int size, String keyword, Boolean guestOnly) {
        long offset = (long) page * size;
        Mono<List<AdminUserItemDto>> itemsMono = userRepository.findAdminUsers(keyword, guestOnly, size, offset)
                .collectList()
                .flatMap(users -> {
                    if (users.isEmpty() || teamRoleService == null) {
                        return Mono.just(users.stream().map(u -> toDto(u, Set.of())).toList());
                    }
                    List<Long> userIds = users.stream().map(User::getUserId).toList();
                    return teamRoleService.findRolesByUserIds(userIds)
                            .defaultIfEmpty(Map.of())
                            .map(roleMap -> users.stream()
                                    .map(u -> toDto(u, roleMap.getOrDefault(u.getUserId(), Set.of())))
                                    .toList());
                });
        Mono<Long> totalMono = userRepository.countAdminUsers(keyword, guestOnly);
        Mono<Long> totalUsersMono = userRepository.count();
        Mono<Long> guestUsersMono = userRepository.countByIsGuest(true).defaultIfEmpty(0L);

        return Mono.zip(itemsMono, totalMono, totalUsersMono, guestUsersMono)
                .map(tuple -> {
                    Map<String, Object> payload = new HashMap<>();
                    payload.put("items", tuple.getT1());
                    payload.put("total", tuple.getT2());

                    Map<String, Object> summary = new HashMap<>();
                    summary.put("totalUsers", tuple.getT3());
                    summary.put("guestUsers", tuple.getT4());
                    summary.put("registeredUsers", Math.max(0L, tuple.getT3() - tuple.getT4()));
                    payload.put("summary", summary);
                    return payload;
                });
    }

    private AdminUserItemDto toDto(User user, Set<TeamRole> roles) {
        AdminUserItemDto dto = new AdminUserItemDto();
        dto.setUserId(user.getUserId());
        dto.setUsername(user.getUsername());
        dto.setEmail(user.getEmail());
        dto.setIsGuest(Boolean.TRUE.equals(user.getIsGuest()));
        dto.setRoles(roles == null ? List.of() : roles.stream().map(Enum::name).sorted().toList());
        dto.setCreatedAt(user.getCreatedAt());
        dto.setLastActiveAt(user.getLastActiveAt());
        return dto;
    }
}
