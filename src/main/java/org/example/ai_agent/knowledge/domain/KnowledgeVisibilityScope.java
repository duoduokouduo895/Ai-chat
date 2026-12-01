package org.example.ai_agent.knowledge.domain;

import java.util.Locale;
import java.util.Optional;

/**
 * 知识库库级可见范围（首版不做单篇越级放宽）。
 */
public enum KnowledgeVisibilityScope {
    /** 全体团队成员可见（团队手册）。 */
    TEAM_ALL,
    /** 仅维护者可见（内部排障笔记）。 */
    MAINTAINER_ONLY,
    /** 仅创建者可见（兼容历史个人私有库）。 */
    PRIVATE;

    public boolean isTeamAll() {
        return this == TEAM_ALL;
    }

    public boolean isMaintainerOnly() {
        return this == MAINTAINER_ONLY;
    }

    public boolean isPrivate() {
        return this == PRIVATE;
    }

    /** 与历史 is_public 字段保持兼容映射。 */
    public boolean toLegacyPublicFlag() {
        return this == TEAM_ALL;
    }

    public static Optional<KnowledgeVisibilityScope> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(KnowledgeVisibilityScope.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    public static KnowledgeVisibilityScope resolve(String visibilityScope, Boolean legacyIsPublic) {
        Optional<KnowledgeVisibilityScope> parsed = parse(visibilityScope);
        if (parsed.isPresent()) {
            return parsed.get();
        }
        return Boolean.TRUE.equals(legacyIsPublic) ? TEAM_ALL : PRIVATE;
    }
}
