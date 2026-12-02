package org.example.ai_agent.auth.service;

import org.example.ai_agent.admin.dto.AdminUserItemDto;
import org.example.ai_agent.auth.config.AuthPolicyProperties;
import org.example.ai_agent.auth.dto.UserProfileDto;
import org.example.ai_agent.auth.dto.UserRegistrationDto;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.common.domain.PrincipalSource;
import org.example.ai_agent.common.domain.TeamRole;
import org.example.ai_agent.search.service.SearchService;
import org.example.ai_agent.auth.security.JwtUtil;
import org.example.ai_agent.auth.security.TokenRedisKeys;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class UserServiceImpl implements UserService {

    private static final Logger log = LoggerFactory.getLogger(UserServiceImpl.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final ReactiveStringRedisTemplate redisTemplate; // 注入 Redis 模板
    private final SearchService searchService; // 新增：注入SearchService
    private final RegisteredUserCleanupService registeredUserCleanupService;
    private final TeamRoleService teamRoleService;
    private final AuthPolicyProperties authPolicyProperties;

    public UserServiceImpl(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtUtil jwtUtil,
                           ReactiveStringRedisTemplate redisTemplate, SearchService searchService,
                           RegisteredUserCleanupService registeredUserCleanupService) {
        this(userRepository, passwordEncoder, jwtUtil, redisTemplate, searchService,
                registeredUserCleanupService, (TeamRoleService) null, (AuthPolicyProperties) null);
    }

    @Autowired
    public UserServiceImpl(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtUtil jwtUtil,
                           ReactiveStringRedisTemplate redisTemplate, SearchService searchService,
                           RegisteredUserCleanupService registeredUserCleanupService,
                           ObjectProvider<TeamRoleService> teamRoleServiceProvider,
                           ObjectProvider<AuthPolicyProperties> authPolicyPropertiesProvider) {
        this(userRepository, passwordEncoder, jwtUtil, redisTemplate, searchService,
                registeredUserCleanupService,
                teamRoleServiceProvider != null ? teamRoleServiceProvider.getIfAvailable() : null,
                authPolicyPropertiesProvider != null ? authPolicyPropertiesProvider.getIfAvailable() : null);
    }

    UserServiceImpl(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtUtil jwtUtil,
                    ReactiveStringRedisTemplate redisTemplate, SearchService searchService,
                    RegisteredUserCleanupService registeredUserCleanupService,
                    TeamRoleService teamRoleService,
                    AuthPolicyProperties authPolicyProperties) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
        this.redisTemplate = redisTemplate;
        this.searchService = searchService;
        this.registeredUserCleanupService = registeredUserCleanupService;
        this.teamRoleService = teamRoleService;
        this.authPolicyProperties = authPolicyProperties;
    }

    @Override
    @Transactional
    public Mono<Void> registerUser(UserRegistrationDto registrationDto) {
        // 直接注册新用户
        return registerNewUser(registrationDto);
    }



    private Mono<Void> registerNewUser(UserRegistrationDto dto) {
        return userRepository.existsByUsername(dto.getUsername())
                .flatMap(usernameExists -> {
                    if (usernameExists) {
                        return Mono.error(new IllegalArgumentException("用户名已被占用"));
                    }
                    return userRepository.existsByEmail(dto.getEmail());
                })
                .flatMap(emailExists -> {
                    if (emailExists) {
                        return Mono.error(new IllegalArgumentException("邮箱已被占用"));
                    }
                    return encodePassword(dto.getPassword())
                            .flatMap(encodedPassword -> {
                                User user = new User();
                                user.setUsername(dto.getUsername());
                                user.setEmail(dto.getEmail());
                                user.setPassword(encodedPassword);
                                user.setIsGuest(false); // 明确标记非游客
                                return userRepository.save(user);
                            });
                })
                .then();
    }

    @Override
    public Mono<String> loginUser(String username, String password) {
        return userRepository.findByUsername(username)
                .flatMap(user -> matchesPassword(password, user.getPassword())
                        .flatMap(matched -> {
                            if (!Boolean.TRUE.equals(matched)) {
                                return Mono.error(new SecurityException("用户名或密码无效"));
                            }
                            if (isSelfHostedMode()) {
                                if (Boolean.TRUE.equals(user.getIsGuest())) {
                                    return Mono.error(new SecurityException("自托管模式已禁用游客账号登录"));
                                }
                                if (teamRoleService != null) {
                                    return teamRoleService.findRolesByUserId(user.getUserId())
                                            .defaultIfEmpty(Set.of())
                                            .flatMap(roles -> roles.isEmpty()
                                                    ? Mono.error(new SecurityException("该账号尚未加入团队，请联系管理员开通角色"))
                                                    : issueToken(user));
                                }
                            }
                            return issueToken(user);
                        }))
                .switchIfEmpty(Mono.error(new SecurityException("用户名或密码无效")));
    }

    @Override
    @Transactional
    public Mono<AdminUserItemDto> createTeamUserAsAdmin(String username, String rawPassword, String email,
                                                        Set<TeamRole> roles, Long operatorUserId) {
        String normalizedUsername = username == null ? "" : username.trim();
        if (!StringUtils.hasText(normalizedUsername)) {
            return Mono.error(new IllegalArgumentException("用户名不能为空"));
        }
        String normalizedEmail = StringUtils.hasText(email) ? email.trim() : null;
        Set<TeamRole> grantedRoles = (roles == null || roles.isEmpty())
                ? EnumSet.of(TeamRole.MEMBER)
                : EnumSet.copyOf(roles);

        return userRepository.existsByUsername(normalizedUsername)
                .flatMap(usernameExists -> {
                    if (Boolean.TRUE.equals(usernameExists)) {
                        return Mono.error(new IllegalArgumentException("用户名已被占用"));
                    }
                    if (normalizedEmail == null) {
                        return Mono.just(false);
                    }
                    return userRepository.existsByEmail(normalizedEmail);
                })
                .flatMap(emailExists -> {
                    if (Boolean.TRUE.equals(emailExists)) {
                        return Mono.error(new IllegalArgumentException("邮箱已被占用"));
                    }
                    return encodePassword(rawPassword)
                            .flatMap(encoded -> {
                                User user = new User();
                                user.setUsername(normalizedUsername);
                                user.setEmail(normalizedEmail);
                                user.setPassword(encoded);
                                user.setIsGuest(false);
                                LocalDateTime now = LocalDateTime.now();
                                user.setCreatedAt(now);
                                user.setLastActiveAt(now);
                                return userRepository.save(user);
                            });
                })
                .flatMap(saved -> {
                    Mono<Void> grant = teamRoleService != null
                            ? teamRoleService.grantRoles(saved.getUserId(), grantedRoles, operatorUserId)
                            : Mono.empty();
                    return grant.thenReturn(toAdminUserItemDto(saved, grantedRoles));
                });
    }

    @Override
    public Mono<UserProfileDto> getCurrentUserProfile(RequestActorResolver.RequestActor actor) {
        if (actor == null) {
            return Mono.error(new SecurityException("当前用户未认证"));
        }
        if (actor.isRecoveryAdmin()) {
            return Mono.just(new UserProfileDto(
                    null,
                    actor.username(),
                    null,
                    PrincipalSource.RECOVERY_ADMIN.name(),
                    false,
                    List.of(TeamRole.ADMIN.name())
            ));
        }
        Long userId = actor.userId();
        if (userId == null || userId <= 0) {
            return Mono.error(new SecurityException("当前用户身份无效"));
        }
        Mono<Set<TeamRole>> rolesMono = teamRoleService != null
                ? teamRoleService.findRolesByUserId(userId).defaultIfEmpty(Set.of())
                : Mono.just(actor.roles());
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new SecurityException("当前用户不存在")))
                .zipWith(rolesMono)
                .map(tuple -> {
                    User user = tuple.getT1();
                    Set<TeamRole> roles = tuple.getT2();
                    return new UserProfileDto(
                            user.getUserId(),
                            user.getUsername(),
                            user.getEmail(),
                            PrincipalSource.USER.name(),
                            Boolean.TRUE.equals(user.getIsGuest()),
                            roles.stream().map(Enum::name).sorted().toList()
                    );
                });
    }

    private boolean isSelfHostedMode() {
        return authPolicyProperties != null && authPolicyProperties.isSelfHostedMode();
    }

    private AdminUserItemDto toAdminUserItemDto(User user, Set<TeamRole> roles) {
        AdminUserItemDto dto = new AdminUserItemDto();
        dto.setUserId(user.getUserId());
        dto.setUsername(user.getUsername());
        dto.setEmail(user.getEmail());
        dto.setIsGuest(Boolean.TRUE.equals(user.getIsGuest()));
        dto.setRoles(roles.stream().map(Enum::name).sorted().toList());
        dto.setCreatedAt(user.getCreatedAt());
        dto.setLastActiveAt(user.getLastActiveAt());
        return dto;
    }
    
    @Override
    public Mono<Void> logoutUser(String authorizationHeader) {
        // 1. 校验 "Authorization" 请求头
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return Mono.error(new IllegalArgumentException("无效的认证请求头"));
        }

        // 2. 提取 token
        String token = authorizationHeader.substring(7).trim(); // 去除token中的空白字符
        String jti = jwtUtil.getIdFromToken(token);
        Long userId = jwtUtil.getUserIdFromToken(token);

        // 3. 校验 JTI
        if (jti == null) {
            return Mono.error(new IllegalArgumentException("从Token中无法解析出JTI"));
        }

        // 4. 从 Redis 白名单中删除 JTI
        Mono<Long> deleteJti = redisTemplate.delete(TokenRedisKeys.jti(jti), TokenRedisKeys.refreshJti(jti));
        if (userId == null) {
            return deleteJti.then();
        }
        return deleteJti
                .then(redisTemplate.opsForSet().remove(TokenRedisKeys.userJtis(userId), jti))
                .then();
    }

    @Override
    public Mono<Void> deleteRegisteredUserAsAdmin(Long userId) {
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new IllegalArgumentException("用户不存在")))
                .flatMap(user -> {
                    if (Boolean.TRUE.equals(user.getIsGuest())) {
                        return Mono.error(new IllegalArgumentException("游客账号不允许在此处删除"));
                    }

                    return registeredUserCleanupService.cleanup(user)
                            .then(userRepository.deleteById(userId));
                });
    }

    @Override
    public Mono<String> createGuestAndLogin() {
        // 1. 生成游客用户名: Duog_ + UUID的前8位字符
        String shortUuid = UUID.randomUUID().toString().substring(0, 8);
        String guestUsername = "Duog_" + shortUuid;
        String guestPassword = UUID.randomUUID().toString();

        // 记录日志
        log.info("开始创建游客账号");

        // 2. 在独立弹性线程池完成 BCrypt 加密后再保存数据库并签发 token，避免阻塞 Netty EventLoop
        return encodePassword(guestPassword)
                .flatMap(encodedPassword -> {
                    User guestUser = new User();
                    guestUser.setUsername(guestUsername);
                    guestUser.setPassword(encodedPassword);
                    guestUser.setEmail(null); // 游客没有邮箱
                    guestUser.setLastActiveAt(LocalDateTime.now());
                    guestUser.setIsGuest(true); // 标记这是一个游客账号
                    return userRepository.save(guestUser);
                })
                .doOnSuccess(savedUser -> log.info("游客账号创建成功"))
                .flatMap(this::issueToken)
                .onErrorResume(e -> {
                    log.error("创建游客账号失败: errorType={}", e.getClass().getSimpleName());
                    return Mono.error(new RuntimeException("无法创建游客账户，请稍后重试"));
                });
    }

    @Override
    public Mono<String> upgradeGuestUser(UserRegistrationDto registrationDto, Long guestUserId,
                                         String authorizationHeader) {
        if (guestUserId == null || guestUserId <= 0) {
            return Mono.error(new SecurityException("当前游客会话无效"));
        }

        return userRepository.findById(guestUserId)
                .switchIfEmpty(Mono.error(new SecurityException("当前游客账户不存在")))
                .flatMap(user -> {
                    if (!Boolean.TRUE.equals(user.getIsGuest())) {
                        return Mono.error(new IllegalArgumentException("当前账户已完成升级，请直接登录"));
                    }
                    return ensureRegistrationIdentityAvailable(registrationDto, guestUserId)
                            .then(Mono.defer(() -> encodePassword(registrationDto.getPassword())))
                            .flatMap(encodedPassword -> {
                                user.setUsername(registrationDto.getUsername());
                                user.setEmail(registrationDto.getEmail());
                                user.setPassword(encodedPassword);
                                user.setIsGuest(false);
                                user.setLastActiveAt(LocalDateTime.now());
                                return userRepository.save(user);
                            })
                            .flatMap(upgraded -> issueUpgradedToken(upgraded, authorizationHeader));
                });
    }

    private Mono<String> encodePassword(String rawPassword) {
        return Mono.fromCallable(() -> passwordEncoder.encode(rawPassword))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Boolean> matchesPassword(String rawPassword, String encodedPassword) {
        return Mono.fromCallable(() -> passwordEncoder.matches(rawPassword, encodedPassword))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Void> ensureRegistrationIdentityAvailable(UserRegistrationDto dto, Long userId) {
        return userRepository.existsByUsernameAndUserIdNot(dto.getUsername(), userId)
                .flatMap(usernameExists -> {
                    if (Boolean.TRUE.equals(usernameExists)) {
                        return Mono.error(new IllegalArgumentException("用户名已被占用"));
                    }
                    return userRepository.existsByEmailAndUserIdNot(dto.getEmail(), userId);
                })
                .flatMap(emailExists -> Boolean.TRUE.equals(emailExists)
                        ? Mono.error(new IllegalArgumentException("邮箱已被占用"))
                        : Mono.empty());
    }

    private Mono<String> issueUpgradedToken(User user, String authorizationHeader) {
        return issueToken(user)
                .flatMap(newToken -> revokePriorSession(authorizationHeader, user.getUserId())
                        .thenReturn(newToken)
                        .onErrorResume(error -> logoutUser("Bearer " + newToken)
                                .onErrorResume(ignored -> Mono.empty())
                                .then(Mono.error(new GuestUpgradeSessionException(
                                        "游客资料已升级，但会话轮换失败，请使用新账号登录", error)))));
    }

    private Mono<Void> revokePriorSession(String authorizationHeader, Long expectedUserId) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return Mono.error(new IllegalArgumentException("无效的认证请求头"));
        }
        String token = authorizationHeader.substring(7).trim();
        Long tokenUserId = jwtUtil.getUserIdFromToken(token);
        if (!Objects.equals(expectedUserId, tokenUserId)) {
            return Mono.error(new SecurityException("游客会话与当前账户不匹配"));
        }
        return logoutUser(authorizationHeader);
    }

    private Mono<String> issueToken(User user) {
        JwtUtil.IssuedToken token = jwtUtil.generateToken(
                user.getUsername(), user.getUserId(), Boolean.TRUE.equals(user.getIsGuest()));
        String jti = token.jti();
        Duration ttl = token.accessTtl();
        Duration refreshTtl = jwtUtil.refreshSessionTtl(token);

        return redisTemplate.opsForValue().set(TokenRedisKeys.jti(jti), user.getUsername(), ttl)
                .then(redisTemplate.opsForValue().set(TokenRedisKeys.refreshJti(jti), user.getUsername(), refreshTtl))
                .then(redisTemplate.opsForSet().add(TokenRedisKeys.userJtis(user.getUserId()), jti))
                .then(redisTemplate.expire(TokenRedisKeys.userJtis(user.getUserId()), refreshTtl))
                .onErrorMap(error -> {
                    log.error("JTI存储到Redis失败: errorType={}", error.getClass().getSimpleName());
                    return new RuntimeException("无法将认证信息存储到Redis，登录失败", error);
                })
                .thenReturn(token.value());
    }

}
