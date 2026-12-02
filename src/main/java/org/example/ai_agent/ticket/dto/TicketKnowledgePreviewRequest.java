package org.example.ai_agent.ticket.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

@Data
public class TicketKnowledgePreviewRequest {

    @NotNull(message = "请先选择目标知识库")
    @Positive(message = "目标知识库ID无效")
    private Long targetKnowledgeBaseId;
}
