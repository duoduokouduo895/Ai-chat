package org.example.ai_agent.auth.security;

import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.auth.repository.UserRepository;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
public class TokenRefreshFilter implements WebFilter {

    private static final Duration GUEST_ACTIVITY_WRITE_INTERVAL = Duration.ofMinutes(5);
    private static final int GUEST_ACTIVITY_CACHE_PRUNE_THRESHOLD = 10_000;
    private static final Duration OLD_JTI_GRACE_PERIOD = Duration.ofSeconds(60);

    private final JwtUtil jwtUtil;
    private final ReactiveStringRedisTemplate redisTemplate;
    private final UserRepository userRepository;
    private final ConcurrentMap<Long, Long> guestActivityWriteTimes = new ConcurrentHashMap<>();

    public TokenRefreshFilter(JwtUtil jwtUtil,
                              ReactiveStringRedisTemplate redisTemplate,
                              UserRepository userRepository) {
        this.jwtUtil = jwtUtil;
        this.redisTemplate = redisTemplate;
        this.userRepository = userRepository;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        exchange.getResponse().beforeCommit(() -> checkAndRefreshToken(exchange));
        return chain.filter(exchange);
    }

    private Mono<Void> checkAndRefreshToken(ServerWebExchange exchange) {
        String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return Mono.empty();
        }

        JwtUtil.RefreshClaims token;
        try {
            token = jwtUtil.parseForRefresh(authHeader.substring(7));
        } catch (JwtUtil.InvalidAuthenticationTokenException invalid) {
            return Mono.empty();
        }
        return refreshTokenIfNeeded(exchange, token)
                .then(Mono.defer(() -> touchGuestActivity(token.authentication())));
    }

    private Mono<Void> touchGuestActivity(JwtUtil.AuthenticationClaims claims) {
        if (!claims.guest()) {
            return Mono.empty();
        }

        Long userId = claims.userId();
        long nowMillis = System.currentTimeMillis();
        if (!shouldWriteGuestActivity(userId, nowMillis)) {
            return Mono.empty();
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime writeThreshold = now.minus(GUEST_ACTIVITY_WRITE_INTERVAL);
        return userRepository.touchGuestLastActiveAt(userId, now, writeThreshold)
                .onErrorResume(error -> {
                    log.warn("游客活跃时间更新失败: errorType={}", error.getClass().getSimpleName());
                    return Mono.empty();
                })
                .then();
    }

    private boolean shouldWriteGuestActivity(Long userId, long nowMillis) {
        AtomicBoolean shouldWrite = new AtomicBoolean(false);
        long intervalMillis = GUEST_ACTIVITY_WRITE_INTERVAL.toMillis();
        guestActivityWriteTimes.compute(userId, (ignored, previousWriteMillis) -> {
            if (previousWriteMillis == null || nowMillis - previousWriteMillis >= intervalMillis) {
                shouldWrite.set(true);
                return nowMillis;
            }
            return previousWriteMillis;
        });

        if (guestActivityWriteTimes.size() > GUEST_ACTIVITY_CACHE_PRUNE_THRESHOLD) {
            guestActivityWriteTimes.entrySet()
                    .removeIf(entry -> nowMillis - entry.getValue() >= intervalMillis * 2);
        }
        return shouldWrite.get();
    }

    private Mono<Void> refreshTokenIfNeeded(ServerWebExchange exchange, JwtUtil.RefreshClaims token) {
        if (!jwtUtil.isInRefreshWindow(token)) {
            return Mono.empty();
        }

        String refreshKey = TokenRedisKeys.refreshJti(token.authentication().jti());
        return Mono.defer(() -> redisTemplate.opsForValue().getAndDelete(refreshKey))
                .timeout(Duration.ofSeconds(2))
                .flatMap(ignored -> issueRefreshedToken(exchange, token))
                .onErrorResume(error -> {
                    log.warn("Token 刷新失败: path={}, errorType={}",
                            exchange.getRequest().getPath().value(), error.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    private Mono<Void> issueRefreshedToken(ServerWebExchange exchange, JwtUtil.RefreshClaims token) {
        JwtUtil.AuthenticationClaims claims = token.authentication();
        JwtUtil.IssuedToken refreshedToken = jwtUtil.refreshToken(token);
        String newJti = refreshedToken.jti();
        Duration accessTtl = refreshedToken.accessTtl();
        Duration refreshTtl = jwtUtil.refreshSessionTtl(refreshedToken);
        String subject = claims.principalType().equals("ADMIN")
                ? "admin:" + claims.username()
                : claims.username();

        return redisTemplate.opsForValue()
                .setIfAbsent(TokenRedisKeys.jti(newJti), subject, accessTtl)
                .flatMap(saved -> Boolean.TRUE.equals(saved)
                        ? redisTemplate.opsForValue().set(TokenRedisKeys.refreshJti(newJti), subject, refreshTtl)
                        : Mono.error(new IllegalStateException("新JTI注册冲突")))
                .then(registerNewJti(claims.userId(), newJti, refreshTtl))
                // 保留短暂宽限期而非立即删除旧 JTI，避免同窗口内并发在途请求偶发 401
                .then(redisTemplate.expire(TokenRedisKeys.jti(claims.jti()), OLD_JTI_GRACE_PERIOD))
                .then(removeOldJti(claims.userId(), claims.jti()))
                .doOnSuccess(unused -> {
                    exchange.getResponse().getHeaders().set("X-Refreshed-Token", refreshedToken.value());
                    log.debug("Token 刷新成功: path={}", exchange.getRequest().getPath().value());
                });
    }

    private Mono<Void> registerNewJti(Long userId, String newJti, Duration refreshTtl) {
        return userId == null
                ? Mono.empty()
                : redisTemplate.opsForSet().add(TokenRedisKeys.userJtis(userId), newJti)
                        .then(redisTemplate.expire(TokenRedisKeys.userJtis(userId),
                                refreshTtl))
                        .then();
    }

    private Mono<Void> removeOldJti(Long userId, String oldJti) {
        return userId == null
                ? Mono.empty()
                : redisTemplate.opsForSet().remove(TokenRedisKeys.userJtis(userId), oldJti).then();
    }
}
