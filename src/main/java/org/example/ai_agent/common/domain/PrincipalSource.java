package org.example.ai_agent.common.domain;

/**
 * 标识已认证账号的底层来源表，严格与角色权限解耦。
 */
public enum PrincipalSource {
    /** 来自 users 表的业务账号（可同时携带 MEMBER / MAINTAINER / ADMIN 角色）。 */
    USER,
    /** 来自 admin_users 表的实例恢复管理员账号。 */
    RECOVERY_ADMIN
}
