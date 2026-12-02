package org.example.ai_agent.ticket.domain;

import org.example.ai_agent.knowledge.domain.KnowledgeVisibilityScope;

import java.util.List;

/**
 * 纯领域知识回流草稿构建器（无框架依赖）：
 * 严格按目标知识库可见性裁剪输入材料——面向 TEAM_ALL（团队手册）或 PRIVATE 库时绝不纳入 INTERNAL 内部备注，
 * 仅面向 MAINTAINER_ONLY（内部排障笔记）库时才附带内部排查记录。
 */
public final class TicketKnowledgeDraftBuilder {

    private TicketKnowledgeDraftBuilder() {
    }

    public record CommentEntry(String authorName, TicketCommentVisibility visibility, String content) {
    }

    public static boolean allowsInternalNotes(KnowledgeVisibilityScope targetScope) {
        return targetScope == KnowledgeVisibilityScope.MAINTAINER_ONLY;
    }

    public static String buildMarkdown(String ticketNo,
                                       String title,
                                       String description,
                                       String safeTriedSteps,
                                       List<CommentEntry> comments,
                                       KnowledgeVisibilityScope targetScope) {
        boolean includeInternal = allowsInternalNotes(targetScope);
        String safeTitle = normalize(title, "故障排查记录");
        String safeDesc = normalize(description, "（待补充问题现象）");

        StringBuilder md = new StringBuilder();
        md.append("# ").append(safeTitle).append("\n\n");
        if (ticketNo != null && !ticketNo.isBlank()) {
            md.append("> 来源工单：`").append(ticketNo.trim()).append("`\n\n");
        }
        md.append("## 问题现象\n\n").append(safeDesc).append("\n\n");

        if (safeTriedSteps != null && !safeTriedSteps.isBlank()) {
            md.append("## 已尝试排查\n\n").append(safeTriedSteps.trim()).append("\n\n");
        }

        List<CommentEntry> safeComments = comments == null ? List.of() : comments;
        List<CommentEntry> publicComments = safeComments.stream()
                .filter(c -> c != null && c.visibility() == TicketCommentVisibility.PUBLIC
                        && c.content() != null && !c.content().isBlank())
                .toList();

        md.append("## 解决方案与公开说明\n\n");
        if (publicComments.isEmpty()) {
            md.append("（请在此补充最终确认有效的解决步骤与验证方式）\n\n");
        } else {
            for (CommentEntry entry : publicComments) {
                String author = normalize(entry.authorName(), "成员");
                md.append("- **").append(author).append("**：").append(entry.content().trim()).append("\n");
            }
            md.append("\n");
        }

        if (includeInternal) {
            List<CommentEntry> internalComments = safeComments.stream()
                    .filter(c -> c != null && c.visibility() == TicketCommentVisibility.INTERNAL
                            && c.content() != null && !c.content().isBlank())
                    .toList();
            if (!internalComments.isEmpty()) {
                md.append("## 内部排障备注（仅维护者可见）\n\n");
                for (CommentEntry entry : internalComments) {
                    String author = normalize(entry.authorName(), "维护者");
                    md.append("- **").append(author).append("**：").append(entry.content().trim()).append("\n");
                }
                md.append("\n");
            }
        }

        return md.toString().trim() + "\n";
    }

    private static String normalize(String text, String fallback) {
        return text == null || text.isBlank() ? fallback : text.trim();
    }
}
