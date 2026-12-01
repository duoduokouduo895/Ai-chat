package org.example.ai_agent.admin.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 管理员更新团队成员角色请求。
 */
@Data
public class AdminUpdateUserRolesDto {

    @NotNull(message = "角色列表不能为空")
    private List<String> roles;
}
