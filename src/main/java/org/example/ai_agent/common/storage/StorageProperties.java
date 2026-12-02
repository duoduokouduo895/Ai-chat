package org.example.ai_agent.common.storage;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 文档存储后端配置：
 * - oss：沿用阿里云 OSS（兼容既有云部署）
 * - local：自托管本地持久化卷存储（摆脱公有云 OSS 强依赖）
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.storage")
public class StorageProperties {

    /** 存储类型：oss 或 local（默认 oss 兼容现有云部署；自托管 Compose 默认切换为 local）。 */
    private String type = "oss";

    /** 本地卷根目录（仅 app.storage.type=local 时使用）。 */
    private String localRoot = "/var/lib/ai-chat/storage";

    /** 知识库文档相对路径前缀。 */
    private String knowledgeBasePrefix = "knowledge-base/";
}
