package org.example.ai_agent.ticket.domain;

import org.example.ai_agent.knowledge.domain.KnowledgeVisibilityScope;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TicketKnowledgeDraftBuilderTest {

    @Test
    void teamAllDraftStrictlyExcludesInternalNotes() {
        List<TicketKnowledgeDraftBuilder.CommentEntry> comments = List.of(
                new TicketKnowledgeDraftBuilder.CommentEntry("member_a", TicketCommentVisibility.PUBLIC, "已按说明升级客户端"),
                new TicketKnowledgeDraftBuilder.CommentEntry("maint_b", TicketCommentVisibility.INTERNAL, "内部排查：Redis 节点 IP 10.9.8.7 内存 OOM")
        );

        String md = TicketKnowledgeDraftBuilder.buildMarkdown(
                "TK-20261202-001",
                "客户端登录超时排查",
                "登录后 30 秒超时",
                "已重启客户端并清理缓存",
                comments,
                KnowledgeVisibilityScope.TEAM_ALL
        );

        assertTrue(md.contains("# 客户端登录超时排查"));
        assertTrue(md.contains("已按说明升级客户端"));
        assertFalse(md.contains("内部排查"));
        assertFalse(md.contains("10.9.8.7"));
        assertFalse(md.contains("仅维护者可见"));
    }

    @Test
    void maintainerOnlyDraftIncludesInternalNotesSection() {
        List<TicketKnowledgeDraftBuilder.CommentEntry> comments = List.of(
                new TicketKnowledgeDraftBuilder.CommentEntry("member_a", TicketCommentVisibility.PUBLIC, "对外回复：已恢复"),
                new TicketKnowledgeDraftBuilder.CommentEntry("maint_b", TicketCommentVisibility.INTERNAL, "内部排查：主从切换超时，已扩容连接池")
        );

        String md = TicketKnowledgeDraftBuilder.buildMarkdown(
                "TK-20261202-002",
                "连接池耗尽故障",
                "接口批量 503",
                "",
                comments,
                KnowledgeVisibilityScope.MAINTAINER_ONLY
        );

        assertTrue(md.contains("对外回复：已恢复"));
        assertTrue(md.contains("## 内部排障备注（仅维护者可见）"));
        assertTrue(md.contains("主从切换超时，已扩容连接池"));
    }

    @Test
    void privateDraftAlsoExcludesInternalNotes() {
        List<TicketKnowledgeDraftBuilder.CommentEntry> comments = List.of(
                new TicketKnowledgeDraftBuilder.CommentEntry("maint_b", TicketCommentVisibility.INTERNAL, "内部秘钥配置")
        );

        String md = TicketKnowledgeDraftBuilder.buildMarkdown(
                "TK-20261202-003",
                "测试标题",
                "描述",
                "",
                comments,
                KnowledgeVisibilityScope.PRIVATE
        );

        assertFalse(md.contains("内部秘钥配置"));
    }

    @Test
    void stateMachineAllowsOnlyMaintainerOnClosedTicket() {
        TicketStateMachine.assertCanPublishKnowledge(TicketStatus.CLOSED, true);

        assertThrows(SecurityException.class,
                () -> TicketStateMachine.assertCanPublishKnowledge(TicketStatus.CLOSED, false));
        assertThrows(IllegalStateException.class,
                () -> TicketStateMachine.assertCanPublishKnowledge(TicketStatus.OPEN, true));
        assertThrows(IllegalStateException.class,
                () -> TicketStateMachine.assertCanPublishKnowledge(TicketStatus.IN_PROGRESS, true));
        assertThrows(IllegalStateException.class,
                () -> TicketStateMachine.assertCanPublishKnowledge(TicketStatus.PENDING_CONFIRMATION, true));
    }
}
