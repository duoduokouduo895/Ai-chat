package org.example.ai_agent.auth.service;

import org.example.ai_agent.auth.dto.AdminProfileDto;
import org.example.ai_agent.auth.security.RequestActorResolver;
import reactor.core.publisher.Mono;

public interface AdminAuthService {
    /** 团队业务账号登录管理端（要求 users 表账号拥有 ADMIN 角色，不跨表回退 admin_users）。 */
    Mono<String> login(String username, String password);

    /** 实例恢复登录入口（仅查 admin_users 表，不跨表回退 users）。 */
    Mono<String> recoveryLogin(String username, String password);

    Mono<Void> logout(String authorizationHeader);

    Mono<AdminProfileDto> getCurrentAdmin(RequestActorResolver.RequestActor actor);

    Mono<AdminProfileDto> getCurrentAdmin(String username);
}
