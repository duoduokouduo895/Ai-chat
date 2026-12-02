package org.example.ai_agent.ticket.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TicketStateMachineTest {

    @Test
    void claimRequiresMaintainerAndOpenUnassignedTicket() {
        assertThatCode(() -> TicketStateMachine.assertCanClaim(TicketStatus.OPEN, null, true))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> TicketStateMachine.assertCanClaim(TicketStatus.OPEN, null, false))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> TicketStateMachine.assertCanClaim(TicketStatus.IN_PROGRESS, 10L, true))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TicketStateMachine.assertCanClaim(TicketStatus.OPEN, 10L, true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void takeoverRequiresMaintainerInProgressAndIneligiblePreviousAssignee() {
        assertThatCode(() -> TicketStateMachine.assertCanTakeOver(
                TicketStatus.IN_PROGRESS, 21L, 20L, true, false))
                .doesNotThrowAnyException();
        assertThatCode(() -> TicketStateMachine.assertCanTakeOver(
                TicketStatus.IN_PROGRESS, 21L, null, true, false))
                .doesNotThrowAnyException();

        // 非维护者不能接管
        assertThatThrownBy(() -> TicketStateMachine.assertCanTakeOver(
                TicketStatus.IN_PROGRESS, 21L, 20L, false, false))
                .isInstanceOf(SecurityException.class);
        // 原维护者仍在职时不能强抢接管
        assertThatThrownBy(() -> TicketStateMachine.assertCanTakeOver(
                TicketStatus.IN_PROGRESS, 21L, 20L, true, true))
                .isInstanceOf(IllegalStateException.class);
        // 非处理中状态不能接管
        assertThatThrownBy(() -> TicketStateMachine.assertCanTakeOver(
                TicketStatus.PENDING_CONFIRMATION, 21L, 20L, true, false))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void markPendingRequiresAssignedMaintainerAndInProgressState() {
        assertThatCode(() -> TicketStateMachine.assertCanMarkPendingConfirmation(
                TicketStatus.IN_PROGRESS, 20L, 20L, true))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> TicketStateMachine.assertCanMarkPendingConfirmation(
                TicketStatus.IN_PROGRESS, 21L, 20L, true))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> TicketStateMachine.assertCanMarkPendingConfirmation(
                TicketStatus.IN_PROGRESS, 20L, 20L, false))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> TicketStateMachine.assertCanMarkPendingConfirmation(
                TicketStatus.OPEN, 20L, 20L, true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void confirmCloseAndReopenRequireRequesterAndPendingConfirmationState() {
        assertThatCode(() -> TicketStateMachine.assertCanConfirmClose(TicketStatus.PENDING_CONFIRMATION, 10L, 10L))
                .doesNotThrowAnyException();
        assertThatCode(() -> TicketStateMachine.assertCanReopen(TicketStatus.PENDING_CONFIRMATION, 10L, 10L))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> TicketStateMachine.assertCanConfirmClose(TicketStatus.PENDING_CONFIRMATION, 20L, 10L))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> TicketStateMachine.assertCanReopen(TicketStatus.IN_PROGRESS, 10L, 10L))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void commentEnforcesVisibilityAndClosedGuard() {
        assertThatCode(() -> TicketStateMachine.assertCanComment(
                TicketStatus.IN_PROGRESS, 10L, 10L, false, TicketCommentVisibility.PUBLIC))
                .doesNotThrowAnyException();
        assertThatCode(() -> TicketStateMachine.assertCanComment(
                TicketStatus.IN_PROGRESS, 20L, 10L, true, TicketCommentVisibility.INTERNAL))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> TicketStateMachine.assertCanComment(
                TicketStatus.IN_PROGRESS, 10L, 10L, false, TicketCommentVisibility.INTERNAL))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> TicketStateMachine.assertCanComment(
                TicketStatus.IN_PROGRESS, 99L, 10L, false, TicketCommentVisibility.PUBLIC))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> TicketStateMachine.assertCanComment(
                TicketStatus.CLOSED, 20L, 10L, true, TicketCommentVisibility.PUBLIC))
                .isInstanceOf(IllegalStateException.class);
    }
}
