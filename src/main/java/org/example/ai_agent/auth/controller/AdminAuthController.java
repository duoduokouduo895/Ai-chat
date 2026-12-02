package org.example.ai_agent.auth.controller;

import jakarta.validation.Valid;
import org.example.ai_agent.auth.dto.AdminLoginDto;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.auth.service.AdminAuthService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/auth")
public class AdminAuthController {

    private final AdminAuthService adminAuthService;
    private final RequestActorResolver requestActorResolver;

    public AdminAuthController(AdminAuthService adminAuthService,
                               RequestActorResolver requestActorResolver) {
        this.adminAuthService = adminAuthService;
        this.requestActorResolver = requestActorResolver;
    }

    /** 默认管理端登录：使用团队业务账号（要求已授予 ADMIN 角色）。 */
    @PostMapping("/login")
    public Mono<ResponseEntity<Map<String, Object>>> login(@Valid @RequestBody AdminLoginDto loginDto) {
        return handleLogin(adminAuthService.login(loginDto.getUsername(), loginDto.getPassword()));
    }

    /** 显式实例恢复登录入口：沿用旧 admin_users 表认证。 */
    @PostMapping("/recovery-login")
    public Mono<ResponseEntity<Map<String, Object>>> recoveryLogin(@Valid @RequestBody AdminLoginDto loginDto) {
        return handleLogin(adminAuthService.recoveryLogin(loginDto.getUsername(), loginDto.getPassword()));
    }

    @PostMapping("/logout")
    public Mono<ResponseEntity<Map<String, Object>>> logout(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorizationHeader) {
        return adminAuthService.logout(authorizationHeader)
                .then(Mono.fromSupplier(() -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", true);
                    response.put("message", "管理员退出成功");
                    return ResponseEntity.ok(response);
                }));
    }

    @GetMapping("/me")
    public Mono<ResponseEntity<Object>> me(Authentication authentication) {
        if (authentication == null) {
            return Mono.just(ResponseEntity.status(401).build());
        }
        return requestActorResolver.resolve(authentication)
                .flatMap(adminAuthService::getCurrentAdmin)
                .map(profile -> ResponseEntity.ok().body((Object) profile))
                .onErrorResume(SecurityException.class, ignored -> Mono.just(ResponseEntity.status(401).build()));
    }

    private Mono<ResponseEntity<Map<String, Object>>> handleLogin(Mono<String> loginMono) {
        return loginMono
                .map(token -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", true);
                    response.put("token", token);
                    return ResponseEntity.ok(response);
                })
                .onErrorResume(SecurityException.class, e -> {
                    Map<String, Object> response = new HashMap<>();
                    response.put("success", false);
                    response.put("message", e.getMessage());
                    return Mono.just(ResponseEntity.status(401).body(response));
                });
    }
}
