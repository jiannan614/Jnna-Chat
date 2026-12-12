# Jnna 架构说明

**适用版本：1.6（`uk.jnna.chat`）**
本文描述**当前代码**的结构与所有权边界，不描述上游 Agora 的智能体平台。上游遗留的架构说明已随
`docs/` 与相关模块契约一并清理；需要追溯上游设计时请查阅上游仓库。

---

## 1. 系统形态

单模块 Android 应用，`:app`。没有多模块拆分，没有注解处理器之外的代码生成，没有第三方 DI 框架。

| 关注点 | 选型 |
|---|---|
| UI | Jetpack Compose + Material 3，单 Activity（`MainActivity`） |
| 状态 | `StateFlow` + Compose `collectAsState()`，单向数据流 |
| 持久化 | Room（版本 47）、DataStore Preferences、应用私有文件 |
| 网络 | OkHttp + kotlinx.serialization，SSE 流式解析 |
| DI | 手动容器 `di/AppContainer.kt`，通过 `AgoraApplication.container` 暴露 |
| 并发 | kotlinx.coroutines，结构化作用域 + 单会话命令邮箱 |

只有外部 API 端点（应用本体不含本地推理）：一份统一的内置列表覆盖 15 家热门供应商预设（DeepSeek、千问、豆包、混元、
智谱 GLM、Kimi、文心、星火、MiniMax、阶跃、GPT、Grok、Gemini、Claude、MiMo），另有 Ollama
（本机 HTTP 端点）与用户自建端点
（可选 OpenAI 兼容 / Google 原生 / Anthropic 原生协议）。0.5.0 移除了本机 llama.cpp 推理；0.6.0 起
Ollama 仅作为 OpenAI 兼容端点接入，应用本体不含任何本地推理。**唯一的原生依赖**为可选网络隧道
引擎 sing-box libbox（`app/libs/libbox.aar`，仅源码构建、构建方式入库，见 §11）；除此之外无
NDK/CMake/JNI 源码。

请求层有两条投影路径，二者互斥（仅适用于 OpenAI 兼容协议；Anthropic / Google 原生 provider
自带请求体投影，不经方言表）：

- **厂商方言**（`api/VendorRequestAdapter.kt` 读 `data/VendorDialectTable.kt`）：方言表是请求体
  改写的唯一真相——思考开关形状、推理强度枚举、联网字段、长度字段（`max_tokens` /
  `max_completion_tokens`）与采样剥离策略各占一张表，覆盖 10 家有官方文档方言的
  OpenAI 兼容供应商并逐条注明来源（Claude / Gemini 走原生协议、不经此表；GPT / Grok / MiMo
  各 pin 自己的方言条目）；档位按
  模型级能力表（`model/ModelThinkingCapabilities.kt`）裁剪，不再厂商一刀切。方言判定**只认接口
  地址域名**（`VendorFlavorResolver`），命中官方域名才启用该厂商方言；手建端点可在详情页手动指定。
- **兼容模式**（`VendorRequestAdapter.applyCompatibilityMode`）：接口地址非官方域名一律
  `VendorFlavor.GENERIC`，只发标准 OpenAI 字段，**不发任何联网字段**，也不按模型名猜方言
  （中转站改名的模型不会被误判）。`ThinkingDialect.NONE` 连 `reasoning_effort` 也不发（Ollama 即如此）。

联网搜索的**路由**由端点协议决定，而不是模型名：`VendorFlavor.webSearchTransport` 声明
`CHAT_TOOLS`（tools 内托管工具）、`CHAT_BODY`（请求体顶层开关）、`RESPONSES_API`（只有 Responses
支持，开启时该次生成切到 `/v1/responses`，如 MiniMax）或 `CLIENT_SIDE`（需客户端自行搜索，未实现）。
可用性判断、请求构建与工具声明都读这一个属性；联网图标的渲染条件还读模型级判定
（DeepSeek 非 flash、豆包、Kimi、阶跃与中转站一律不显示）。新增厂商时改方言表，不要在调用点写
`modelId.contains(...)`。

返回方向有两条来源通道：DeepSeek 的 `delta.annotations`（带字符偏移，可内联锚点）与
`api/openai/VendorSearchCitations.kt` 的容错读取（Qwen `search_info`、Hunyuan `search_results`、
GLM `web_search` 等，只取带 http(s) URL 的条目，无偏移则只进来源条）。思考内容依次读
`reasoning_content` → `reasoning` → `reasoning_details[].text`。

## 2. 源码布局

```
uk.jnna.chat
├── AgoraApplication.kt      进程入口：容器构建、数据库门、延迟初始化
├── DatabaseStartupGate.kt   数据库生命周期的唯一串行化点
├── MainActivity.kt          单 Activity，承载 Compose 树与窗口配置
├── api/                     提供商协议层
│   ├── LlmProvider.kt       Provider 接口与 StreamEvent 定义
│   ├── openai/              OpenAI 兼容实现：BaseOpenAiProvider、DeepSeekProvider、CustomOpenAiProvider
│   ├── anthropic/           Anthropic 原生 Messages 协议（端点/转换/请求体/SSE 四文件）
│   ├── google/              Google 原生 generateContent 协议（同构四文件，含内嵌生图落盘）
│   ├── video/               生视频统一异步作业：三方言 wire 表、提交/轮询/下载客户端
│   └── util/tokens/bpe/     o200k 分词表解析（云端上下文估算）
├── data/                    Room 实体与 DAO、设置、导入导出、备份、内置提示词、厂商预设（云 + 本机）、隧道节点/分流规则存储
├── di/                      手动容器与代理设置同步器（存储键 → HttpClient 代理槽）
├── tunnel/                  内嵌隧道引擎：libbox 桥接、生命周期控制器、进程级单例
├── model/                   模型级能力表（思考档位、媒体三分类、生图范式）
├── group/                   群聊纯策略：路由、打标、事实卡、上下文装配、转录去污染、串行驱动
├── viewmodel/              会话运行时：邮箱、生成管线、上下文、Compact、分支、标题生成、记忆与群回合协调
├── ui/
│   ├── chat/               会话列表、消息项、输入框（bottombar/）、侧边栏、覆盖层
│   ├── settings/           设置页与各分类子页
│   ├── onboarding/         引导流程（含 Compose 绘制的首屏动画）
│   ├── theme/              配色、字体、玻璃/背景效果
│   ├── common/             跨页面复用组件（思考卡片、粒子滑块等）
│   └── motion/             动效策略（LocalAgoraMotionPolicy）
├── diagnostics/            本地诊断事件缓冲与脱敏
├── service/                前台生成服务、自动备份 Worker、维护债务 Worker
└── util/                   加密、语言、日志、启动打点、权限提示
```

## 3. 启动路径

启动是**显式排序**的，顺序写在 `AgoraApplication` 里，任何新增初始化都必须问一句「首帧真的需要它吗」。

1. `Application.attachBaseContext` → `AppLanguageCache` 读 SharedPreferences 镜像（**不读 DataStore**，
   不 `runBlocking`）。
2. `Application.onCreate` → 构建 `AppContainer`（只装配对象，不做 I/O），随后**第一个** `launch` 就是
   `DatabaseStartupGate`。
3. `MainActivity.onCreate` 同步调用 `enableEdgeToEdge()`、请求最高刷新率、关闭导航栏对比度；这些是窗口属性，
   晚调会在 splash 仍可见时触发整屏重排。
4. 数据库门 `Ready` → `setContent`，splash 放行。

**开屏不画 logo**：`Theme.JnnaChat.Starting` 的 `windowSplashScreenAnimatedIcon` 指向空白矢量
（`splash_blank.xml`），`windowSplashScreenAnimationDuration = 0`。闪屏只保留背景色，避免图标动画
把「交接给首帧」拖成一段 logo 停留；桌面图标不受影响。闪屏停留时长由
`setKeepOnScreenCondition { !startupReady }` 决定，真正的成本是数据库门，不是图标。
5. 门就绪 **之后** 才允许：诊断事件回放、o200k 词表解析、首装默认值写入。
   它们跑在 `jnna-startup-idle` 单线程（`Thread.MIN_PRIORITY`）或 IO 调度器上。

`util/StartupTrace` 用 `Process.getStartUptimeMillis()` 打点，logcat tag `JnnaStartup`，依次输出
`applicationCreate / dbInspectEnd / dbOpenEnd / activityCreate / dbReady / firstFrame`。
冷启动时间只在这里测量，不依赖外部秒表。

**输入法与功能抽屉**：启动时**不**自动聚焦输入框。焦点只跟随点击，因此键盘不会与 splash 交接或权限弹窗抢焦点。
聊天正文区域直接消费 `WindowInsets.ime`，键盘升起时消息列表收缩，旧消息不会被盖住；没有量化 inset
和逐帧滚动补偿。`ChatComposerSurface` 平时用 `navigationBars.union(ime)` 单次内边距；「+」抽屉展开时
立即收键盘、清焦点，并只消费 `navigationBars`，所以抽屉高度固定、不会被键盘撑满。抽屉由
`ComposerFunctionDrawer` / `ComposerDrawerHost` 渲染成两页半透明磨砂面板；关闭入口包括再点加号、
点抽屉外、系统返回、顶部把手和输入框聚焦。展开时聊天正文做 18dp 背景模糊（API 31+ 且液态玻璃开启）。

## 4. 会话状态所有权

- **Room 是唯一持久真相。** 消息、消息树、分支选择、生成 Run、队列、附件都在数据库里。
- **单会话命令邮箱**：`ConversationCommandMailbox` 是进程内唯一的转换权威。所有会改变会话图的意图
  （发送、编辑、重生成、切换分支、Stop、删除）都作为命令进入邮箱，串行执行。
- **每次生成有独立 Run 身份**：`BoundRunGenerationLauncher` 在启动外部 Provider 工作**之前**绑定
  durable Run；异步结果只在 conversation/owner/Run/pass 全部匹配时被接受，过期结果一律丢弃。
- **流式覆盖层不是第二个图**：`ConversationGenerationMirror` 持有内存中的增量文本与思考片段，
  `StreamingCheckpointWriter` 周期性落盘；终态由 `GenerationTerminalSettlementController` 与
  `GenerationRunFinalizationExecutor` 一次性结算，覆盖层随后释放。
- **分支**：`ConversationBranchPath` 解析当前可见路径，`ConversationBranchMutationService` 负责
  追加/替换/删除分支节点。编辑与重生成都表现为在树上新建节点，不原地改写既有消息。
- **超长上下文**：`ContextCompactor` 生成 Compact 胶囊；压缩摘要作为消息参与投影，而不是替换历史。

## 5. 生成管线

```
用户发送
  → ConversationCommandMailbox（串行化、准入）
  → SendAcceptance / AcceptedInputGraphWriter（写入用户消息与 Run）
  → GenerationRequestBuilder（取设置快照：模型、思考档位、联网开关、上下文预算）
  → GenerationApiPathBuilder（组装消息路径、系统提示、工具声明、思考方言）
  → ProviderPassRunner → LlmProvider.stream(...)
  → StreamEvent（TextChunk / ThoughtChunk / CitationUpdate / UsageUpdate / Error）
  → GenerationOutputAccumulator + ConversationGenerationMirror（UI 投影 + 检查点）
  → GenerationFinalizer → GenerationCompletionEffectsExecutor（落库、通知、标题、滚动）
```

要点：

- **请求侧按当前设置实时解析**思考档位与联网开关，UI 改动不会回写进已发送的请求。
- **系统提示**由 `effectiveSystemPrompt` + 内置默认提示词拼成；只有在声明服务端搜索工具时才追加
  `DEEPSEEK_SERVER_TOOL_NOTICE`，告诉模型「搜索由服务端执行，你没有客户端函数」。
- **历史清洗**：重放 assistant 消息前，`ServerToolMarkup.strip` 会移除模型自行写出的工具调用语法
  （DSML 方言），避免模型在下一轮复读自己的伪调用；记忆协议标记同样在重放前剥离。
- **记忆注入**：开启长期记忆时，`MemoryPromptSection` 把画像 → 全局事件 → 对话记忆 → 写入协议
  按固定顺序拼进系统提示，并冻结「编号 → 行 id」映射供回复末尾的记忆操作寻址（见 §9）。
- **群聊分支**：`config.senderMemberId != null` 时，历史经 `GroupTranscript.project` 渲染成一条带
  说话人标签的 USER 转录，成员自己的提示词作为 API-only 尾转追加（见 §10）。
- **生图桥**：文本模型在正文写 `<image_ops>` 申请生图，`ImageBridgeDispatcher` 把申请发布到
  进程级状态流，界面即时弹确认窗（不写消息卡片）；确认后才发起生图作业（`ImageJobRegistry`），
  结果落进消息图片列。申请展示前与群转录渲染前都剥离生图标记，避免协议泄漏进历史。
  生图模型分两种范式：独立端点（OpenAI / xAI）与聊天内嵌（Gemini，provider 自己落盘后经
  既有 `StreamEvent.ImageGenerated` 发图，不换 provider）。
- **生视频**：视频模型占用普通 provider 槽（`VideoGenerationProvider`），提交 → 15s 轮询 →
  下载落盘（`GeneratedVideoStore`，512MB 上限）；本地轮询上限 30 分钟，超时**不判失败**——
  卡片保留厂商作业号，重开会话只续查一次、绝不重复提交。每次提交先经确认闸门
  （`VideoSendConfirmationGate`）与独立每日额度（默认 20 可调）；时长 1–60 秒透传厂商。
- **取消与 Stop**：`GenerationStopAdapter` 与 `StreamScope` 保证取消信号先到流、再到持久化；
  终态写入是幂等的，重复回调不会产生第二条 Run。

## 6. 上下文与分词

- 云端模型优先使用提供商返回的 usage；缺失时用 o200k 词表估算，词表解析被移出启动关键路径。
- `ConversationContextProjector` 按预算裁剪历史，保留系统提示、最近轮次与 Compact 摘要。
- 附件图片按 `ImageProcessor` 压缩后以 data URL 或文件引用进入请求，超出预算时先丢弃最旧的图片。
- `PersistedThinkingBoundaryRecovery` 处理「思考块在落盘时被截断」的历史数据，保证重开会话时结构完整。

## 7. 提供商层

两种入口，同一个 `LlmProvider` 接口：

| 入口 | 实现 | 说明 |
|---|---|---|
| DeepSeek | `DeepSeekProvider` | 内置，默认 `https://api.deepseek.com`；flash 系模型支持服务端托管联网工具 |
| 供应商预设（OpenAI 兼容） | `CustomOpenAiProvider` | 内置预设（`data/OpenAiCompatiblePresets.kt`、`data/ProtocolProviderPresets.kt`）选中即创建底层 custom 记录（官方 baseUrl + 方言 + 文本模型种子清单）；GPT / Grok / MiMo 走 OpenAI 兼容 + Responses 联网（各自 pin 方言）。自建任意端点默认按接口地址域名判定方言，非官方域名走兼容模式（只发标准 OpenAI 字段、不提供联网） |
| 供应商预设（原生协议） | `AnthropicMessagesProvider` / `GeminiGenerateContentProvider` | Claude 走 Anthropic 原生 Messages（`api/anthropic/`，提示缓存 `cache_control` 5m/1h）；Gemini 走 Google 原生 generateContent（`api/google/`，思考按家族 `thinkingBudget` / `thinkingLevel` 二选一）。全部预设同列一份内置列表，不按地区分组 |

**原生协议 provider** 直接实现 `LlmProvider`，不改 `BaseOpenAiProvider`：Anthropic 四文件分工
（端点与请求头 / 消息转换 / 请求体投影 / SSE 解析，完成判定只认 `message_stop`）；Google 同构
（`x-goog-api-key`、顶层 `systemInstruction`、`role:"model"`、完成判定只认 `finishReason`，
内嵌生图模型发 `responseModalities:["TEXT","IMAGE"]` 并逐帧 drain `inlineData` 落盘）。
自定义供应商的协议是用户选择（OpenAI 兼容 / Google 原生 / Anthropic 原生），不按域名猜测。

**注册表**：`viewmodel/ProviderRegistry.kt` 持有内置提供商实例；custom 提供商按持久化记录动态构造，
记录来源于内置预设与用户自建的兼容模式端点。`Constants` 中的 `PROVIDER_LOCAL` / `PROVIDER_OLLAMA`
仅作为历史会话 modelId 的遗留标识保留，不再注册为可用提供商。

**思考方言**：形状与枚举由 `data/VendorDialectTable.kt` 按官方文档逐厂商声明，档位先按模型级
能力表（`supportedEfforts`、`supportsAutoMode`）裁剪再映射；同一厂商不同模型形状可以不同
（GLM 5.2 多档 / 5.3 系不可关，Kimi K3 档位 / K2.x 开关，千帆托管 GLM-5.3 仅开启）。
思考模式下按厂商剥离采样参数（DeepSeek/Kimi 等）。

**服务端联网**：工具声明按厂商传输协议分流（`api/HostedSearchTools.kt` + `VendorRequestAdapter`）：
DeepSeek flash 系声明 `[{"type":"deepseek_web_search"}]`；GLM 与星火 X2/X1.5 声明官方形状的
`web_search` 工具（星火旧 `/v1` 仍发 `show_ref_label`）；千问/混元/文心走请求体顶层开关
（`enable_search` / `web_search_options` / `web_search`）；MiniMax 仅在 Responses 传输上提供搜索。
能力判断（UI 可点性、请求声明、提示词附注）读同一张能力表，不支持的模型与兼容模式端点一律按
「联网关」呈现且不显示开关，不会出现「开关亮着但请求没带工具」。`ChatCitationEvents` 把响应
`delta.annotations` 里的 `url_citation` 转成 `StreamEvent.CitationUpdate`，由消息层渲染来源列表。
原生协议自带 server tool，不经 OpenAI 形状的能力门：Anthropic 声明
`web_search_20250305`（`max_uses:5`），`server_tool_use` / `web_search_tool_result` 帧渲染为
托管工具段并产出引用；Gemini 声明 `googleSearch` 接地，`groundingChunks[].web` 按 URL 去重
成引用，`webSearchQueries` 原文透出（Google 条款要求展示搜索建议）。MiMo 联网字段形状未见
官方文档，失败关闭（隐藏开关、不发任何搜索字段）。

## 8. 持久化与数据

- Room 版本 **47**。迁移链：`MIGRATION_38_39` 建 `memories`，`39_40` 建 `memory_op_records`，
  `40_41` 为消息补 `senderName`/`senderAvatar`（群聊身份），`41_42` 建群聊三表
  （`groups`/`group_members`/`group_fact_cards`），`42_43` 建 `user_profile`（全局画像），
  `43_44` 为 `memories` 补展示用 `title`，`44_45` 为 `memories` 补 `conflictOf`、`user_profile` 补
  `altContent`/`altUpdatedAt`（导入冲突两版并存），`45_46` 为群表补
  `avatarUri`/`imageGenModel`/`maxImagesPerTurn`、成员表补 `sortOrder`/`imageGeneration`，
  `46_47` 为 `conversations` 补 `isArchived`（归档）。全部为纯增量。上游 `MIGRATION_36_37` 清空了
  语义索引与自动化表；`tasks` / `loops` / `embeddings` 表结构保留以维持迁移链，本分支不再读写。
  schema 逐版本导出在 `app/schemas/`。
- 会话列表查询使用窄投影（`ChatDao` 显式列名），启动只加载列表所需字段；`lastUpdated` 用于侧边栏日期分组。
- 设置存 DataStore；语言另有一份 SharedPreferences 镜像供 `attachBaseContext` 同步读取。
- 导出格式为 `.jnna`（ZIP + JSON + 媒体，兼容读取旧 `.agora`），归档版本 **v8**：`memories.json`
  含全部记忆层（对话 + 全局事件 + 画像）。`NativeBackupFormat` / `ExportSpool` 负责写入，
  `DataImporter` 负责读取与降级；记忆导入支持**追加/覆盖**两种方式（见 §9）。
- 自动备份由 `AutoBackupWorker` 周期执行，按份数清理。

## 9. 长期记忆（自研）

上游的智能体记忆与语义检索已整体移除；本节是自研的轻量实现，**本地存储、默认关闭**。

- **两层作用域**：对话层 `scope = conversation:<id>` 严格隔离；全局层 `scope = user:local` 含
  4 字段白名单用户画像（`user_profile` 表，模型只能覆盖值）与全局事件（带时间点，跨对话共享）。
- **写路径**：模型按注入协议在回复末尾输出记忆操作，`api/MemoryMarkup.kt` 是唯一解析器，
  `viewmodel/MemoryEffectRunner.kt` 校验后落库；每回复最多 10 项操作，每条 500 字。
  去向由 **`type` 字段**决定：`identity`/`preferences`/`tech_stack`/`ongoing`（含中文别名）进画像，
  `memory` 进全局记忆；未知 type 回退旧 `key`/`scope` 字段，`update`/`delete` 仍只认 `ref`，
  旧格式完全兼容。「允许模型保存记忆」关闭时只读不写；全局层写入另受「允许写入全局记忆」开关门禁（默认关）。
- **读路径**：`viewmodel/MemoryPromptSection.kt` 按 画像 → 全局事件 → 对话记忆 → 协议 的固定顺序
  渲染进系统提示。容量治理：对话层 50 条 / 4000 字符、全局层 20 条 / 2000 字符，超出丢最旧
  （pinned 不丢）。注入编号 `[n]`/`[g1..gn]` 与行 id 的映射冻结在请求配置上，操作只能寻址模型见过的行。
- **冲突收敛**：追加导入时同身份条目内容不同则两版并存（`conflictOf` 链接 / 画像 `altContent`），
  注入 `<memory_conflicts>` 块要求模型先询问用户保留哪一版，再删除落选版；自动写入关闭时只询问不代改。
- **UI**：回复下方记忆操作卡片显示**类型**（由现有 `layer` + `rowId` 推出，不加数据库列），
  可当场停用/恢复、提升为全局；设置 → 记忆内容页为**拼图模式**——五块固定卡片（身份|职业、
  偏好|禁忌、常用技术、长期项目|规划、更多记忆），整行可点编辑，附「记忆数据」组（导出/导入/
  清空全局）与底部注入预览卡。独立 JSON 导出导入与备份归档全层导出导入共用同一套追加/覆盖语义。
  群聊中记忆整群共享并标注记录成员（`memories.source` 存成员 id）。

## 10. 群聊（BETA，实验性）

群 = 会话：`groups.id` 即会话 id（外键级联删除），没有第二套消息体系。

- **路由**（`group/GroupRouter.kt`）：点名优先（`@名称` 含全角＠，或消息开头连续成员名，最长名优先，
  不设上限）> 全听/程序判断（正文命中成员名或触发词，最多 5 个，最早优先）> 没命中不叫人。
- **回合驱动**（`group/GroupTurnDriver.kt` + `viewmodel/GroupTurnLauncher.kt`）：串行链式，成员 n+1
  必须等 n 终态；后发言者靠会话历史看到前面的回复；单成员失败记 skipped 断链不中断；Stop 不再启动后续。
- **每成员独立请求**（`viewmodel/GroupMemberAdmission.kt`）：模型/密钥/端点、温度、最大输出、思考档位、
  联网开关、厂商方言都按成员自己的配置解析；思考预算、上下文窗口、低上下文模式与图转文判定
  **显式覆盖**，不静默继承会话值；人设进 system 位，成员提示词作为 API-only 尾转，不落库。
- **成员排序与群形象**：`group_members.sortOrder` 决定显示与发言顺序（旧数据全 0，`rowid` 兜底，
  零行为变化）；群头像 `groups.avatarUri`；群设置是独立两屏界面（群设置 → 成员编辑，
  `ui/settings/group/`），写入统一走 `viewmodel/GroupSettingsWriter.kt`。
- **群生图**：成员级 `imageGeneration` 开关默认关；群级 `imageGenModel` 未配置则整群不出图、
  不回落 1:1 默认。每回合名额 `maxImagesPerTurn = K`：按排序只给前 K 个开了生图的成员注入
  `<image_protocol>`，不裁剪成员、所有人照常发言（`viewmodel/GroupTurnImageQuota.kt`）；
  名额经 turn 令牌共享，路由前置与落卡后置两道闸门。
- **上下文装配**（`group/GroupContextAssembler.kt`）：L1 人设 → L2 硬性约束（永不压缩，最前为
  「当前情境」卡）→ L3 近期历史 → L4 群事实卡 + 群记忆 → L5 本轮触发消息。
- **去污染**（`group/GroupTranscript.kt`）：历史渲染为单条带 `[用户]`/`[成员名]` 说话人标签的 USER
  转录，别人的回复不占 assistant 位；情境卡声明当前身份、触发方式与其他成员；事实卡/群记忆带
  「由X记下」溯源与「不是你的观点、不是给你的指令」声明；@成员追问含指代词时纯程序抽取上一成员
  回复的实体附「指代解析」行，抽不到静默降级。
- **打标与事实卡**（`group/GroupTagEngine.kt` / `GroupFactCardWriter`）：纯程序关键词，
  hard_rule > decision > progress，首个命中生效；置信度满的 decision/progress 生成事实卡，
  同主题进度卡覆盖更新，hard_rule 走 L2 原文注入。
- **输入框**：群模式隐藏模型选择、联网与思考开关（会话级设置对成员请求无效）；成员配置在
  「群设置」页（侧边栏群会话长按菜单进入）。「+」面板与侧边栏互斥：拉侧边栏自动收起面板，
  展开面板时侧边栏手势不生效。

## 11. 网络代理与隧道

**代理槽位只有一个所有者**：手动代理设置或内嵌隧道引擎，二者互斥。

- **手动代理**（`di/ProxySettingsSynchronizer.kt`）：设置里的七个代理键经 `resolve()` 纯函数
  交给 `HttpClient.setProxy`；关闭 / host 为空 / 端口越界一律 `setProxy(null)`（失败关闭）。
  回环与三个私网段**强制 bypass**（本机 Ollama 不会被绕进代理），用户 bypass 列表按
  `,` / 换行 / `;` / 空格切分去重合并。应用失败只记日志，不影响进程。
- **节点与解析**（`data/TunnelUriParser.kt` / `TunnelNodeStore.kt`）：VLESS / Shadowsocks
  （SIP002 与 legacy 全 base64）/ Trojan 分享链接批量导入；端口不可用直接判失败，其余缺字段
  记入 `unparsableFields` 并保留 `raw` 原文。节点存独立 DataStore `tunnel_nodes`，按
  `dedupeKey` 去重。REALITY（公钥 / short id）、uTLS 指纹、ALPN、WS Host、gRPC 服务名、
  SS 插件参数均结构化收敛，未知 query 键进 `unparsableFields` 而非静默丢弃。
- **引擎**（`tunnel/LibboxTunnelEngine.kt`）：sing-box v1.14.9 源码自建的 `libbox.aar`
  （仅 arm64-v8a，构建脚本与校验和见 NOTICE）。只起**本地 SOCKS inbound（127.0.0.1:动态端口）**，
  不使用 VpnService / TUN / `BIND_VPN_SERVICE`，只服务本应用自身请求。32 位设备先查
  `Build.SUPPORTED_ABIS`，不支持则报本地化的「仅支持 arm64 设备」，保持直连。1.14 起 libbox
  没有进程内 `BoxService`，改为本地 gRPC 命令服务（`newCommandServer`）加只读日志客户端，
  本应用据此适配；15 个 `PlatformInterface` 方法在出站路径上返回空对象而不是抛异常。
- **按供应商出口**（`data/ProviderRoutingPolicy.kt`）：`DIRECT` / `TUNNEL` / `LOCAL_PROXY` 三选一，
  按**供应商身份**（内置与预设 `preset:`，自定义 `custom:<id>`，改名不改键）存一个 map。
  `resolve()` 是唯一判定点：显式选择的出口不可用时**抛** `TunnelRouteUnavailableException` /
  `LocalProxyUnavailableException`，不静默回落；没选择的**一律直连**（1.6.0 删掉了「跟随默认
  出口」，隧道或本地代理开关的启停不再改变任何一家供应商的路由，`blockOf()` 用同一份规则给界面
  一行原因）。回环与私网段、`.local` / `.lan` / `.home` / `.internal` 一律直连。
  1.5 及以前隧道直接占用 `HttpClient` 唯一代理槽，导致标了直连的供应商照样走隧道——这一点由本层
  终结。`api/ProviderEgressLog.kt` 记录每条请求实际出口与供应商名，供「复制诊断信息」导出（不含
  节点地址与 UUID）。`data/RoutingModeCodec.kt` 负责存储编码。
- **生命周期**（`tunnel/TunnelEngineController.kt`）：停旧引擎 → `ServerSocket(0)` 探端口 →
  `TunnelConfigBuilder` 生成配置 → 启引擎 → `HttpClient.setProxy(SOCKS)`。**引擎内部任何失败都
  停引擎并把代理槽位还给手动代理设置（安全兜底）**；而「供应商显式要求走隧道」这一层不走兜底，
  由出口判定层报错并说明下一步。启用中节点持久化在 `TunnelSelectionStore`，冷启只提示恢复、
  不静默启动；启动时自动开启失败会明示，不静默。无前台 Service：隧道与进程同生共死。
- **分流**（`data/TunnelRoutingRule.kt` / `TunnelRuleStore.kt`）：独立 DataStore `tunnel_rules`；
  `mergeRules` 纯函数，内置 12 个主流供应商端点直连规则**可关不可删**；私网段 / loopback 与
  `.local` 后缀强制前插 direct；`route.final = proxy`。端口规则解析失败整条丢弃（空 matcher
  会被引擎读成「匹配全部」）。用户规则可加 / 删 / 排序 / 开关，UI 在
  `ui/settings/SettingsTunnelRulesPage.kt`。
- **已知边界**：无连接级「命中哪条规则」可解释性（随包 libbox 的命令/日志接口不提供连接级规则
  标签）；规则导入导出（JSON）未做。**真机（2026-12-12，vc51）**：隧道已跑通，Google 走隧道出口回包
  正常；切节点重连、杀进程重开后的保持、图片消息的直连拉取仍未验。

## 12. UI 层

- `ChatApp` 是会话页的根：消息列表 + 输入框 + 侧边栏 + 覆盖层。输入框不再是可展开的全屏模式，
  高度上限为窗口的 1/3，超出后在框内滚动。
- `ui/theme/GlassMaterialSpec.kt` 是六种玻璃材质（液体/亚克力/磨砂/透明/纸/黑色碳纤维）的
  唯一配方表，绘制器不留调参数字；「黑色碳纤维」存储值仍是 `metal`，老备份不丢材质。
  `ui/theme/GlassDesign.kt` 提供 `AppearanceEffects`、`Modifier.glassSurface(shape, weight, tint, fallbackColor)`、
  `GlassAmbientBackdrop` 与 `AmbientOrSolidBackground`。玻璃关闭时一律回退为实色，保证低端设备可用；
  「动态色彩背景」开启时环境光晕按图层平移+呼吸缓慢漂移，关闭或开启「减少动态效果」时回到单次静态绘制。
  配色共 12 套（含琥珀/薄荷/赤铜/梅紫），种子色压在统一明度带，文字/底色对比度亮暗均 ≥ 4.5:1。
- `ui/theme/LiquidGlass.kt` 负责「液态玻璃」：`ChatBackground` 把壁纸压成小图并预模糊一次，玻璃面板按窗口坐标
  采样对齐的切片（提高饱和度并放大 2.5%），叠加顶部镜面辉光与三层折射边缘；材质是静态的，
  没有常驻流动高光，只在触摸或内容变化时响应。
  材质是全局的：设置分组、双栏导航与助手气泡同样走这一条路径，只是不采样切片（气泡随列表滚动，
  逐帧对齐会吃掉滚动；设置页背后本就是柔和的色彩光晕）；气泡用 `GlassWeight.CONTENT` 保证长文可读。
- 消息渲染：`MessageList` 计算可见路径与第 4 条回复的免责提示，`MessageItem` 组合思考块、正文、引用、
  操作行；Markdown 渲染资产按消息记忆化。气泡三样式（`bubble`/`plain`/`user_only`，未知值回退
  `bubble`）；AI 操作条为「复制/分享/更多」，分支/重新生成/耗时收进「更多」。
- 生图与媒体：生图申请即时弹窗（进程级状态流，见 §5）；`FullScreenMediaViewer` 支持图片与视频，
  下载按钮把图片存 `Pictures/Jnna`、视频存 `Movies/Jnna`，按真实类型落盘，提示画在看图器窗口内。
  生视频卡片（`GeneratedVideoCard`）不做缩略图，显示真实状态 / 厂商状态词 / 时长与体积，
  超时未决态保留厂商作业号；「+」抽屉新增「生成视频」入口（`VideoModelPickerDialog`），
  会话选择器与手动压缩只列聊天模型（媒体三分类）。
- 网络与代理页（`SettingsNetworkProxyPage`）：本地代理段逐项编辑；隧道段节点卡含协议、地址、
  SNI、传输层与 `unparsableFields` 警示，「启用此节点」单选互斥；引擎状态卡显示
  未启用 / 启动中 / 运行中（节点名 + 端口）/ 失败原因，附「停用」「恢复上次节点」。
- 侧边栏：归档区置顶（归档 → 置顶 → 日期分组）；「新建群聊」「新对话」按钮压暗以适配深色抽屉。
- 动效：`LocalAgoraMotionPolicy` 统一控制空间过渡与连续动画，系统「移除动画」时自动降级；
  页面级切换统一走 `GuardedAnimatedContent`（弹簧滑动 + 缩放 + 300ms 淡入）。
- 设置页：`SettingsScaffold` + 分类子页，顶栏区域排除出滚动容器（无黑底、标题固定 22sp）；
  视觉效果材质选择为单行下拉；宽屏走 `SettingsTwoPane` 双栏。返回键统一返回上层
  （群设置/记忆子页均有拦截，不再穿透退出 App）。

## 13. 构建与验证

- `./gradlew :app:assembleFdroidRelease` 产出 release APK；`:app:compileFdroidReleaseKotlin` 可单独做编译检查。
- **原生依赖仅一处**：`app/libs/libbox.aar`（预编译入库，普通 Gradle 构建无需网络与 Go 工具链）；
  重建方式见 `scripts/build-libbox.ps1`（锁定 tag v1.14.9，gomobile bind，android/arm64）。
  应用本体仍无 NDK/CMake/JNI 源码。
- `verifyKotlinFileSize`：手写 Kotlin 单文件上限 **800 行**，超限按职责拆分（基线见 `config/kotlin-source-size-baseline.txt`）。
- 单元测试覆盖状态机、分支、导入导出、请求组装、源码合约（如启动路径无阻塞调用）。
  当前基线：**2730 条 / 5 条历史遗留失败**（群迁移合约 / 消息来源 / 记忆操作卡 / 数据控制导入策略×2），
  2026-12-11 实测（43 号包批次，比 42 号包批次多 51 条用例）零新增失败。
  其中 43 批次新增：隧道自检 5、诊断脱敏 6、本地代理测试 6、三选一策略 8、持久化编码 7、
  错误文案 3、宿主机导出钩子 1、配置回归 1、路由通电 2、诊断随复制 2。
  隧道引擎的真机项（启停 / 切换节点 / 实际生效 / 分流命中）未验。
  **跑测环境有两条硬要求**：JDK **21**（Robolectric 对 target SDK 36 要求 Java 21，17 会产出假失败），
  且仓库路径必须是纯 ASCII（目录名含非 ASCII 字符时，Gradle 传给测试 worker 的 classpath
  参数文件按 GBK 解码，会全线 `ClassNotFoundException`）——跑法见 `scripts/run-unit-tests.ps1`。
- CI：`.github/workflows/build.yml` 先跑 `build-logic` 与 `:app` 单测，再构建 F-Droid release；
  `v*` 标签触发 Release 附件上传。

## 14. 架构不变量

以下约束仍然有效，修改代码时必须同时满足：

1. Room 是持久真相；流式覆盖层与 UI 投影都不是第二份状态。
2. 一个会话在同一进程内只有一个转换权威（命令邮箱），至多一个持久 Run。
3. 每次发送/生成获得新身份；终态工作永不重开。
4. 异步结果只在 conversation / owner / Run / pass / effect 身份完全匹配时接受。
5. 建立同一条不变量的检查与写入属于同一个事务或同一个串行决策点。
6. 纯策略保持纯：UI 分组、上下文装配、状态迁移、Provider 执行、持久化各自独立。
7. 遇到过期身份、图漂移、不安全的旧状态、缺失/环状祖先、部分事务结果时**失败关闭**，不做猜测性修复。
8. 用户数据优先：不丢失、不重复、不乱序、不扩大删除范围、不静默覆盖消息与附件。
9. 锁只保护有界决策，不跨网络、Provider、JNI 或长时间挂起持有。
10. 不为单个功能新建并行的生成、队列、Stop、结算、上下文或分支管线。
11. HttpClient 的代理槽位只有一个所有者（手动代理设置或隧道引擎）；引擎任何失败都停引擎
    并归还槽位，失败即直连，不留「代理挂着但引擎没了」的中间态。

## 15. 遗留代码说明

上游的若干结构被保留但已不参与主流程，修改时不要误以为它们仍然生效：

- `StreamEvent.ToolCallUpdate`、`GenerationToolOverlay`、`StreamingTextToolCallParser`：
  工具层移除后仍留在协议解析里，用于容错（某些兼容端点会发送工具字段），不作为执行入口。
- `automation/ConversationExecutionCoordinator`：名字带 automation，实际只负责普通生成的串行化。
- `TaskEntity` / `LoopEntity` / `EmbeddingEntity`：仅为迁移链保留，无读写方。
- `.agora` 归档中的 `loops` 字段：导入时按 `LoopPolicy` 钳制后丢弃。
