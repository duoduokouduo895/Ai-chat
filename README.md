# TeamKB

面向小型团队的 **知识库 + 工单协作工作台**（RAG 垂直落地）：成员在统一界面里用混合检索自助问答，解决不了则从对话带引用建工单；维护者在队列中接单处理，经成员确认后可将结论发布回团队知识库，形成 **问答 → 工单 → 沉淀 → 再检索** 的闭环。

用户端产品名 **TeamKB**；本仓库为单模块 Spring Boot 工程（Maven artifact `ai-chat`），启动类 `org.example.ai_agent.AiAgentApplication`。运行依赖 MySQL、Redis、RabbitMQ、Elasticsearch 及外部 LLM/Embedding 等配置，具体见 `scripts/` 与相邻运维仓库。

## 角色与能力

| 角色 | 典型能力 |
|------|----------|
| **MEMBER** | RAG 问答、管理私有/团队可见知识库、从对话创建工单、确认关闭或重开工单 |
| **MAINTAINER** | 工单队列（接单/接管/待确认）、维护内部排障笔记、预览并将工单知识发布到知识库 |
| **ADMIN** | 团队账号与实例侧管理（`frontend_admin` 管理端） |

团队角色与知识库可见性见 Flyway **V12**（`user_roles`、`visibility_scope`：`TEAM_ALL` 团队手册 / `MAINTAINER_ONLY` 内部笔记 / `PRIVATE` 私有）。工单协作与知识发布见 **V13–V14**。

## 用户端工作区

`frontend/` 为 TeamKB 工作台（Vue 3 + SSE），侧栏四视图：

- **问答** — 流式对话，可选 RAG（Fast RAG 与受控 Agent 工具模式）
- **工单** — 队列 / 详情 / 属性区（维护者队列角标）
- **知识库** — 分层可见范围下的库与文档
- **搜索** — 会话全文检索

界面与交互规范见 [`DESIGN.md`](DESIGN.md)。

## 技术栈（摘要）

| 层次 | 选型 |
|------|------|
| 后端 | Java 21、Spring Boot 4、**WebFlux**、Spring Security（JWT） |
| 数据 | MySQL **R2DBC**（运行时）；Flyway + JDBC（启动期 DDL） |
| 检索与消息 | **Elasticsearch**（会话搜索 + 向量/BM25）、**Redis**、**RabbitMQ** |
| AI | **LangChain4j**（Assistant、Embedding、Tika 解析、ES 向量库） |
| 用户前端 | Vue 3、Vite、SSE 事件流 |
| 管理前端 | Vue 3、Element Plus、Pinia（`frontend_admin/`） |

## 主链路（读代码时的推荐顺序）

1. **RAG 问答（SSE）** — `chat/controller/AiController` → `AiChatServiceImpl` → `ChatTurnLifecycle`（回合幂等）→ `GeneralAssistantFactory` / `HybridRetrievalServiceImpl`
2. **对话 → 工单** — `ticket/controller/SupportTicketController` → `SupportTicketServiceImpl` → `ticket/domain/TicketStateMachine`
3. **文档入库** — `document/pipeline/DocumentProcessingOutboxService`（Transactional Outbox）→ RabbitMQ 消费 → 分块与向量化
4. **工单 → 知识** — `ticket/service/TicketKnowledgeService`（发布进入可检索语料）

架构分层：`controller` 不直连 `repository`；各模块 `domain/` 保持无 Spring/基础设施依赖（`src/test/java/.../architecture/ModuleArchitectureTest.java`）。

## 仓库目录

| 目录 | 内容 |
|------|------|
| `src/` | 后端源码、配置、Flyway 迁移（`src/main/resources/db/migration`）和测试 |
| `frontend/` | TeamKB 用户端工作台 |
| `frontend_admin/` | 管理端（用户/会话/知识/模型/运维等） |
| `DESIGN.md` | TeamKB 产品与 UI 设计说明 |
| `deploy/` | 历史云端发布脚本（当前部署见相邻 `AI-ops` 仓库） |
| `scripts/` | 本地运行、外部配置准备与集成测试辅助 |
| `perf/` | JMeter 压测脚本与结果 |
| `rag-eval/` | RAG 检索与生成效果评测数据集与脚本 |

## 后端包结构

按业务功能分包；定位功能后沿 `controller → service → repository` 阅读，`domain` 放纯领域规则。

```text
org.example.ai_agent
├── auth/       注册登录、管理员登录、JWT、游客与团队角色（security/ 鉴权）
├── chat/       会话与 SSE 流式对话：ChatTurn 生命周期、Assistant、memory 压缩
├── ticket/     工单四态协作、评论与事件、对话引用、工单知识发布
├── knowledge/  知识库管理、混合检索与 RAG、可见性、资产清理（cleanup/）
├── document/   文档上传与解析、异步入库（pipeline/：outbox、RabbitMQ、版本化 ingest）
├── search/     会话全文搜索与搜索历史（Elasticsearch）
├── admin/      管理端 API：看板、用户/搜索、运维与 AIDiag（operations/）
├── llm/        模型目录、路由、重试与 Provider HTTP 客户端
└── common/     持久化、消息、Web、异常、可观测性、调度、对象存储、限流准入
```

各功能包内统一子包名：`controller`、`dto`、`service`、`repository`、`entity`、`task`、`config`、`domain`。

## 延伸阅读

- [`DESIGN.md`](DESIGN.md) — 工作台布局、工单三栏、知识库与文案规范
- [`rag-eval/README.md`](rag-eval/README.md) — 可控语料下的检索/生成评测
- [`scripts/README-external-config.md`](scripts/README-external-config.md) — 外部配置与 secrets 目录
- [`deploy/README.md`](deploy/README.md) — 发布脚本状态说明（云端路径已停用）