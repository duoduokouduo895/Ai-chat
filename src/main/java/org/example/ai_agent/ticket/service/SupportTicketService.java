package org.example.ai_agent.ticket.service;

import org.example.ai_agent.ticket.dto.CreateTicketRequest;
import org.example.ai_agent.ticket.dto.TicketActionRequests;
import org.example.ai_agent.ticket.dto.TicketCommentDto;
import org.example.ai_agent.ticket.dto.TicketDetailDto;
import org.example.ai_agent.ticket.dto.TicketDraftDto;
import org.example.ai_agent.ticket.dto.TicketPageDto;
import reactor.core.publisher.Mono;

public interface SupportTicketService {

    Mono<TicketDraftDto> buildDraftFromTurn(Long actorUserId, boolean isMaintainer,
                                            Long conversationId, String turnId);

    Mono<TicketDetailDto> createTicket(Long actorUserId, boolean isMaintainer, CreateTicketRequest request);

    Mono<TicketPageDto> listTickets(Long actorUserId, boolean isMaintainer,
                                    String scope, String status, Integer page, Integer size);

    Mono<TicketDetailDto> getTicketDetail(Long ticketId, Long actorUserId, boolean isMaintainer);

    Mono<TicketDetailDto> claimTicket(Long ticketId, Long actorUserId, boolean isMaintainer, Integer expectedVersion);

    Mono<TicketDetailDto> takeoverTicket(Long ticketId, Long actorUserId, boolean isMaintainer, Integer expectedVersion);

    Mono<TicketCommentDto> addComment(Long ticketId, Long actorUserId, boolean isMaintainer,
                                      TicketActionRequests.CommentRequest request);

    Mono<TicketDetailDto> markPendingConfirmation(Long ticketId, Long actorUserId, boolean isMaintainer,
                                                  TicketActionRequests.MarkPendingRequest request);

    Mono<TicketDetailDto> confirmClose(Long ticketId, Long actorUserId, boolean isMaintainer,
                                       TicketActionRequests.ConfirmCloseRequest request);

    Mono<TicketDetailDto> reopenTicket(Long ticketId, Long actorUserId, boolean isMaintainer,
                                       TicketActionRequests.ReopenRequest request);
}
