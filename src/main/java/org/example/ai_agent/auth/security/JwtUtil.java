package org.example.ai_agent.auth.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.time.Duration;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

@Slf4j
@Component
public class JwtUtil {

    private final JwtConfig jwtConfig;
    private final SecretKey key;
    private final JwtParser parser;

    public JwtUtil(JwtConfig jwtConfig) {
        this.jwtConfig = jwtConfig;
        String secret = jwtConfig.getSecret();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT密钥配置为空");
        }

        try {
            key = Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(secret));
            parser = Jwts.parser().verifyWith(key).build();
        } catch (JwtException | IllegalArgumentException error) {
            throw new IllegalStateException("JWT密钥配置无效", error);
        }
    }

    public String getIdFromToken(String token) {
        return readClaim(token, Claims::getId);
    }

    public Long getUserIdFromToken(String token) {
        return readClaim(token, claims -> claims.get("userId", Long.class));
    }

    /** Strict authentication for business requests. */
    public AuthenticationClaims parseAuthenticationClaims(String token) {
        try {
            return toAuthenticationClaims(parser.parseSignedClaims(cleanToken(token)).getPayload());
        } catch (JwtException | IllegalArgumentException error) {
            throw new InvalidAuthenticationTokenException("Token签名或有效期无效", error);
        }
    }

    /** Verified claims used by the refresh filter, including signed tokens that have expired. */
    RefreshClaims parseForRefresh(String token) {
        try {
            Claims claims = parseClaimsAllowingExpiredToken(token);
            return new RefreshClaims(toAuthenticationClaims(claims), claims);
        } catch (JwtException | IllegalArgumentException error) {
            throw new InvalidAuthenticationTokenException("Token签名或Claim无效", error);
        }
    }

    boolean isInRefreshWindow(RefreshClaims token) {
        long expiration = token.signedClaims().getExpiration().getTime();
        long window = refreshWindowMillis();
        long now = System.currentTimeMillis();
        return now > expiration - window && now < expiration + window;
    }

    IssuedToken refreshToken(RefreshClaims token) {
        if (!isInRefreshWindow(token)) {
            throw new InvalidAuthenticationTokenException("Token不在刷新窗口内");
        }
        return signToken(token.authentication().username(), token.signedClaims());
    }

    public Duration refreshSessionTtl(IssuedToken token) {
        long ttlMillis = token.expirationMillis() + refreshWindowMillis() - System.currentTimeMillis();
        if (ttlMillis <= 0) {
            throw new InvalidAuthenticationTokenException("Token刷新会话已过期");
        }
        return Duration.ofMillis(ttlMillis);
    }

    private long refreshWindowMillis() {
        Long configuredWindow = jwtConfig.getRefreshWindow();
        return configuredWindow == null ? 0L : configuredWindow;
    }

    private <T> T readClaim(String token, Function<Claims, T> read) {
        try {
            return read.apply(parseClaimsAllowingExpiredToken(token));
        } catch (JwtException | IllegalArgumentException | InvalidAuthenticationTokenException error) {
            log.debug("Token声明读取失败: errorType={}", error.getClass().getSimpleName());
            return null;
        }
    }

    private Claims parseClaimsAllowingExpiredToken(String token) {
        try {
            return parser.parseSignedClaims(cleanToken(token)).getPayload();
        } catch (ExpiredJwtException expired) {
            return expired.getClaims();
        }
    }

    private String cleanToken(String token) {
        String cleaned = token == null ? "" : token.trim();
        if (cleaned.isEmpty()) {
            throw new InvalidAuthenticationTokenException("Token为空");
        }
        return cleaned;
    }

    private AuthenticationClaims toAuthenticationClaims(Claims claims) {
        String username = requiredText(claims.getSubject(), "subject");
        String jti = requiredText(claims.getId(), "jti");
        if (claims.getExpiration() == null) {
            throw new InvalidAuthenticationTokenException("缺少必要Claim: expiration");
        }
        String principalType = requiredText(claims.get("principalType", String.class), "principalType");
        return switch (principalType.toUpperCase(Locale.ROOT)) {
            case "USER" -> new AuthenticationClaims(username, jti, "USER",
                    positiveId(claims.get("userId"), "userId"), null,
                    Boolean.TRUE.equals(claims.get("isGuest", Boolean.class)));
            case "ADMIN" -> new AuthenticationClaims(username, jti, "ADMIN",
                    null, positiveId(claims.get("adminId"), "adminId"), false);
            default -> throw new InvalidAuthenticationTokenException("principalType无效");
        };
    }

    private String requiredText(String value, String claimName) {
        if (value == null || value.isBlank()) {
            throw new InvalidAuthenticationTokenException("缺少必要Claim: " + claimName);
        }
        return value;
    }

    private Long positiveId(Object value, String claimName) {
        if (value instanceof Number number && number.longValue() > 0) {
            return number.longValue();
        }
        if (value instanceof String text) {
            try {
                long parsed = Long.parseLong(text.trim());
                if (parsed > 0) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
                // Use the same error for missing and malformed identifiers.
            }
        }
        throw new InvalidAuthenticationTokenException("缺少有效Claim: " + claimName);
    }

    public IssuedToken generateToken(String username, Long userId, boolean guest) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("principalType", "USER");
        claims.put("isGuest", guest);
        if (userId != null) {
            claims.put("userId", userId);
        }
        return signToken(username, claims);
    }

    public IssuedToken generateAdminToken(String username, Long adminId) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("principalType", "ADMIN");
        claims.put("adminId", adminId);
        claims.put("role", "ROLE_ADMIN");
        return signToken(username, claims);
    }

    private IssuedToken signToken(String username, Map<String, Object> claims) {
        if (username == null || username.trim().isEmpty()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        Long lifetime = jwtConfig.getExpiration();
        if (lifetime == null || lifetime <= 0) {
            throw new IllegalStateException("JWT过期时间配置无效: " + lifetime);
        }

        String jti = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        // JWT payload timestamps use seconds.
        long expirationMillis = Math.floorDiv(now + lifetime, 1000) * 1000;
        String value = Jwts.builder()
                .claims(claims)
                .id(jti)
                .subject(username)
                .issuedAt(new Date(now))
                .expiration(new Date(expirationMillis))
                .signWith(key)
                .compact();
        return new IssuedToken(value, jti, expirationMillis);
    }

    public record AuthenticationClaims(String username, String jti, String principalType,
                                       Long userId, Long adminId, boolean guest) {
    }

    record RefreshClaims(AuthenticationClaims authentication, Claims signedClaims) {
    }

    public record IssuedToken(String value, String jti, long expirationMillis) {

        public Duration accessTtl() {
            long ttlMillis = expirationMillis - System.currentTimeMillis();
            if (ttlMillis <= 0) {
                throw new InvalidAuthenticationTokenException("Token已过期");
            }
            return Duration.ofMillis(ttlMillis);
        }
    }

    public static class InvalidAuthenticationTokenException extends RuntimeException {
        public InvalidAuthenticationTokenException(String message) {
            super(message);
        }

        public InvalidAuthenticationTokenException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
