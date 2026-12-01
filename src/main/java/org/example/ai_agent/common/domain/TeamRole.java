package org.example.ai_agent.common.domain;

import java.util.Locale;
import java.util.Optional;

/**
 * 团队协作系统中的业务角色。
 * 日常角色为 MEMBER 与 MAINTAINER，ADMIN 负责账号与实例配置；
 * 同一业务账号可同时兼任多个角色（例如 MEMBER + MAINTAINER + ADMIN）。
 */
public enum TeamRole {
    MEMBER,
    MAINTAINER,
    ADMIN;

    public String authorityName() {
        return "ROLE_" + name();
    }

    public static Optional<TeamRole> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("ROLE_")) {
            normalized = normalized.substring(5);
        }
        try {
            return Optional.of(TeamRole.valueOf(normalized));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
