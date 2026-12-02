package org.example.ai_agent.auth.service;

import org.example.ai_agent.auth.config.AuthPolicyProperties;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.common.domain.TeamRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InitialTeamAdminBootstrapTest {

    @Mock private UserRepository userRepository;
    @Mock private TeamRoleService teamRoleService;
    @Mock private PasswordEncoder passwordEncoder;

    private AuthPolicyProperties properties;
    private InitialTeamAdminBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        properties = new AuthPolicyProperties();
        properties.setSelfHostedMode(true);
        bootstrap = new InitialTeamAdminBootstrap(properties, userRepository, teamRoleService, passwordEncoder);
    }

    @Test
    void createsFirstTeamAdminWithAllThreeRolesWhenNoAdminExists() {
        properties.setBootstrapAdminUsername("team_admin");
        properties.setBootstrapAdminPassword("StrongPass#2026");
        properties.setBootstrapAdminEmail("admin@team.local");

        when(teamRoleService.countAdmins()).thenReturn(Mono.just(0L));
        when(userRepository.findByUsername("team_admin")).thenReturn(Mono.empty());
        when(passwordEncoder.encode("StrongPass#2026")).thenReturn("bcrypt-hash");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setUserId(1L);
            return Mono.just(u);
        });
        when(teamRoleService.grantRoles(eq(1L), any(), eq(1L))).thenReturn(Mono.empty());

        StepVerifier.create(bootstrap.bootstrapIfNeeded())
                .expectNext(true)
                .verifyComplete();

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        assertEquals("team_admin", userCaptor.getValue().getUsername());
        assertEquals("bcrypt-hash", userCaptor.getValue().getPassword());
        assertFalse(Boolean.TRUE.equals(userCaptor.getValue().getIsGuest()));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<TeamRole>> rolesCaptor = ArgumentCaptor.forClass(Set.class);
        verify(teamRoleService).grantRoles(eq(1L), rolesCaptor.capture(), eq(1L));
        assertEquals(EnumSet.of(TeamRole.MEMBER, TeamRole.MAINTAINER, TeamRole.ADMIN), rolesCaptor.getValue());
    }

    @Test
    void skipsIdempotentlyWhenAdminAlreadyExistsOrUsernameExistsOrPasswordTooShort() {
        // 1) Admin already exists
        properties.setBootstrapAdminUsername("team_admin");
        properties.setBootstrapAdminPassword("StrongPass#2026");
        when(teamRoleService.countAdmins()).thenReturn(Mono.just(1L));

        StepVerifier.create(bootstrap.bootstrapIfNeeded())
                .expectNext(false)
                .verifyComplete();
        verify(userRepository, never()).save(any());

        // 2) Existing username is never overwritten
        when(teamRoleService.countAdmins()).thenReturn(Mono.just(0L));
        User existing = new User();
        existing.setUserId(9L);
        existing.setUsername("team_admin");
        when(userRepository.findByUsername("team_admin")).thenReturn(Mono.just(existing));

        StepVerifier.create(bootstrap.bootstrapIfNeeded())
                .expectNext(false)
                .verifyComplete();
        verify(userRepository, never()).save(any());
        verify(teamRoleService, never()).grantRoles(anyLong(), any(), anyLong());

        // 3) Weak password < 8 chars skipped
        properties.setBootstrapAdminPassword("1234567");
        StepVerifier.create(bootstrap.bootstrapIfNeeded())
                .expectNext(false)
                .verifyComplete();
    }

    @Test
    void returnsFalseGracefullyWhenSelfHostedHasNoBootstrapEnvConfigured() {
        properties.setBootstrapAdminUsername("");
        properties.setBootstrapAdminPassword("");
        when(teamRoleService.countAdmins()).thenReturn(Mono.just(0L));

        StepVerifier.create(bootstrap.bootstrapIfNeeded())
                .expectNext(false)
                .verifyComplete();
    }
}
