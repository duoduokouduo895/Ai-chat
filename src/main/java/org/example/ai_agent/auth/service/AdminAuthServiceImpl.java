package org.example.ai_agent.auth.service;

import org.example.ai_agent.auth.dto.AdminProfileDto;
import org.example.ai_agent.auth.entity.AdminUser;
import org.example.ai_agent.auth.repository.AdminUserRepository;
import org.example.ai_agent.auth.security.JwtUtil;
import org.example.ai_agent.auth.security.TokenRedisKeys;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.time.LocalDateTime;

@Service
public class AdminAuthServiceImpl implements AdminAuthService {

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final ReactiveStringRedisTemplate redisTemplate;

    public AdminAuthServiceImpl(AdminUserRepository adminUserRepository,
                                PasswordEncoder passwordEncoder,
                                JwtUtil jwtUtil,
                                ReactiveStringRedisTemplate redisTemplate) {
        this.adminUserRepository = adminUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public Mono<String> login(String username, String password) {
        return adminUserRepository.findByUsername(username)
                .switchIfEmpty(Mono.error(new SecurityException("管理员账号或密码无效")))
                .flatMap(admin -> {
                    if (!AdminUser.STATUS_ACTIVE.equalsIgnoreCase(admin.getStatus())) {
                        return Mono.error(new SecurityException("管理员账号已禁用"));
                    }

                    return Mono.fromCallable(() -> passwordEncoder.matches(password, admin.getPassword()))
                            .subscribeOn(Schedulers.boundedElastic())
                            .flatMap(matched -> {
                                if (!Boolean.TRUE.equals(matched)) {
                                    return Mono.error(new SecurityException("管理员账号或密码无效"));
                                }
                                return issueAdminToken(admin)
                                        .flatMap(token -> adminUserRepository.updateLastLoginAt(admin.getAdminId(), LocalDateTime.now())
                                                .thenReturn(token));
                            });
                });
    }

    @Override
    public Mono<Void> logout(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return Mono.error(new IllegalArgumentException("无效的认证请求头"));
        }

        String token = authorizationHeader.substring(7).trim();
        String jti = jwtUtil.getIdFromToken(token);

        if (jti == null) {
            return Mono.error(new IllegalArgumentException("从Token中无法解析出JTI"));
        }

        return redisTemplate.delete(TokenRedisKeys.jti(jti), TokenRedisKeys.refreshJti(jti)).then();
    }

    @Override
    public Mono<AdminProfileDto> getCurrentAdmin(String username) {
        return adminUserRepository.findByUsername(username)
                .switchIfEmpty(Mono.error(new SecurityException("管理员不存在")))
                .map(admin -> new AdminProfileDto(
                        admin.getAdminId(),
                        admin.getUsername(),
                        admin.getDisplayName(),
                        admin.getEmail()
                ));
    }

    private Mono<String> issueAdminToken(AdminUser admin) {
        JwtUtil.IssuedToken token = jwtUtil.generateAdminToken(admin.getUsername(), admin.getAdminId());
        String subject = "admin:" + admin.getUsername();
        Duration ttl = token.accessTtl();
        Duration refreshTtl = jwtUtil.refreshSessionTtl(token);
        return redisTemplate.opsForValue()
                .set(TokenRedisKeys.jti(token.jti()), subject, ttl)
                .then(redisTemplate.opsForValue()
                        .set(TokenRedisKeys.refreshJti(token.jti()), subject, refreshTtl))
                .thenReturn(token.value());
    }
}
