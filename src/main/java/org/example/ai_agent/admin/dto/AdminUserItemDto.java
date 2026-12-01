package org.example.ai_agent.admin.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class AdminUserItemDto {
    private Long userId;
    private String username;
    private String email;
    private Boolean isGuest;
    private List<String> roles;
    private LocalDateTime createdAt;
    private LocalDateTime lastActiveAt;
}
