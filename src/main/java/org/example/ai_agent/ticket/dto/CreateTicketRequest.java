package org.example.ai_agent.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateTicketRequest {

    @NotBlank(message = "工单标题不能为空")
    @Size(max = 200, message = "工单标题不能超过200个字符")
    private String title;

    @NotBlank(message = "问题描述不能为空")
    @Size(max = 10000, message = "问题描述不能超过10000个字符")
    private String description;

    @Size(max = 10000, message = "已尝试步骤不能超过10000个字符")
    private String triedSteps;

    @Positive(message = "来源会话ID必须为正数")
    private Long sourceConversationId;

    @Size(max = 64, message = "来源轮次ID长度不能超过64个字符")
    private String sourceTurnId;
}
