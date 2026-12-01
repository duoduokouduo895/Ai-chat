package org.example.ai_agent.auth.security;

import org.example.ai_agent.auth.config.AuthPolicyProperties;
import org.example.ai_agent.auth.entity.AdminUser;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.AdminUserRepository;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.service.AdminAuthServiceImpl;
import org.example.ai_agent.auth.service.RepositoryActorIdentityLookup;
import org.example.ai_agent.auth.service.TeamRoleService;
import org.example.ai_agent.auth.service.TicketService;
import org.example.ai_agent.common.domain.PrincipalSource;
import org.example.ai_agent.common.domain.TeamRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamAuthDecouplingTest {

    @Mock
    private JwtUtil jwtUtil;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AdminUserRepository adminUserRepository;
    @Mock
    private TicketService ticketService;
    @Mock
    private ReactiveStringRedisTemplate redisTemplate;
    @Mock
    private TeamRoleService teamRoleService;
    @Mock
    private PasswordEncoder passwordEncoder;

    @Test
    void sameNumericIdAcrossUsersAndAdminUsersNeverCollides() {
        AuthPolicyProperties policy = new AuthPolicyProperties();
        SecurityConfig securityConfig = new SecurityConfig(
                jwtUtil, userRepository, adminUserRepository, ticketService, redisTemplate,
                teamRoleService, policy, "http://localhost:3000", false, "", "");
        RequestActorResolver resolver = new RequestActorResolver(new RepositoryActorIdentityLookup(userRepository));
        AdminAuthServiceImpl adminAuthService = new AdminAuthServiceImpl(
                adminUserRepository, userRepository, teamRoleService, passwordEncoder, jwtUtil, redisTemplate);

        // Business user #7 holds MEMBER + MAINTAINER + ADMIN
        when(jwtUtil.parseAuthenticationClaims("team-admin-jwt")).thenReturn(
                new JwtUtil.AuthenticationClaims("shared", "jti-user-7", "USER", 7L, null, false));
        when(redisTemplate.hasKey("token:jti:jti-user-7")).thenReturn(Mono.just(true));
        when(redisTemplate.hasKey("token:user-revoked:7")).thenReturn(Mono.just(false));
        when(teamRoleService.findRolesByUserId(7L))
                .thenReturn(Mono.just(Set.of(TeamRole.MEMBER, TeamRole.MAINTAINER, TeamRole.ADMIN)));

        User businessUser = new User();
        businessUser.setUserId(7L);
        businessUser.setUsername("shared");
        businessUser.setEmail("team-admin@local");
        when(userRepository.findById(7L)).thenReturn(Mono.just(businessUser));

        // Recovery admin #7 in admin_users with the same numeric ID and username
        when(jwtUtil.parseAuthenticationClaims("recovery-admin-jwt")).thenReturn(
                new JwtUtil.AuthenticationClaims("shared", "jti-recovery-7", "ADMIN", null, 7L, false));
        when(redisTemplate.hasKey("token:jti:jti-recovery-7")).thenReturn(Mono.just(true));
        AdminUser recoveryAdmin = new AdminUser();
        recoveryAdmin.setAdminId(7L);
        recoveryAdmin.setUsername("shared");
        recoveryAdmin.setDisplayName("Instance Recovery");
        recoveryAdmin.setStatus("ACTIVE");
        when(adminUserRepository.findByUsername("shared")).thenReturn(Mono.just(recoveryAdmin));
        when(adminUserRepository.findById(7L)).thenReturn(Mono.just(recoveryAdmin));

        // 1. Business admin resolves as PrincipalSource.USER with userId=7, adminId=null, and can use user endpoints
        StepVerifier.create(securityConfig.combinedAuthenticationManager()
                        .authenticate(new UsernamePasswordAuthenticationToken("jwt", "team-admin-jwt"))
                        .flatMap(auth -> resolver.resolve(auth)
                                .zipWith(resolver.requireUserId(auth))
                                .flatMap(tuple -> adminAuthService.getCurrentAdmin(tuple.getT1())
                                        .map(profile -> new Object[]{tuple.getT1(), tuple.getT2(), profile}))))
                .assertNext(result -> {
                    var actor = (RequestActorResolver.RequestActor) result[0];
                    Long requiredUserId = (Long) result[1];
                    var profile = (org.example.ai_agent.auth.dto.AdminProfileDto) result[2];
                    assertThat(actor.source()).isEqualTo(PrincipalSource.USER);
                    assertThat(actor.userId()).isEqualTo(7L);
                    assertThat(actor.adminId()).isNull();
                    assertThat(actor.admin()).isTrue();
                    assertThat(actor.isMaintainer()).isTrue();
                    assertThat(actor.isRecoveryAdmin()).isFalse();
                    assertThat(requiredUserId).isEqualTo(7L);
                    assertThat(profile.getPrincipalSource()).isEqualTo("USER");
                    assertThat(profile.getUserId()).isEqualTo(7L);
                    assertThat(profile.getAdminId()).isNull();
                    assertThat(profile.getRoles()).containsExactlyInAnyOrder("ADMIN", "MAINTAINER", "MEMBER");
                })
                .verifyComplete();

        // 2. Recovery admin resolves as PrincipalSource.RECOVERY_ADMIN with adminId=7, userId=null, and is rejected by requireUserId
        StepVerifier.create(securityConfig.combinedAuthenticationManager()
                        .authenticate(new UsernamePasswordAuthenticationToken("jwt", "recovery-admin-jwt"))
                        .flatMap(auth -> resolver.resolve(auth)
                                .flatMap(actor -> adminAuthService.getCurrentAdmin(actor)
                                        .map(profile -> new Object[]{actor, profile}))))
                .assertNext(result -> {
                    var actor = (RequestActorResolver.RequestActor) result[0];
                    var profile = (org.example.ai_agent.auth.dto.AdminProfileDto) result[1];
                    assertThat(actor.source()).isEqualTo(PrincipalSource.RECOVERY_ADMIN);
                    assertThat(actor.adminId()).isEqualTo(7L);
                    assertThat(actor.userId()).isNull();
                    assertThat(actor.isRecoveryAdmin()).isTrue();
                    assertThat(actor.isMaintainer()).isFalse();
                    assertThat(profile.getPrincipalSource()).isEqualTo("RECOVERY_ADMIN");
                    assertThat(profile.getAdminId()).isEqualTo(7L);
                    assertThat(profile.getUserId()).isNull();
                })
                .verifyComplete();

        verify(userRepository).findById(7L);
        verify(adminUserRepository).findById(7L);
    }

    @Test
    void revokingMaintainerTakesEffectOnNextRequestWithSameJwt() {
        SecurityConfig securityConfig = new SecurityConfig(
                jwtUtil, userRepository, adminUserRepository, ticketService, redisTemplate,
                teamRoleService, new AuthPolicyProperties(), "http://localhost:3000", false, "", "");
        RequestActorResolver resolver = new RequestActorResolver(new RepositoryActorIdentityLookup(userRepository));

        when(jwtUtil.parseAuthenticationClaims("member-jwt")).thenReturn(
                new JwtUtil.AuthenticationClaims("bob", "jti-bob", "USER", 12L, null, false));
        when(redisTemplate.hasKey("token:jti:jti-bob")).thenReturn(Mono.just(true));
        when(redisTemplate.hasKey("token:user-revoked:12")).thenReturn(Mono.just(false));

        // First request: holds MAINTAINER
        when(teamRoleService.findRolesByUserId(12L))
                .thenReturn(Mono.just(Set.of(TeamRole.MEMBER, TeamRole.MAINTAINER)));
        StepVerifier.create(securityConfig.combinedAuthenticationManager()
                        .authenticate(new UsernamePasswordAuthenticationToken("jwt", "member-jwt"))
                        .flatMap(resolver::resolve))
                .assertNext(actor -> assertThat(actor.isMaintainer()).isTrue())
                .verifyComplete();

        // Next request with the exact same JWT after MAINTAINER is revoked
        when(teamRoleService.findRolesByUserId(12L))
                .thenReturn(Mono.just(Set.of(TeamRole.MEMBER)));
        StepVerifier.create(securityConfig.combinedAuthenticationManager()
                        .authenticate(new UsernamePasswordAuthenticationToken("jwt", "member-jwt"))
                        .flatMap(resolver::resolve))
                .assertNext(actor -> {
                    assertThat(actor.isMaintainer()).isFalse();
                    assertThat(actor.isTeamMember()).isTrue();
                })
                .verifyComplete();
    }

    @Test
    void selfHostedModeRejectsLegacyUnassignedUserAndGuestTokens() {
        AuthPolicyProperties selfHosted = new AuthPolicyProperties();
        selfHosted.setSelfHostedMode(true);
        SecurityConfig securityConfig = new SecurityConfig(
                jwtUtil, userRepository, adminUserRepository, ticketService, redisTemplate,
                teamRoleService, selfHosted, "http://localhost:3000", false, "", "");

        when(jwtUtil.parseAuthenticationClaims("legacy-user-jwt")).thenReturn(
                new JwtUtil.AuthenticationClaims("legacy", "jti-legacy", "USER", 88L, null, false));
        when(redisTemplate.hasKey("token:jti:jti-legacy")).thenReturn(Mono.just(true));
        when(redisTemplate.hasKey("token:user-revoked:88")).thenReturn(Mono.just(false));
        when(teamRoleService.findRolesByUserId(88L)).thenReturn(Mono.just(Set.of()));

        StepVerifier.create(securityConfig.combinedAuthenticationManager()
                        .authenticate(new UsernamePasswordAuthenticationToken("jwt", "legacy-user-jwt")))
                .expectError(BadCredentialsException.class)
                .verify();

        when(jwtUtil.parseAuthenticationClaims("guest-jwt")).thenReturn(
                new JwtUtil.AuthenticationClaims("Duog_1", "jti-guest", "USER", 89L, null, true));
        when(redisTemplate.hasKey("token:jti:jti-guest")).thenReturn(Mono.just(true));
        when(redisTemplate.hasKey("token:user-revoked:89")).thenReturn(Mono.just(false));

        StepVerifier.create(securityConfig.combinedAuthenticationManager()
                        .authenticate(new UsernamePasswordAuthenticationToken("jwt", "guest-jwt")))
                .expectError(BadCredentialsException.class)
                .verify();

        verifyNoInteractions(userRepository);
    }
}
