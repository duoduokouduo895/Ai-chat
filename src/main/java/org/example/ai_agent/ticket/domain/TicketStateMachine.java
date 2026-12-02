package org.example.ai_agent.ticket.domain;

import java.util.Objects;

/**
 * 纯领域四态工单状态机：严格约束状态跃迁与操作者角色边界，无任何框架依赖。
 */
public final class TicketStateMachine {

    private TicketStateMachine() {
    }

    public static void assertCanClaim(TicketStatus current, Long currentAssigneeId, boolean isMaintainer) {
        if (!isMaintainer) {
            throw new SecurityException("仅维护者可以接单处理工单");
        }
        if (current != TicketStatus.OPEN || currentAssigneeId != null) {
            throw new IllegalStateException("该工单已被接单或当前状态不允许接单");
        }
    }

    public static void assertCanTakeOver(TicketStatus current, Long actorUserId, Long currentAssigneeId,
                                         boolean actorIsMaintainer, boolean currentAssigneeIsMaintainer) {
        if (!actorIsMaintainer) {
            throw new SecurityException("仅维护者可以接管处理中工单");
        }
        if (current != TicketStatus.IN_PROGRESS) {
            throw new IllegalStateException("仅处理中状态的工单支持接管");
        }
        if (actorUserId != null && Objects.equals(actorUserId, currentAssigneeId)) {
            throw new IllegalStateException("你已是当前工单负责人，无需接管");
        }
        if (currentAssigneeId != null && currentAssigneeIsMaintainer) {
            throw new IllegalStateException("当前接单维护者仍具备处理权限，无需接管");
        }
    }

    public static void assertCanMarkPendingConfirmation(TicketStatus current, Long actorUserId,
                                                        Long assigneeId, boolean isMaintainer) {
        if (!isMaintainer) {
            throw new SecurityException("仅维护者可将工单提交待确认");
        }
        if (actorUserId == null || !Objects.equals(actorUserId, assigneeId)) {
            throw new SecurityException("仅当前接单维护者可将工单提交待确认");
        }
        if (current != TicketStatus.IN_PROGRESS) {
            throw new IllegalStateException("仅处理中状态的工单可提交待确认");
        }
    }

    public static void assertCanConfirmClose(TicketStatus current, Long actorUserId, Long requesterId) {
        if (actorUserId == null || !Objects.equals(actorUserId, requesterId)) {
            throw new SecurityException("仅提单成员可确认解决并关闭工单");
        }
        if (current != TicketStatus.PENDING_CONFIRMATION) {
            throw new IllegalStateException("仅待确认状态的工单可确认关闭");
        }
    }

    public static void assertCanReopen(TicketStatus current, Long actorUserId, Long requesterId) {
        if (actorUserId == null || !Objects.equals(actorUserId, requesterId)) {
            throw new SecurityException("仅提单成员可反馈未解决并退回处理");
        }
        if (current != TicketStatus.PENDING_CONFIRMATION) {
            throw new IllegalStateException("仅待确认状态的工单可退回处理中");
        }
    }

    public static void assertCanComment(TicketStatus current, Long actorUserId, Long requesterId,
                                        boolean isMaintainer, TicketCommentVisibility visibility) {
        if (current == TicketStatus.CLOSED) {
            throw new IllegalStateException("工单已关闭，无法继续回复");
        }
        if (visibility == TicketCommentVisibility.INTERNAL) {
            if (!isMaintainer) {
                throw new SecurityException("仅维护者可添加内部备注");
            }
            return;
        }
        boolean isRequester = actorUserId != null && Objects.equals(actorUserId, requesterId);
        if (!isRequester && !isMaintainer) {
            throw new SecurityException("无权回复该工单");
        }
    }

    public static void assertCanView(Long actorUserId, Long requesterId, boolean isMaintainer) {
        if (isMaintainer) {
            return;
        }
        if (actorUserId == null || !Objects.equals(actorUserId, requesterId)) {
            throw new SecurityException("无权查看该工单");
        }
    }

    public static void assertCanPublishKnowledge(TicketStatus current, boolean isMaintainer) {
        if (!isMaintainer) {
            throw new SecurityException("仅维护者可将已关闭工单整理为知识条目");
        }
        if (current != TicketStatus.CLOSED) {
            throw new IllegalStateException("仅已关闭状态的工单可整理发布为知识条目");
        }
    }
}
