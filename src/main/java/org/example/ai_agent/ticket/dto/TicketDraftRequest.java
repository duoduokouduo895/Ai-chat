package org.example.ai_agent.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class TicketDraftRequest {

    @Positive(message = "会话ID必须为正数")
    private Long conversationId;

    @NotBlank(message = "轮次ID不能为空")
    @Size(max = 64, message = "轮次ID长度不能超过64个字符")
    private String turnId;
}
