# 联网搜索契约（服务端搜索）

状态：现行契约，2026-11-17 起适用于 Jnna Chat 0.4.0；2026-11-28 增补平台差异（§8）。

本文件描述**保留下来的**联网能力：提供商在服务端执行的搜索，以及它产生的引用。有两族协议：
DeepSeek 官方端点的 `deepseek_web_search` 托管工具，与 OpenAI 兼容预设（通义/混元/文心）在 Chat
Completions 请求体上的顶层开关。上游的两类搜索——自建搜索服务商执行的 `WebSearchToolProvider`、
以及 Gemini/OpenAI Responses 的托管搜索——已随对应提供商与工具层一并移除，不在本契约范围内。

## 1. 所有权

| 关注点 | 所有者 |
|---|---|
| 触发判定与工具声明 | `viewmodel/GenerationApiPathBuilder.resolveTools()` |
| 系统提示补充 | `api/ServerToolMarkup.kt` → `DEEPSEEK_SERVER_TOOL_NOTICE` |
| 引用解析 | `api/openai/ChatCitationEvents.kt` |
| 伪工具语法清洗 | `api/ServerToolMarkup.strip()` / `containsMarkup()` |
| 开关与可用性 | `GenerationConfig.deepseekWebSearchEnabled`、输入框能力开关 |

## 2. 触发条件

三个条件必须**同时**成立，缺一即不声明工具：

1. 会话设置的联网开关为开（`deepseekWebSearchEnabled`）；
2. 当前模型 ID 含 `flash`（DeepSeek 只在 flash 系列上开放该服务端工具）；
3. 端点确认为 DeepSeek —— 提供商名为 `DeepSeek`，或 baseUrl 含 `deepseek`。

满足时请求体带上裸声明：

```json
"tools": [{ "type": "deepseek_web_search" }]
```

**不满足时请求不带任何 tools 字段。** 这是本分支的硬约束：客户端不声明任何可执行工具，
模型输出的所有内容都由云端服务方生成与审核监管。

## 3. 服务端执行

搜索由 DeepSeek 的服务器完成，客户端不参与检索、不抓取网页、不维护搜索服务商密钥。
因此请求必须同时携带一段系统提示补充，否则模型会把工具调用写成正文：

- `DEEPSEEK_SERVER_TOOL_NOTICE` 追加在 `effectiveSystemPrompt` 之后，只在该工具被声明时追加；
- 内容要点：搜索由 API 执行、没有函数可调、禁止输出工具调用语法或 `web_search` / `web_fetch` 字样；
- 该段不写入数据库、不显示给用户，也不改变用户自己的系统提示词。

## 4. 引用

- 流式响应中，`delta.annotations` 里的 `url_citation` 由 `ChatCitationEvents` 转成
  `StreamEvent.CitationUpdate`，与文本增量同一顺序进入累积器。
- 引用随终态消息落库，渲染为正文下方的来源列表；复制、搜索、导出沿用 `citations.md` 的规则。
- 服务端**不保证**每轮都返回引用：没有引用时正文照常显示，不补空占位、不提示「搜索失败」。
- 客户端不解析、不依赖 `server_tool_calls` 的中间态；它只用于诊断，不参与 UI。

## 5. 伪工具语法清洗

模型仍可能输出客户端函数调用语法（DeepSeek 的 DSML 方言，形如
`<｜｜DSML｜｜ invoke name="web_search">…`）。处理分三层，缺一不可：

1. **请求重放**：`GenerationApiPathBuilder` 在投影历史时对 assistant 消息调用 `strip()`。
   否则历史里的伪调用会被模型当成范例复读。
2. **显示**：`AssistantMessageContent` 渲染前再 `strip()` 一次，流式未闭合的片段剥到结尾。
3. **提示**：第 3 节的系统提示，从源头降低发生概率。

`strip()` 必须同时识别全角与半角竖线、允许块间空白、连续吞掉嵌套的 `</…invoke>` 与 `</…calls>`；
不含标记时原样返回，保持热路径零成本。

## 6. 用户可见行为

- 开关只在第 2 节条件 2、3 成立时可用；否则置灰并说明原因（例如「当前模型不支持联网」）。
- 开启后能力图标为主题色，关闭为 55% 灰；不给红点、不给一次性提示。
- 联网开关以会话设置为准，随会话保存与导出；除此之外只有一个「最后一次位置」的全局默认
  （见下条），不把某个会话的取值写进 `settings.json`。
- 开关状态**常驻**：`DEEPSEEK_WEB_SEARCH_STICKY` 记住最后一次位置。没有显式取值的会话
  （新窗口、新建会话、从未点过该开关的旧会话）以它作为默认值；请求侧
  `GenerationRequestBuilder.resolveEffectiveConversationSettings` 与 UI 侧
  `resolveEffectiveConversationControls` 读同一个回退，避免「界面亮着、请求没带工具」。
- 关闭开关后下一轮请求立即不带 tools；已产生的引用留在原消息里，不被回溯删除。

## 7. 验证

- 三种条件各自缺失时不出现 `tools` 字段（单测覆盖 `resolveTools`）。
- 条件齐备时请求体恰为 `[{"type":"deepseek_web_search"}]`，且系统提示含 notice。
- 带 `annotations` 的流能落库并渲染来源；不带引用时不出现空洞。
- 历史含 DSML 的消息在重放与显示时都被剥离，且不含标记的消息逐字节不变。
- `strip()` 对未闭合、嵌套、全角竖线三种输入的用例固定。

## 8. 平台差异（2026-11-28 追加）

联网是**端点**的属性，不是模型名的属性。`VendorFlavor` 先按 host 判定、再退到模型名，
而「开关能不能点」「请求带不带开关」「要不要发联网提示」三处都读同一张
`api/VendorRequestAdapter.webSearchModelSupported` 表，不再各自判断。

| 平台 | Flavor | 联网字段 | 来源字段 | UI 可点判定 |
|---|---|---|---|---|
| 官方 DeepSeek（`api.deepseek.com`） | `DEEPSEEK` | `tools:[{"type":"deepseek_web_search"}]`，仅 flash 系 | `delta.annotations[].url_citation`（带偏移） | `flash` 系可点，pro 禁用并说明 |
| 百炼/Qwen 品牌（`dashscope`/`aliyuncs`） | `QWEN` | `enable_search:true` + `search_options{search_strategy,enable_source,enable_citation}` | `search_info` 等容错容器（无偏移 → 只进来源条） | 表内型号可点 |
| 百炼托管的 DeepSeek（`deepseek-v4-pro` / `deepseek-v4*.flash` / `deepseek-v3.2`） | `QWEN` | 同上（不是官方托管工具） | 同上 | 表内型号可点；蒸馏与未知型号 fail-closed |
| 混元 / 文心 | `HUNYUAN` / `ERNIE` | 各自顶层 `web_search_options` / `web_search` 对象 | 容错容器 | 表内型号可点 |

三条落地约定：

1. **UI 与请求必须同源**。UI 的可用性/可点判定拿的是与请求层相同的三个输入：端点有效 baseUrl
   （`ProviderRegistry.getEffectiveBaseUrl`）、持久化的显式 flavor、以及去掉命名空间后的裸模型
   ID。自建端点填 dashscope URL + `deepseek-…` 型号时，两边都会判成 `QWEN`；早先 UI 只按模型名
   推断，会判成 `DEEPSEEK` 而请求判成 `QWEN`，两边打架。
2. **思考+联网的警告只属于官方 DeepSeek**。`deepseek_web_search_deep_thinking_warning` 描述的是
   DeepSeek 的增强搜索（多步规划、更慢更不稳）。百炼把 `enable_thinking` 与 `enable_search` 当
   两个独立开关，语义不同，因此该提示按 `EffectiveConversationControls.webSearchVendorFlavor`
   选文案，非 `DEEPSEEK` 时不弹。
3. **平台差异不写进判断逻辑**。百炼托管 DeepSeek 的思考强度仍用 Qwen 的
   `[low, medium, xhigh]`，与官方 `[low, high, max]` 不一致；这是平台事实，不是分支条件。
   若真机出现 400，按 `provider-output.md` 的平台差异一节引入二级能力表，而不是加
   `modelId.contains(...)`。

**发了搜索却没来源**：开关开、`searchEffective=true`、回复有正文、却整条没有任何来源时，
`GenerationManager` 写一条 `AgoraWebSearch` DebugLog（provider / model / flavor），不改 UI。
服务端可以接受 `enable_search` 并 200 返回、却不真正搜索，客户端无法单方面保证，只能留痕。

## 9. 百炼的来源：本轮不做（2026-11-28 定案）

**官方事实**（百炼《联网搜索》文档，2026-11-28 核实）：OpenAI 兼容接口
（`/compatible-mode/v1`）**不支持在响应里返回搜索来源**；`enable_source` / `enable_citation` /
`citation_format` 是 DashScope 原生接口的参数；Responses 接口虽然能返回
`output[].web_search_call.action.sources`，却**不会在正文里插 `[n]` 角标**。
所以「百炼联网后没有来源条」是平台限制，不是解析缺陷——**不要再去改解析追这个**。

让百炼出源有两条路，本轮都**不采用**：

1. 改走 DashScope 原生协议（`/api/v1/services/aigc/…-generation/generation`）——能同时给来源
   与正文角标。已实现过一版并回退：它把请求构造、流式解析与正文文本都搬进第二条传输通道，
   自建中转/兼容性风险大，主人 2026-11-28 明确否决（见 内部交办日志 交办 #52 的回退记录）。
2. 改走 Responses 接口——只有来源条、没有正文角标，且联网语义变成 agent 多轮检索、计费不同。

结论：百炼（含它托管的 DeepSeek）联网后**只回答、不出来源条**，这是当前预期行为。
官方 DeepSeek 不受影响（它的 `annotations` 带偏移，本来就有来源与内联角标）。
若将来要重开，按「新增一条传输通道」立项，而不是在现有解析里打补丁。
