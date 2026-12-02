package org.example.ai_agent.auth.service;

import org.example.ai_agent.auth.dto.AdminProfileDto;
import org.example.ai_agent.auth.entity.AdminUser;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.AdminUserRepository;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.security.JwtUtil;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.auth.security.TokenRedisKeys;
import org.example.ai_agent.common.domain.PrincipalSource;
import org.example.ai_agent.common.domain.TeamRole;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Service
public class AdminAuthServiceImpl implements AdminAuthService {

    private final AdminUserRepository adminUserRepository;
    private final UserRepository userRepository;
    private final TeamRoleService teamRoleService;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final ReactiveStringRedisTemplate redisTemplate;

    public AdminAuthServiceImpl(AdminUserRepository adminUserRepository,
                                UserRepository userRepository,
                                TeamRoleService teamRoleService,
                                PasswordEncoder passwordEncoder,
                                JwtUtil jwtUtil,
                                ReactiveStringRedisTemplate redisTemplate) {
        this.adminUserRepository = adminUserRepository;
        this.userRepository = userRepository;
        this.teamRoleService = teamRoleService;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
        this.redisTemplate = redisTemplate;
    }

    /**
     * 管理端默认登录：仅验证团队业务账号（users 表）并检查其当前是否拥有 ADMIN 角色。
     * 签发 principalType=USER + userId 的标准业务 Token，绝不跨表回退 admin_users。
     */
    @Override
    public Mono<String> login(String username, String password) {
        return userRepository.findByUsername(username)
                .switchIfEmpty(Mono.error(new SecurityException("团队管理员账号或密码无效")))
                .flatMap(user -> {
                    if (Boolean.TRUE.equals(user.getIsGuest())) {
                        return Mono.error(new SecurityException("游客账号无法登录管理端"));
                    }
                    return Mono.fromCallable(() -> passwordEncoder.matches(password, user.getPassword()))
                            .subscribeOn(Schedulers.boundedElastic())
                            .flatMap(matched -> {
                                if (!Boolean.TRUE.equals(matched)) {
                                    return Mono.error(new SecurityException("团队管理员账号或密码无效"));
                                }
                                return teamRoleService.findRolesByUserId(user.getUserId())
                                        .flatMap(roles -> {
                                            if (!roles.contains(TeamRole.ADMIN)) {
                                                return Mono.error(new SecurityException("当前账号没有管理员权限"));
                                            }
                                            return issueUserToken(user);
                                        });
                            });
                });
    }

    /**
     * 实例恢复登录：仅验证 admin_users 表，沿用旧恢复管理员认证，绝不跨表回退 users。
     */
    @Override
    public Mono<String> recoveryLogin(String username, String password) {
        return adminUserRepository.findByUsername(username)
                .switchIfEmpty(Mono.error(new SecurityException("恢复管理员账号或密码无效")))
                .flatMap(admin -> {
                    if (!AdminUser.STATUS_ACTIVE.equalsIgnoreCase(admin.getStatus())) {
                        return Mono.error(new SecurityException("管理员账号已禁用"));
                    }

                    return Mono.fromCallable(() -> passwordEncoder.matches(password, admin.getPassword()))
                            .subscribeOn(Schedulers.boundedElastic())
                            .flatMap(matched -> {
                                if (!Boolean.TRUE.equals(matched)) {
                                    return Mono.error(new SecurityException("恢复管理员账号或密码无效"));
                                }
                                return issueRecoveryAdminToken(admin)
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
        Long userId = jwtUtil.getUserIdFromToken(token);

        if (jti == null) {
            return Mono.error(new IllegalArgumentException("从Token中无法解析出JTI"));
        }

        Mono<Long> deleteJti = redisTemplate.delete(TokenRedisKeys.jti(jti), TokenRedisKeys.refreshJti(jti));
        if (userId == null) {
            return deleteJti.then();
        }
        return deleteJti
                .then(redisTemplate.opsForSet().remove(TokenRedisKeys.userJtis(userId), jti))
                .then();
    }

    @Override
    public Mono<AdminProfileDto> getCurrentAdmin(RequestActorResolver.RequestActor actor) {
        if (actor == null || !actor.admin()) {
            return Mono.error(new SecurityException("当前账号没有管理员权限"));
        }
        if (actor.source() == PrincipalSource.USER) {
            Long userId = actor.userId();
            if (userId == null || userId <= 0) {
                return Mono.error(new SecurityException("当前用户身份无效"));
            }
            return userRepository.findById(userId)
                    .switchIfEmpty(Mono.error(new SecurityException("管理员账号不存在")))
                    .zipWith(teamRoleService.findRolesByUserId(userId).defaultIfEmpty(Set.of()))
                    .map(tuple -> {
                        User user = tuple.getT1();
                        Set<TeamRole> roles = tuple.getT2();
                        return new AdminProfileDto(
                                null,
                                user.getUserId(),
                                PrincipalSource.USER.name(),
                                user.getUsername(),
                                user.getDisplayName(),
                                user.getEmail(),
                                roles.stream().map(Enum::name).sorted().toList()
                        );
                    });
        }

        Long adminId = actor.adminId();
        Mono<AdminUser> lookup = (adminId != null && adminId > 0)
                ? adminUserRepository.findById(adminId)
                : adminUserRepository.findByUsername(actor.username());
        return lookup
                .switchIfEmpty(Mono.error(new SecurityException("恢复管理员不存在")))
                .map(admin -> new AdminProfileDto(
                        admin.getAdminId(),
                        null,
                        PrincipalSource.RECOVERY_ADMIN.name(),
                        admin.getUsername(),
                        admin.getDisplayName(),
                        admin.getEmail(),
                        List.of(TeamRole.ADMIN.name())
                ));
    }

    @Override
    public Mono<AdminProfileDto> getCurrentAdmin(String username) {
        return adminUserRepository.findByUsername(username)
                .switchIfEmpty(Mono.error(new SecurityException("管理员不存在")))
                .map(admin -> new AdminProfileDto(
                        admin.getAdminId(),
                        null,
                        PrincipalSource.RECOVERY_ADMIN.name(),
                        admin.getUsername(),
                        admin.getDisplayName(),
                        admin.getEmail(),
                        List.of(TeamRole.ADMIN.name())
                ));
    }

    private Mono<String> issueUserToken(User user) {
        JwtUtil.IssuedToken token = jwtUtil.generateToken(user.getUsername(), user.getUserId(), false);
        Duration ttl = token.accessTtl();
        Duration refreshTtl = jwtUtil.refreshSessionTtl(token);
        return redisTemplate.opsForValue()
                .set(TokenRedisKeys.jti(token.jti()), user.getUsername(), ttl)
                .then(redisTemplate.opsForValue()
                        .set(TokenRedisKeys.refreshJti(token.jti()), user.getUsername(), refreshTtl))
                .then(redisTemplate.opsForSet().add(TokenRedisKeys.userJtis(user.getUserId()), token.jti()))
                .then(redisTemplate.expire(TokenRedisKeys.userJtis(user.getUserId()), refreshTtl))
                .thenReturn(token.value());
    }

    private Mono<String> issueRecoveryAdminToken(AdminUser admin) {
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
