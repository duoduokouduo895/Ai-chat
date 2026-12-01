package org.example.ai_agent.chat.assistant;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseDto;
import org.example.ai_agent.knowledge.service.HybridRetrievalService.RetrievalCandidate;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 面向 Assistant / Agent 的受控知识库工具集。
 * 所有调用均经过权限范围校验与 AgentToolGuard 步数/耗时护栏。
 */
public class KnowledgeAssistantTools {

    private static final int MAX_TOOL_RESULT_CHARACTERS = 4_000;

    private final KnowledgeAssistantToolGateway gateway;
    private final AgentToolGuard guard;

    public KnowledgeAssistantTools(KnowledgeAssistantToolGateway gateway) {
        this(gateway, AgentToolGuard.unlimited());
    }

    public KnowledgeAssistantTools(KnowledgeAssistantToolGateway gateway, AgentToolGuard guard) {
        this.gateway = gateway;
        this.guard = guard != null ? guard : AgentToolGuard.unlimited();
    }

    @Tool("在当前用户有权限访问的知识库中检索相关文档片段（混合向量+BM25+重排）。适合多跳问答、跨文档对比或主动核实具体细节。")
    public String searchKnowledgeBase(
            @P("要检索的具体关键词或独立子问题") String query,
            @P("可选，限定检索的单个知识库ID；留空则在当前可用知识库中检索") Long knowledgeBaseId) {
        if (query == null || query.isBlank()) {
            return "检索关键词不能为空。";
        }
        String preview = query.trim().length() > 40 ? query.trim().substring(0, 40) + "..." : query.trim();
        return guard.execute(
                "searchKnowledgeBase",
                "正在检索知识库：" + preview,
                () -> {
                    List<RetrievalCandidate> hits = gateway.searchKnowledge(query, knowledgeBaseId);
                    if (hits.isEmpty()) {
                        return "未检索到与“" + query.trim() + "”相关的知识库内容。";
                    }
                    StringBuilder builder = new StringBuilder();
                    for (int i = 0; i < hits.size(); i++) {
                        if (i > 0) {
                            builder.append("\n---\n");
                        }
                        RetrievalCandidate hit = hits.get(i);
                        builder.append(String.format("[%d] 文档：%s（知识库：%s）\n内容：%s",
                                i + 1,
                                safe(hit.documentTitle()),
                                safe(hit.knowledgeBaseName()),
                                safe(hit.content())));
                    }
                    return bounded(builder.toString());
                },
                result -> result.startsWith("未检索到") ? "未命中相关片段" : "检索完成，已获取参考片段"
        );
    }

    @Tool("列出当前用户可访问的知识库。如果当前会话已经选择了知识库，则优先列出本次会话已选中的知识库。适合在回答前确认有哪些知识来源可用。")
    public String listAvailableKnowledgeBases() {
        return guard.execute(
                "listAvailableKnowledgeBases",
                "正在查询可用知识库列表",
                () -> {
                    List<KnowledgeBaseDto> knowledgeBases = loadCandidateKnowledgeBases();
                    if (knowledgeBases.isEmpty()) {
                        return "当前没有可用的知识库。";
                    }

                    return bounded(knowledgeBases.stream()
                            .map(kb -> String.format(
                                    "知识库ID=%d，名称=%s，文档数=%d，状态=%s，EmbeddingModel=%s，是否公开=%s",
                                    kb.getId(),
                                    safe(kb.getName()),
                                    kb.getDocumentCount() != null ? kb.getDocumentCount() : 0,
                                    safe(kb.getStatus()),
                                    safe(kb.getEmbeddingModel()),
                                    Boolean.TRUE.equals(kb.getIsPublic()) ? "是" : "否"
                            ))
                            .collect(Collectors.joining("\n")));
                },
                result -> result.startsWith("当前没有") ? "无可用知识库" : "已列出可用知识库"
        );
    }

    @Tool("查询某个文档的处理状态，包括解析状态、向量化状态、分块数量和是否已完成向量入库。适合用户询问某个知识库文档是否已经准备好用于问答。")
    public String getDocumentProcessingStatus(Long documentId) {
        if (documentId == null || documentId <= 0) {
            return "文档ID无效。";
        }

        return guard.execute(
                "getDocumentProcessingStatus",
                "正在查询文档处理状态 #" + documentId,
                () -> bounded(gateway.getDocument(documentId)
                        .map(this::formatDocumentStatus)
                        .orElse("未找到对应文档。")),
                result -> result.startsWith("未找到") ? "未找到对应文档" : "已获取文档处理状态"
        );
    }

    private String formatDocumentStatus(DocumentDto document) {
        if (document == null) {
            return "未找到对应文档。";
        }

        return String.format(
                "文档ID=%d，文件名=%s，所属知识库ID=%d，解析状态=%s，向量化状态=%s，是否已嵌入=%s，分块数=%d，字符数=%d",
                document.getId(),
                safe(document.getFileName()),
                document.getKnowledgeBaseId(),
                safe(document.getParseStatus()),
                safe(document.getEmbeddingStatus()),
                Boolean.TRUE.equals(document.getIsEmbedded()) ? "是" : "否",
                document.getChunkCount() != null ? document.getChunkCount() : 0,
                document.getCharacterCount() != null ? document.getCharacterCount() : 0
        );
    }

    private List<KnowledgeBaseDto> loadCandidateKnowledgeBases() {
        return gateway.loadCandidateKnowledgeBases();
    }

    private String safe(String value) {
        return value != null && !value.isBlank() ? value : "未知";
    }

    private String bounded(String result) {
        if (result == null || result.length() <= MAX_TOOL_RESULT_CHARACTERS) return result;
        return result.substring(0, MAX_TOOL_RESULT_CHARACTERS) + "\n结果过长，已省略剩余内容。";
    }
}
