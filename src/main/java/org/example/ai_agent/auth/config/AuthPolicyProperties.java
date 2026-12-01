package org.example.ai_agent.auth.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 团队自托管模式与首个管理员引导配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.auth")
public class AuthPolicyProperties {

    /**
     * 开启自托管模式后：
     * 1. 关闭公开注册 (/api/users/register) 与游客一键体验 (/api/users/guest)
     * 2. 团队成员由实例管理员在管理端开通并授予角色
     * 3. 历史游客和未授角色的旧注册账号不具备团队访问权限
     */
    private boolean selfHostedMode = false;

    /** 首次安装时自动创建的首个业务管理员账号（仅当系统尚无任何具备 ADMIN 角色的业务账号时生效）。 */
    private String bootstrapAdminUsername = "";
    private String bootstrapAdminPassword = "";
    private String bootstrapAdminEmail = "";
}
