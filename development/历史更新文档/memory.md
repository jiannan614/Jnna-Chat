# 记忆功能契约

> 权威依据：`development/记忆功能-评审结论.md`（分域决策 + 执行要点）与
> `development/proposals/memory-feature-proposal.md`（路生图与媒体 输出协议）。
> 本文写「代码由谁负责、什么不许做、失败怎么办、怎么验证」，与实现同批维护。
>
> 2026-11-28 追加 §9：对话内记忆折叠卡片（DB v40）。

## 1. 定位

模型在聊天中**自主**维护"关于用户的事实"：每轮请求把当前会话的记忆注入系统提示，
模型用正文里的 `<memory_ops>` 标签表达增删改，本地在消息终态解析并落库。

- 只走**输出协议**，请求里**不允许**出现 `tools` / `functions` 字段（项目红线）。
- 数据只存本机 Room，不上云（PRIVACY.md）。
- 不复活上游嵌入检索 / `embeddings` 表（结构保留，不读写）。

## 2. 所有权

| 单元 | 文件 | 拥有的职责 |
|---|---|---|
| `memories` 表 / DAO | `data/local/MemoryEntity.kt` | 表结构、scope 谓词、CRUD SQL，以及记录表的双写事务 |
| `memory_op_records` 表 | `data/local/MemoryOpRecordEntity.kt` | 本轮操作记录 + `enabled` 投影（卡片唯一数据源） |
| 迁移 38→39 | `data/local/migration/Migration38To39.kt` | 只 `CREATE TABLE` + `CREATE INDEX`，不碰旧表 |
| 迁移 39→40 | `data/local/migration/Migration39To40.kt` | 同上：只建 `memory_op_records` 与两条索引 |
| `MemoryMarkup` | `api/MemoryMarkup.kt` | `<memory_ops>` 的**唯一**解析器：流式剥离 + 终态提取 |
| `MemoryPromptSection` | `viewmodel/MemoryPromptSection.kt` | 注入文本、临时序号 `[n]` ↔ 主键映射、上限截断 |
| `MemoryEffectRunner` | `viewmodel/MemoryEffectRunner.kt` | 终态 CRUD、单轮/单条上限、失败吞掉、生成操作记录 |
| `GenerationCompletionEffectsExecutor` | 同名文件 | 串行决策点：剥离/提取 → 记忆 CRUD → 现有收尾效果 |
| `SettingsMemoryPage` | `ui/settings/SettingsMemoryPage.kt` | 按会话分组的只读列表 + 单条编辑/删除 + 清空；停用态灰+划线并可恢复 |
| `MemoryOpsCard` | `ui/chat/message/MemoryOpsCard.kt` | 回复内的折叠卡片，只读记录表；软删（`enabled=false`） |

**禁止**：第二份 `<memory_ops>` 正则；在消息表加记忆列；在 Provider/SSE 层解析记忆；
让记忆写失败把消息终态改成 ERROR；卡片从正文再解析一遍协议块。

## 3. 分域（已定稿）

- 唯一取值：`scope = "conversation:<conversationId>"`（`MemoryScope.of(id)`）。
  群聊复用同一公式：群 id 就是会话 id，所以**不需要**群专用记忆表（见
  `development/待落地-群聊式多智能体记忆与上下文方案.md` §4）。群聊时 `source` 写**成员 id**，
  单聊仍是 `model`；设置页按 id 查 `group_members` 显示「由 X 记下」。
- 注入只查当前会话；`save` 只落当前会话；`update`/`delete` 的 SQL 一律
  `WHERE id = ? AND scope = ?`，跨会话 id 命中失败（记 diagnostics，不报错）。
- 删除会话 → `DELETE FROM memories WHERE scope = ?`（显式，不依赖外键）。
- 分叉/复制会话 → 新 id 即新 scope，**不复制**记忆。
- 新会话从空记忆开始，这是设计预期，不是缺陷。

## 4. 注入

位置：`GenerationRequestBuilder` 中 `resolvePromptTemplate(...)` **之后**，两条路径都要过：

1. resolver 路径（`createRequestResolver` 的 lambda）：追加后再 `estimateFixed(systemPrompt = …)`
   并作为 `ProviderRequestInput.systemPrompt` 发出；
2. 非 resolver / 指示器路径（`captureContextProjectionSnapshot`）：写入
   `effectiveSystemPrompt`，让 `ContextTokenEstimator` 与上下文环按含记忆的文本计费。

顺序（线上）：用户系统提示 → 记忆段 → 协议说明 → 传输层追加的搜索通知。
搜索通知由 provider 在发送前追加，无法前移；不影响协议语义。

格式：

```
<user_memory>
[1] 主人喜欢深夜写代码
[2] 主人在开发 Jnna
</user_memory>

<memory_protocol>
…（一次写入示例）
</memory_protocol>
```

- 排序固定 `createdAt ASC`（append-only），上限 **50 条 / 4000 字符**，按会话独立计算。
- 序号 `[1..n]` 每次请求临时生成，**不落库**；`Map<Int, rowId>` 随本次生成定格。
- `memoryEnabled = false`：记忆段与协议说明**都不发**。
- `memoryAutoWrite = false`：发记忆段（只读），**不发**协议说明。
- 标题生成、上下文压缩的 LLM 调用**不注入**记忆（省 token，且与对话无关）。

## 5. 解析与落库

- 流式显示：`MemoryMarkup.stripForDisplay`——完整块剥离，未闭合块丢弃到结尾
  （与 `ServerToolMarkup` 同语义），标签永不在气泡闪现。
- 终态：`MemoryMarkup.extractAndStrip(raw)` 一次产出干净正文 + `List<MemoryOp>`；
  正文入库存干净文本，ops 只进诊断。
- 消息表**不加**记忆相关列。
- 历史重放：`GenerationApiPathBuilder` 对 MODEL 消息并行剥离 `MemoryMarkup`（旧数据兜底）。

## 6. 执行与失败

- 单轮最多 **10 条** ops，单条 `content` 最多 **500 字符**（超出截断/丢弃并记诊断）。
- 未知 op、坏 JSON、`refId` 越界、命中失败：丢弃那一条，不影响其他条与消息终态。
- 任何异常都不得让消息终态变失败；`MemoryEffectRunner` 自身吞掉所有异常。

## 7. 设置

| 键 | 默认 | 含义 |
|---|---|---|
| `memoryEnabled` | `false` | 总开关：关 = 不注入、不写入 |
| `memoryAutoWrite` | `true` | 允许模型自动写；关 = 只读记忆 |

- 记忆页在「记忆与数据」组下，条目**按会话分组**（组标题=会话标题，副标题=条数），
  支持**单条编辑 / 单条删除 / 清空本会话 / 清空全部**；不提供手动"新增"（写入只由模型触发）。
  编辑与删除都带 `AND scope = ?`，跨会话改不动别人的行。
- 两个键登记在 `SettingsPreferenceSchema` / `SettingsManager` / `SettingsRepository` /
  `PortableSettingsArchive`（导出/导入携带）。
- 不在 `PortableSettingsReset` 名单里：该名单只清"随设备可重建"的模型/提示词设置，
  外观类开关（玻璃、动效）同样不在其中；记忆开关跟随同一约定。
- 归档（v7 起）**携带记忆条目**：`memories.json` 以 `conversationId` 存储，由导出快照的
  独立连接读出（导出器不持有进程数据库），导入在会话图提交后执行且只恢复仍存在的会话。
  归档后缀为 `.jnna`，旧的 `.agora` 仍可导入与继续轮转。

## 8. 验证清单

- 解析：完整块 / 未闭合块 / 多块 / 坏 JSON 不连坐 / 未知 op / 正文无标签残留。
- 注入：开关四种组合、上限截断（50 条 / 4000 字符）、序号连续、append-only 稳定。
- 隔离：A 会话记忆不进 B；`update`/`delete` 带跨会话 id 命中失败。
- 计费：resolver 与非 resolver 两条路径的 `fixedContextTokenCost` 都包含记忆段。
- 生命周期：删除会话后该 scope 的记忆清零；分叉会话记忆为空。
- 迁移：38→39 只建表/索引，旧表数据不动；39→40 只建 `memory_op_records` 与索引。

## 9. 对话内记忆折叠卡片（2026-11-28，DB v40）

**目的**：让用户在回复里直接看到「这一轮模型记住/改了/删了什么」，并能就地停用某条。

### 9.1 数据

`memory_op_records(id, messageId, conversationId, op, rowId, content, createdAt)`，
索引 `(messageId)`（卡片按消息查）与 `(conversationId)`（删会话级联）。
`op ∈ {save, update, delete}`。记录是**审计**，不是第二真相：是否注入仍由
`memories.enabled` 决定。`delete` 记录里的 `content` 由**事务内**回读原行得到，
取不到时写 `MemoryOpRecordEntity.CONTENT_UNAVAILABLE`（"（原内容不可用）"），不臆造。

### 9.2 写入（原子性）

`MemoryEffectRunner.apply(conversationId, messageId, ops, refToRowId)` 每个成功 op 调
DAO 的 `saveWithRecord / updateWithRecord / deleteWithRecord`——**它们是 Room `@Transaction`
方法**，行与记录在同一次事务里提交。`update` 只有真的改写成功才写记录；
`delete` 只有真的删掉才写记录（跨会话 id 命中失败 → `missed`，无记录）。
`missed` / `dropped`（被解析器或上限丢弃）**不产生记录**。

`MemoryOpResult.records` 只是给诊断与测试看的已落库列表；**executor 不再单独 insert**
（那会把插入放到事务外，中途失败就会出现"行改了、记录没写"）。

### 9.3 读与渲染

- `ChatViewModel.memoryOpsFor(messageId)` → `observeRecordsByMessageId`：一条 SQL
  `LEFT JOIN memories`，投影 `enabled = COALESCE(m.enabled, 0)`。
  **行不存在 = 不再记住**（设置页硬删、或记录本身是 delete），因此也渲染成停用态。
- `MemoryOpsCard`：默认收起，标题「记住了 N 条」；当本轮不是纯 save 时改用
  「本轮记忆操作 N 项」（避免把删除说成"记住"）。每行有 op 徽标 + 正文。
- 挂接点：`AssistantMessageContent` 正文/图片之后、操作行之前；无记录不占位。
- **不从正文解析**：正文入库前已由 `MemoryMarkup` 剥离，卡片只读记录表。
- 数据通过 `LocalMemoryOpsPresenter`（`ui/chat/MemoryOpsWiring.kt` 里的
  `ProvideMemoryOps`）下发，避免给已经接近行数上限的 `MessageList` / `MessageItem` 再加两个参数。

### 9.4 删除 = 软删（变灰 + 划线）

- 卡片按钮 → `ChatViewModel.disableMemory(rowId, conversationId)` = `enabled = false`，
  行保留。`MemoryPromptSection.build()` 的 `filter { it.enabled }` 因此下一轮不再注入 —— 语义是真的。
- 设置页保留原来的**硬删除**（`deleteMemory`，行消失），两者语义不同，不要合并。
- **一致性**：`SettingsMemoryPage` 的 `MemoryRow` 现在也读 `enabled`，停用行灰+划线；
  编辑内容**不会**重新启用，所以停用行额外给一个「继续记住」（`enableMemory`）入口。

### 9.5 级联

`ConversationRepository.deleteConversation` 的维护事务里追加
`DELETE FROM memory_op_records WHERE conversationId = ?`，与 `memories` 的 scope 级联并列。

### 9.6 明确不做

- 不做"恢复已删记忆"的历史视图（只做启用/停用）。
- 不做手动新增记忆（写入仍只由模型触发）。
- 旧消息没有记录 → 不显示卡片，这是正确结果而非缺陷（那些轮次的 ops 无法回溯）。
