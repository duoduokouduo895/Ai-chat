package org.example.ai_agent.auth.service;

import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.auth.config.AuthPolicyProperties;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.common.domain.TeamRole;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Set;

/**
 * 首次自托管安装时，若通过环境变量配置了初始管理员且系统中尚无任何具备 ADMIN 角色的团队账号，
 * 自动创建一个可兼任成员/维护者/管理员的首个业务账号。不会覆盖已有用户密码。
 */
@Slf4j
@Component
public class InitialTeamAdminBootstrap {

    private final AuthPolicyProperties authPolicyProperties;
    private final UserRepository userRepository;
    private final TeamRoleService teamRoleService;
    private final PasswordEncoder passwordEncoder;

    public InitialTeamAdminBootstrap(AuthPolicyProperties authPolicyProperties,
                                     UserRepository userRepository,
                                     TeamRoleService teamRoleService,
                                     PasswordEncoder passwordEncoder) {
        this.authPolicyProperties = authPolicyProperties;
        this.userRepository = userRepository;
        this.teamRoleService = teamRoleService;
        this.passwordEncoder = passwordEncoder;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        bootstrapIfNeeded()
                .subscribe(
                        ignored -> { },
                        error -> log.error("初始化首个团队管理员失败: errorType={}", error.getClass().getSimpleName())
                );
    }

    public Mono<Boolean> bootstrapIfNeeded() {
        String username = authPolicyProperties.getBootstrapAdminUsername();
        String password = authPolicyProperties.getBootstrapAdminPassword();
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
            if (authPolicyProperties.isSelfHostedMode()) {
                return teamRoleService.countAdmins()
                        .doOnNext(adminCount -> {
                            if (adminCount == null || adminCount == 0) {
                                log.warn("自托管模式已开启但系统尚无团队管理员，且未配置 APP_AUTH_BOOTSTRAP_ADMIN_USERNAME/PASSWORD；"
                                        + "请通过环境变量初始化首个管理员或使用实例恢复账号登录管理端开通成员。");
                            }
                        })
                        .thenReturn(false);
            }
            return Mono.just(false);
        }

        if (password.trim().length() < 8) {
            log.warn("首个团队管理员引导跳过：APP_AUTH_BOOTSTRAP_ADMIN_PASSWORD 长度不足 8 位，请配置强口令后重启");
            return Mono.just(false);
        }

        String normalizedUsername = username.trim();
        String email = StringUtils.hasText(authPolicyProperties.getBootstrapAdminEmail())
                ? authPolicyProperties.getBootstrapAdminEmail().trim()
                : normalizedUsername + "@local.team";

        return teamRoleService.countAdmins()
                .flatMap(adminCount -> {
                    if (adminCount != null && adminCount > 0) {
                        return Mono.just(false);
                    }
                    return userRepository.findByUsername(normalizedUsername)
                            .flatMap(existing -> {
                                log.warn("首个团队管理员引导跳过：配置的账号已存在");
                                return Mono.just(false);
                            })
                            .switchIfEmpty(Mono.defer(() -> createInitialAdmin(normalizedUsername, password, email)));
                });
    }

    private Mono<Boolean> createInitialAdmin(String username, String rawPassword, String email) {
        return Mono.fromCallable(() -> passwordEncoder.encode(rawPassword))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(encoded -> {
                    User user = new User();
                    user.setUsername(username);
                    user.setPassword(encoded);
                    user.setEmail(email);
                    user.setIsGuest(false);
                    LocalDateTime now = LocalDateTime.now();
                    user.setCreatedAt(now);
                    user.setLastActiveAt(now);
                    return userRepository.save(user);
                })
                .flatMap(saved -> {
                    Set<TeamRole> roles = EnumSet.of(TeamRole.MEMBER, TeamRole.MAINTAINER, TeamRole.ADMIN);
                    return teamRoleService.grantRoles(saved.getUserId(), roles, saved.getUserId())
                            .doOnSuccess(ignored -> log.info("已初始化首个团队管理员账号"))
                            .thenReturn(true);
                });
    }
}
