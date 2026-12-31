# 企业知识库问答模块设计

日期：2026-12-25 · 状态：已确认（方案 A）

## 需求

在 ai-agent 项目中新增独立的企业知识库问答模块：

- 单一企业库（不按部门/客户隔离），与现有客户规则库完全独立
- 知识来源四种：txt/Markdown 文件、PDF/Word 文件、网页 URL、在线编辑条目
- 独立问答入口（新 API + 前端新 Tab），不融入现有路由 Agent
- 问答能力：来源引用、多轮对话记忆、无依据拒答、SSE 流式输出

## 方案选择

- **A（选定）：标准分块 RAG + 手动检索编排**。Tika 统一解析，TokenTextSplitter 切块，
  独立 SimpleVectorStore；问答服务手动检索拼提示词，完全控制引用/拒答/事件流。
- B（否决）：复用 Wiki 编译管线。规则 schema 面向客户核验规则，异质企业文档削足适履。
- C（否决）：QuestionAnswerAdvisor 全家桶。来源拿不出来，引用与拒答控制受限。

## 架构与数据流

```
文件(txt/md/pdf/doc/docx) ─┐
网页 URL ─────────────────┼→ 纯文本 → TokenTextSplitter 切块
在线条目(标题+正文) ───────┘      ↓
              SimpleVectorStore（data/enterprise-knowledge，JSON 持久化）
              chunk metadata: docId / title / sourceType / chunkIndex
                                  ↓ similaritySearch topK=5
提问 → EnterpriseQaService：ChatMemory 历史 + 编号知识块拼提示词
     → enterpriseQaChatClient 流式回答
     → SSE: sources（来源 JSON）→ delta（文本片段）→ result（完整回答+来源）→ error
```

## 组件

### 后端（新增）

| 组件 | 职责 |
|---|---|
| `EnterpriseKnowledgeService` | 独立向量库 + docId→块ID 注册表；ingest（切块入库，先建后删+失败回滚）、listDocuments、deleteDocument、search；registry.json/vector-store.json 持久化 |
| `EnterpriseDocumentParser` | Tika 解析上传文件（TikaDocumentReader）；JDK HttpClient 抓 URL 后 Tika 解析 HTML；解析为空抛 IllegalArgumentException |
| `EnterpriseQaService` | 检索 topK=5 → 知识块编号 [1..n] 拼提示词 → 流式回答；ChatMemory 存原始问答（不存知识块），回答完成后写入 AssistantMessage |
| `EnterpriseQaChatClientConfig` | 专用 ChatClient（系统提示词：只依据知识块、引用编号、无依据拒答、中文回答）+ MessageWindowChatMemory Bean（InMemoryChatMemoryRepository，窗口 20 条） |
| `EnterpriseKnowledgeController` | REST API（见下） |
| `EnterpriseKnowledgeException` | URL 抓取/解析上游失败 → 502，挂入 GlobalExceptionHandler |
| 模型 record | `EnterpriseDoc`(docId,title,sourceType,origin,chunks,createdAt)、`KnowledgeHit`(docId,title,sourceType,text) |

### API（/api/enterprise-knowledge）

| 方法/路径 | 说明 |
|---|---|
| POST `/documents` | multipart file（txt/md/pdf/doc/docx），Tika 解析入库，返回 docId+块数 |
| POST `/urls` | JSON {url, title?}，抓取入库；title 缺省取 HTML title 或 URL |
| POST `/entries` | JSON {title, content}，直接入库 |
| GET `/documents` | 文档列表（含块数、来源类型、时间） |
| DELETE `/documents/{docId}` | 删除文档全部块 |
| GET `/search?query=` | 调试检索，返回 KnowledgeHit 列表 |
| POST `/chat` | form: message + conversationId（前端 UUID），SSE 流 |

### 关键行为

- **入库回滚**：沿用 KnowledgeService 模式——先 add 新块，embedding 失败 delete 预生成 ID 回滚；
  成功后更新注册表并持久化。docId 为 UUID，同 URL/文件重复上传视为新文档（不去重）。
- **检索降级**：search 异常时 log.warn 并返回空列表 → 提示词无知识块 → 模型按约定拒答，不阻断对话。
- **多轮记忆**：conversationId 隔离，内存窗口 20 条；历史存原始问答，仅当前轮 user 消息拼知识块。
  重启后记忆丢失（可接受，知识数据本身持久化）。
- **引用**：知识块按 [n] 编号进提示词，要求模型在结论处标注 [n]；`sources` 事件把
  编号→文档标题/来源映射推给前端渲染来源卡片。
- **拒答**：知识块为空或无关时，系统提示词要求明确回答"知识库中未找到相关内容"，禁止编造。

### 前端

- index.html 新增 Tab「陆 · 企业知识问答」（data-tab="enterprise"）：
  - 上半区 doc-grid：入库面板（文件上传 / URL+标题 / 条目标题+正文）+ 文档列表面板（删除按钮）
  - 下半区 chat-panel：独立聊天日志（来源卡片渲染在回答气泡下方）、输入行、新会话按钮
- app.js：conversationId = crypto.randomUUID()，新会话按钮重置；复用 parseSseBlock；
  该 Tab 隐藏公共输出面板；sources 事件渲染来源卡片
- style.css：来源卡片、条目表单等少量新样式，沿用现有变量与类

### 依赖与配置

- pom.xml 新增 `org.springframework.ai:spring-ai-tika-document-reader:1.0.0`（与 alibaba 1.0.0.4 对齐）
- application.yml 新增 `enterprise-knowledge.dir: data/enterprise-knowledge`

## 错误处理

- 文件为空/格式不支持/解析为空/URL 非法 → IllegalArgumentException → 400（现有 handler）
- URL 抓取失败/Tika 解析异常 → EnterpriseKnowledgeException → 502
- 检索失败 → 降级空知识，模型拒答；LLM 流失败 → SSE error 事件

## 测试

- `EnterpriseKnowledgeServiceTest`：mock EmbeddingModel，覆盖入库块数/注册表、embedding 失败回滚、
  删除清理、检索降级、持久化加载
- `EnterpriseQaServiceTest`：mock ChatClient/检索，覆盖 sources 事件、拒答提示词组装（空知识）、
  记忆写入、error 事件
- `EnterpriseKnowledgeControllerTest`：参数校验、错误映射、列表/删除
- 现有测试全部保持通过

## 边界（YAGNI）

- 不做权限/多租户/分库；不做去重与增量更新（重传即新文档）；不做记忆持久化；
- 不改动现有路由 Agent 与客户规则库