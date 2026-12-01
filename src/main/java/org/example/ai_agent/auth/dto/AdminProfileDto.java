package org.example.ai_agent.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AdminProfileDto {
    private Long adminId;
    private Long userId;
    private String principalSource;
    private String username;
    private String displayName;
    private String email;
    private List<String> roles;

    public AdminProfileDto(Long adminId, String username, String displayName, String email) {
        this(adminId, null, "RECOVERY_ADMIN", username, displayName, email, List.of("ADMIN"));
    }
}
