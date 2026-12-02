package org.example.ai_agent.auth.service;

import org.example.ai_agent.admin.dto.AdminUserItemDto;
import org.example.ai_agent.auth.dto.UserProfileDto;
import org.example.ai_agent.auth.dto.UserRegistrationDto;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.common.domain.TeamRole;
import reactor.core.publisher.Mono;

import java.util.Set;

public interface UserService {

    Mono<Void> registerUser(UserRegistrationDto registrationDto);

    Mono<String> loginUser(String username, String password);

    Mono<String> createGuestAndLogin();

    /**
     * 将当前已认证游客升级为正式用户；用户主键不变，因此已有会话与消息会被保留。
     */
    Mono<String> upgradeGuestUser(UserRegistrationDto registrationDto, Long guestUserId,
                                  String authorizationHeader);

    /**
     * 用户登出。
     * @param authorizationHeader 完整的 "Authorization" 请求头 (例如, "Bearer ...")。
     * @return 操作完成的 Mono<Void>。
     */
    Mono<Void> logoutUser(String authorizationHeader);

    Mono<Void> deleteRegisteredUserAsAdmin(Long userId);

    /** 管理员开通团队成员并授予初始角色。 */
    default Mono<AdminUserItemDto> createTeamUserAsAdmin(String username, String rawPassword, String email,
                                                         Set<TeamRole> roles, Long operatorUserId) {
        return Mono.error(new UnsupportedOperationException("Not implemented"));
    }

    /** 按已认证主体来源与 ID 返回当前业务用户资料与实时角色。 */
    default Mono<UserProfileDto> getCurrentUserProfile(RequestActorResolver.RequestActor actor) {
        return Mono.error(new UnsupportedOperationException("Not implemented"));
    }

}
