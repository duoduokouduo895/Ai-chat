package org.example.ai_agent.auth.controller;

import jakarta.validation.Valid;
import org.example.ai_agent.auth.config.AuthPolicyProperties;
import org.example.ai_agent.auth.dto.UserLoginDto;
import org.example.ai_agent.auth.dto.UserProfileDto;
import org.example.ai_agent.auth.dto.UserRegistrationDto;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.auth.service.UserService;
import org.example.ai_agent.common.admission.ChatAdmissionException;
import org.example.ai_agent.common.admission.GuestCreationAdmissionService;
import org.example.ai_agent.auth.service.GuestUpgradeSessionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final GuestCreationAdmissionService guestCreationAdmissionService;
    private final AuthPolicyProperties authPolicyProperties;
    private final RequestActorResolver requestActorResolver;

    public UserController(UserService userService, GuestCreationAdmissionService guestCreationAdmissionService) {
        this(userService, guestCreationAdmissionService, (AuthPolicyProperties) null, (RequestActorResolver) null);
    }

    @Autowired
    public UserController(UserService userService,
                          GuestCreationAdmissionService guestCreationAdmissionService,
                          ObjectProvider<AuthPolicyProperties> authPolicyPropertiesProvider,
                          ObjectProvider<RequestActorResolver> requestActorResolverProvider) {
        this(userService,
                guestCreationAdmissionService,
                authPolicyPropertiesProvider != null ? authPolicyPropertiesProvider.getIfAvailable() : null,
                requestActorResolverProvider != null ? requestActorResolverProvider.getIfAvailable() : null);
    }

    UserController(UserService userService,
                   GuestCreationAdmissionService guestCreationAdmissionService,
                   AuthPolicyProperties authPolicyProperties,
                   RequestActorResolver requestActorResolver) {
        this.userService = userService;
        this.guestCreationAdmissionService = guestCreationAdmissionService;
        this.authPolicyProperties = authPolicyProperties;
        this.requestActorResolver = requestActorResolver;
    }

    @GetMapping("/auth-policy")
    public Mono<ResponseEntity<Map<String, Object>>> getAuthPolicy() {
        boolean selfHosted = isSelfHostedMode();
        Map<String, Object> response = new HashMap<>();
        response.put("selfHostedMode", selfHosted);
        response.put("publicRegistrationEnabled", !selfHosted);
        response.put("guestLoginEnabled", !selfHosted);
        return Mono.just(ResponseEntity.ok(response));
    }

    @PostMapping("/register")
    public Mono<ResponseEntity<Map<String, Object>>> registerUser(@Valid @RequestBody UserRegistrationDto registrationDto) {
        if (isSelfHostedMode()) {
            return Mono.just(ResponseEntity.status(403)
                    .body(errorResponse("当前实例已启用自托管团队模式，公开注册已关闭，请联系管理员开通账号")));
        }
        return userService.registerUser(registrationDto)
                .then(Mono.fromCallable(() -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", true);
                    return ResponseEntity.ok().body(response);
                }))
                .onErrorResume(IllegalArgumentException.class, e -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", false);
                    response.put("message", e.getMessage());
                    return Mono.just(ResponseEntity.badRequest().body(response));
                })
                .onErrorResume(e -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", false);
                    response.put("message", "注册失败，请稍后重试");
                    return Mono.just(ResponseEntity.status(500).body(response));
                });
    }

    /**
     * 用当前游客 Token 升级同一条用户记录，避免会话和消息归属丢失。
     */
    @PostMapping("/guest/upgrade")
    public Mono<ResponseEntity<Map<String, Object>>> upgradeGuestUser(
            @Valid @RequestBody UserRegistrationDto registrationDto,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorizationHeader,
            Authentication authentication) {
        if (isSelfHostedMode()) {
            return Mono.just(ResponseEntity.status(403)
                    .body(errorResponse("当前实例已启用自托管团队模式，游客升级已关闭")));
        }
        return resolveAuthenticatedUserId(authentication)
                .flatMap(guestUserId -> userService.upgradeGuestUser(registrationDto, guestUserId, authorizationHeader))
                .map(token -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", true);
                    response.put("token", token);
                    response.put("message", "账户升级成功，已保留原会话");
                    return ResponseEntity.ok(response);
                })
                .onErrorResume(IllegalArgumentException.class, error -> Mono.just(ResponseEntity.badRequest()
                        .body(errorResponse(error.getMessage()))))
                .onErrorResume(SecurityException.class, error -> Mono.just(ResponseEntity.status(403)
                        .body(errorResponse(error.getMessage()))))
                .onErrorResume(GuestUpgradeSessionException.class, error -> Mono.just(ResponseEntity.status(503)
                        .body(errorResponse("账户已升级，但会话更新失败，请使用新账号登录"))))
                .onErrorResume(error -> {
                    org.slf4j.LoggerFactory.getLogger(UserController.class)
                            .error("Unexpected error during guest upgrade", error);
                    return Mono.just(ResponseEntity.status(500)
                            .body(errorResponse("账户升级失败，请稍后重试")));
                });
    }

    @PostMapping("/login")
    public Mono<ResponseEntity<Map<String, Object>>> loginUser(@Valid @RequestBody UserLoginDto loginDto) {
        return userService.loginUser(loginDto.getUsername(), loginDto.getPassword())
                .map(token -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", true);
                    response.put("token", token);
                    return ResponseEntity.ok().body(response);
                })
                .onErrorResume(SecurityException.class, e -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", false);
                    response.put("message", e.getMessage());
                    return Mono.just(ResponseEntity.status(401).body(response));
                })
                .onErrorResume(e -> {
                    org.slf4j.LoggerFactory.getLogger(UserController.class).error("Unexpected error during login", e);
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", false);
                    response.put("message", "登录失败，请稍后重试");
                    return Mono.just(ResponseEntity.status(500).body(response));
                });
    }

    /**
     * 游客一键体验登录。
     * 后台将自动生成游客账号，并返回可用的 JWT Token。
     * @return 包含生成的 token 的响应
     */
    @PostMapping("/guest")
    public Mono<ResponseEntity<Map<String, Object>>> createGuestAndLogin(ServerWebExchange exchange) {
        if (isSelfHostedMode()) {
            return Mono.just(ResponseEntity.status(403)
                    .body(errorResponse("当前实例已启用自托管团队模式，游客登录已关闭")));
        }
        return guestCreationAdmissionService.admit(exchange)
                .then(Mono.defer(userService::createGuestAndLogin))
                .map(token -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", true);
                    response.put("token", token);
                    response.put("message", "游客账号创建成功");
                    return ResponseEntity.ok().body(response);
                })
                .onErrorResume(ChatAdmissionException.class, e -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", false);
                    response.put("message", e.getReason());
                    return Mono.just(ResponseEntity.status(e.getStatusCode()).body(response));
                })
                .onErrorResume(e -> {
                    org.slf4j.LoggerFactory.getLogger(UserController.class).error("Unexpected error during guest login", e);
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", false);
                    response.put("message", "创建游客账户失败，请稍后重试");
                    return Mono.just(ResponseEntity.status(500).body(response));
                });
    }

    /**
     * 用户登出。
     * @param authorizationHeader 包含 "Bearer " token 的认证头。
     * @return 成功或失败的响应。
     */
    @PostMapping("/logout")
    public Mono<ResponseEntity<Map<String, Object>>> logoutUser(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorizationHeader) {
        return userService.logoutUser(authorizationHeader)
                .then(Mono.fromCallable(() -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", true);
                    response.put("message", "Logout successful");
                    return ResponseEntity.ok(response);
                }))
                .onErrorResume(e -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", false);
                    response.put("message", "退出登录失败");
                    return Mono.just(ResponseEntity.status(400).body(response));
                });
    }

    /**
     * 获取当前认证用户的基本信息与实时团队角色。
     * 同时兼容既有前端心跳检测（响应体包含 username 字段）。
     */
    @GetMapping("/me")
    public Mono<ResponseEntity<Object>> getMe() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .flatMap(authentication -> {
                    if (requestActorResolver == null) {
                        Map<String, String> response = new HashMap<>();
                        response.put("username", authentication.getName());
                        return Mono.just(ResponseEntity.ok().body((Object) response));
                    }
                    return requestActorResolver.resolve(authentication)
                            .flatMap(userService::getCurrentUserProfile)
                            .map(profile -> ResponseEntity.ok().body((Object) profile))
                            .onErrorResume(SecurityException.class, ignored -> Mono.just(ResponseEntity.status(401).build()));
                })
                .defaultIfEmpty(ResponseEntity.status(401).build());
    }

    private Mono<Long> resolveAuthenticatedUserId(Authentication authentication) {
        if (authentication == null || !(authentication.getDetails() instanceof Number userId)
                || userId.longValue() <= 0) {
            return Mono.error(new SecurityException("当前游客会话无效"));
        }
        return Mono.just(userId.longValue());
    }

    private boolean isSelfHostedMode() {
        return authPolicyProperties != null && authPolicyProperties.isSelfHostedMode();
    }

    private Map<String, Object> errorResponse(String message) {
        Map<String, Object> response = new HashMap<>();
        response.put("success", false);
        response.put("message", message);
        return response;
    }
}


