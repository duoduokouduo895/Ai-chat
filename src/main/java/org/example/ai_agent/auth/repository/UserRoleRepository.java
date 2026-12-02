package org.example.ai_agent.auth.repository;

import org.example.ai_agent.common.domain.TeamRole;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 基于 DatabaseClient 操作 user_roles 联合主键表，实时查询与更新业务账号角色。
 */
@Repository
public class UserRoleRepository {

    private final DatabaseClient database;

    public UserRoleRepository(DatabaseClient database) {
        this.database = database;
    }

    public Mono<Set<TeamRole>> findRolesByUserId(Long userId) {
        if (userId == null || userId <= 0) {
            return Mono.just(Collections.emptySet());
        }
        return database.sql("SELECT role FROM user_roles WHERE user_id = :userId")
                .bind("userId", userId)
                .map((row, metadata) -> row.get("role", String.class))
                .all()
                .collectList()
                .map(rawRoles -> {
                    EnumSet<TeamRole> roles = EnumSet.noneOf(TeamRole.class);
                    for (String raw : rawRoles) {
                        TeamRole.parse(raw).ifPresent(roles::add);
                    }
                    return Collections.unmodifiableSet(roles);
                });
    }

    public Mono<Map<Long, Set<TeamRole>>> findRolesByUserIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Mono.just(Map.of());
        }
        List<Long> validIds = userIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        if (validIds.isEmpty()) {
            return Mono.just(Map.of());
        }
        return database.sql("SELECT user_id, role FROM user_roles WHERE user_id IN (:userIds)")
                .bind("userIds", validIds)
                .map((row, metadata) -> Map.entry(
                        row.get("user_id", Long.class),
                        row.get("role", String.class)))
                .all()
                .collectList()
                .map(entries -> {
                    Map<Long, EnumSet<TeamRole>> grouped = new LinkedHashMap<>();
                    for (var entry : entries) {
                        if (entry.getKey() == null) {
                            continue;
                        }
                        TeamRole.parse(entry.getValue()).ifPresent(role ->
                                grouped.computeIfAbsent(entry.getKey(), ignored -> EnumSet.noneOf(TeamRole.class))
                                        .add(role));
                    }
                    Map<Long, Set<TeamRole>> result = new LinkedHashMap<>();
                    grouped.forEach((id, roles) -> result.put(id, Collections.unmodifiableSet(roles)));
                    return result;
                });
    }

    public Mono<Void> replaceRoles(Long userId, Set<TeamRole> roles, Long grantedBy) {
        if (userId == null || userId <= 0) {
            return Mono.error(new IllegalArgumentException("用户ID无效"));
        }
        Set<TeamRole> targetRoles = roles == null ? Collections.emptySet() : roles;
        Mono<Long> deleteExisting = database.sql("DELETE FROM user_roles WHERE user_id = :userId")
                .bind("userId", userId)
                .fetch()
                .rowsUpdated();
        if (targetRoles.isEmpty()) {
            return deleteExisting.then();
        }
        return deleteExisting.thenMany(Flux.fromIterable(targetRoles)
                .concatMap(role -> insertRole(userId, role, grantedBy)))
                .then();
    }

    public Mono<Void> grantRole(Long userId, TeamRole role, Long grantedBy) {
        if (userId == null || userId <= 0 || role == null) {
            return Mono.error(new IllegalArgumentException("用户ID或角色无效"));
        }
        return insertRole(userId, role, grantedBy).then();
    }

    public Mono<Long> countUsersWithRole(TeamRole role) {
        if (role == null) {
            return Mono.just(0L);
        }
        return database.sql("SELECT COUNT(*) AS cnt FROM user_roles WHERE role = :role")
                .bind("role", role.name())
                .map((row, metadata) -> row.get("cnt", Long.class))
                .one()
                .defaultIfEmpty(0L);
    }

    private Mono<Long> insertRole(Long userId, TeamRole role, Long grantedBy) {
        DatabaseClient.GenericExecuteSpec spec = database.sql("""
                INSERT IGNORE INTO user_roles (user_id, role, granted_by)
                VALUES (:userId, :role, :grantedBy)
                """)
                .bind("userId", userId)
                .bind("role", role.name());
        if (grantedBy != null && grantedBy > 0) {
            spec = spec.bind("grantedBy", grantedBy);
        } else {
            spec = spec.bindNull("grantedBy", Long.class);
        }
        return spec.fetch().rowsUpdated();
    }
}
