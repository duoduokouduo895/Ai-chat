package org.example.ai_agent.ticket.controller;

import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.auth.security.SecurityConfig;
import org.example.ai_agent.auth.service.RepositoryActorIdentityLookup;
import org.example.ai_agent.ticket.dto.TicketKnowledgePreviewDto;
import org.example.ai_agent.ticket.dto.TicketKnowledgePreviewRequest;
import org.example.ai_agent.ticket.dto.TicketPageDto;
import org.example.ai_agent.ticket.service.SupportTicketService;
import org.example.ai_agent.ticket.service.TicketKnowledgeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupportTicketControllerTest {

    @Mock private SupportTicketService ticketService;
    @Mock private TicketKnowledgeService ticketKnowledgeService;
    @Mock private UserRepository userRepository;

    private SupportTicketController controller;

    @BeforeEach
    void setUp() {
        controller = new SupportTicketController(
                ticketService,
                new RequestActorResolver(new RepositoryActorIdentityLookup(userRepository)),
                ticketKnowledgeService);
    }

    @Test
    void recoveryAdminAndGuestAndUnassignedUserAreRejectedFromTickets() {
        UsernamePasswordAuthenticationToken recoveryAdmin = new UsernamePasswordAuthenticationToken(
                "root", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_ADMIN"),
                        new SimpleGrantedAuthority(SecurityConfig.PRINCIPAL_RECOVERY_ADMIN_AUTHORITY)));
        recoveryAdmin.setDetails(1L);

        UsernamePasswordAuthenticationToken guest = new UsernamePasswordAuthenticationToken(
                "guest_1", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_GUEST")));
        guest.setDetails(2L);

        UsernamePasswordAuthenticationToken legacyNoRole = new UsernamePasswordAuthenticationToken(
                "legacy", "n/a", List.of(new SimpleGrantedAuthority("ROLE_USER")));
        legacyNoRole.setDetails(3L);

        StepVerifier.create(controller.listTickets("mine", null, 0, 20, recoveryAdmin))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(controller.listTickets("mine", null, 0, 20, guest))
                .expectError(SecurityException.class).verify();
        StepVerifier.create(controller.listTickets("mine", null, 0, 20, legacyNoRole))
                .expectError(SecurityException.class).verify();

        verify(ticketService, never()).listTickets(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void dualRoleBusinessAdminMaintainerKeepsUserIdAndMaintainerFlag() {
        UsernamePasswordAuthenticationToken dualRole = new UsernamePasswordAuthenticationToken(
                "ops_admin", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_MEMBER"),
                        new SimpleGrantedAuthority("ROLE_MAINTAINER"),
                        new SimpleGrantedAuthority("ROLE_ADMIN")));
        dualRole.setDetails(1L);

        when(ticketService.listTickets(1L, true, "queue", null, 0, 20))
                .thenReturn(Mono.just(new TicketPageDto(List.of(), 0L, 0, 20)));

        StepVerifier.create(controller.listTickets("queue", null, 0, 20, dualRole))
                .expectNextCount(1)
                .verifyComplete();

        verify(ticketService).listTickets(1L, true, "queue", null, 0, 20);
    }

    @Test
    void knowledgePreviewEndpointRejectsRecoveryAdminAndForwardsMaintainer() {
        TicketKnowledgePreviewRequest req = new TicketKnowledgePreviewRequest();
        req.setTargetKnowledgeBaseId(10L);

        UsernamePasswordAuthenticationToken recoveryAdmin = new UsernamePasswordAuthenticationToken(
                "root", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_ADMIN"),
                        new SimpleGrantedAuthority(SecurityConfig.PRINCIPAL_RECOVERY_ADMIN_AUTHORITY)));
        recoveryAdmin.setDetails(1L);

        StepVerifier.create(controller.previewKnowledge(5L, req, recoveryAdmin))
                .expectError(SecurityException.class).verify();

        UsernamePasswordAuthenticationToken maintainer = new UsernamePasswordAuthenticationToken(
                "ops_bob", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_MEMBER"),
                        new SimpleGrantedAuthority("ROLE_MAINTAINER")));
        maintainer.setDetails(20L);

        when(ticketKnowledgeService.buildPreview(5L, 20L, true, 10L))
                .thenReturn(Mono.just(new TicketKnowledgePreviewDto(
                        5L, 10L, "团队手册", "TEAM_ALL", false, "标题", "# 正文", "signed-token")));

        StepVerifier.create(controller.previewKnowledge(5L, req, maintainer))
                .expectNextCount(1)
                .verifyComplete();

        verify(ticketKnowledgeService).buildPreview(5L, 20L, true, 10L);
    }
}
