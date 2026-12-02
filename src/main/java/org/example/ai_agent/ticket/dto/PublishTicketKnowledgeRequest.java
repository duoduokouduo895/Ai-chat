package org.example.ai_agent.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class PublishTicketKnowledgeRequest {

    @NotNull(message = "请先选择目标知识库")
    @Positive(message = "目标知识库ID无效")
    private Long targetKnowledgeBaseId;

    @NotBlank(message = "知识条目标题不能为空")
    @Size(max = 200, message = "知识条目标题不能超过 200 个字符")
    private String title;

    @NotBlank(message = "知识条目正文不能为空")
    @Size(max = 50000, message = "知识条目正文不能超过 50000 个字符")
    private String markdownContent;

    @NotBlank(message = "缺少幂等键 idempotencyKey")
    @Size(max = 128, message = "幂等键长度不能超过 128 个字符")
    private String idempotencyKey;

    @NotBlank(message = "缺少预览校验凭证，请先选择目标知识库并重新预览")
    @Size(max = 512, message = "预览校验凭证格式无效")
    private String previewToken;
}
