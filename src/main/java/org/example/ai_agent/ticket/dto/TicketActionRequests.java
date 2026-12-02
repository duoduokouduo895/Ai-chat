package org.example.ai_agent.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

public final class TicketActionRequests {

    private TicketActionRequests() {
    }

    @Data
    public static class ClaimRequest {
        private Integer version;
    }

    @Data
    public static class CommentRequest {
        @NotBlank(message = "回复内容不能为空")
        @Size(max = 10000, message = "回复内容不能超过10000个字符")
        private String content;

        @Size(max = 16, message = "可见性标识过长")
        private String visibility = "PUBLIC";
    }

    @Data
    public static class MarkPendingRequest {
        @Size(max = 500, message = "备注不能超过500个字符")
        private String note;

        @Size(max = 10000, message = "处理说明不能超过10000个字符")
        private String resolutionSummary;
    }

    @Data
    public static class ConfirmCloseRequest {
        @Size(max = 500, message = "备注不能超过500个字符")
        private String note;
    }

    @Data
    public static class ReopenRequest {
        @NotBlank(message = "请填写未解决的具体原因")
        @Size(max = 5000, message = "反馈原因不能超过5000个字符")
        private String reason;
    }
}
