# NOTICE — 来源、修改声明与第三方组件

本文件按 **GNU GPL-3.0 §5(a)** 记录本衍生作品的来源、修改内容与日期，并保留上游版权声明。
**中文为主，英文摘要见文末。**

---

## 1. 上游作品

| 项目 | 内容 |
|---|---|
| 名称 | **Agora** |
| 作者 | newo-ether（上游仓库版权归其各贡献者） |
| 仓库 | <https://github.com/newo-ether/Agora> |
| 作者官网 | <https://agora.newoether.com> |
| 许可证 | GNU General Public License v3.0（自 v2.2.0 起重授权） |
| 许可证全文 | 本仓库 [LICENSE](LICENSE)，未作任何修改 |

上游将该版本树授权为 GPL-3.0 的原因与过程属于上游项目自身的历史，本分支不代为陈述、也不改写上游记录；本分支只沿用同一许可证。

本衍生作品遵循原作者的 GPL-3.0 许可证，并同样以 **GPL-3.0** 发布（不是「基于 GPL-3.0 另行授权」，而是与上游同一许可证）。本衍生作品的完整源代码即本仓库，以同一许可证提供。

## 2. 本衍生作品

| 项目 | 内容 |
|---|---|
| 名称 | **Jnna** |
| 应用 ID / 命名空间 | `uk.jnna.chat`（上游为 `com.newoether.agora`） |
| 版本 | 1.6.0（versionCode 49） |
| 修改起始 | 2026-11 |
| 修改方 | Jnna 分支维护者 |

**本作品与上游项目无隶属关系，未获上游背书，也不是 Agora 的官方发行版。**

---

## 3. 修改清单

### 3.1 移除的子系统（相对上游 2.x）

| 子系统 | 移除内容 |
|---|---|
| 智能体工具层 | `tool/`、`mcp/`、工具执行器、工具轮次构建器、生成循环中的多轮工具编排 |
| 云提供商 | `api/anthropic/`、`api/gemini/`，以及 OpenAI、Qwen、Groq、OpenRouter、OpenCode Go 等内置适配器。保留 `CustomOpenAiProvider` 以支持任意 OpenAI 兼容端点 |
| 本地推理（0.5.0 移除） | `api/ollama/`（Ollama 适配）、`api/local/LocalProvider`、`LocalModelRuntime`、`LlamaEngine` / `LlamaChatEngine` JNI 层、`app/src/main/cpp/`、`thirdparty/llama.cpp` 子模块、GGUF 导入与 `mmproj` 视觉投影、`EmbeddingModelType.LOCAL` |
| 自动化 | `automation/` 中除 `ConversationExecutionCoordinator`（普通生成串行化，保留）外的全部；Tasks、Loops、cron 调度、WorkManager 运行器、开机接收器 |
| 上游智能体记忆与检索 | `MemoryManager`、`SkillManager`、嵌入索引、语义搜索、嵌入缓存 Worker（1.2.0-BETA 新增的按对话隔离长期记忆为自研实现，见 3.2，与本行移除的上游系统无关） |
| 远程与加密传输 | `remote/`、`ui/remote/`、Conch 加密传输、SSH/Shell 工具 |
| WebUI | `webui/` 及其 `assets/webui/` 前端资源、内嵌 HTTP 服务 |
| 网络代理 | `ProxyConfig` / `ProxyType` 装配、代理设置页、`Authenticator` 接线（1.4/1.5 以自研实现重新引入，见 3.2） |
| 沙箱 | PRoot 运行时、`agora_proot` 原生目标、`proot` 子模块、`build-proot.sh` |
| 上游服务端依赖 | 评分表单与 `newoether.space/api/rating`、崩溃上报与 `newoether.space/crash`、启动时检查更新 |
| 上游仓库附属物 | `docs/` MkDocs 用户手册、`mkdocs.yml`、MkDocs 部署工作流、`server/`（评分与崩溃后端）、`fastlane/` 元数据与截图、旧版界面截图资产、依赖旧包名的截图脚本 |

### 3.2 新增与重做

- **长期记忆（1.2.0-BETA，自研）**（`api/MemoryMarkup.kt`、`viewmodel/MemoryPromptSection.kt`、
  `viewmodel/MemoryEffectRunner.kt`、`data/local/MemoryEntity.kt`、`data/local/MemoryOpRecordEntity.kt`、
  `data/local/UserProfileEntity.kt`、`viewmodel/ChatViewModelGlobalMemory.kt`、
  `data/MemoryArchive.kt`、`ui/settings/SettingsMemoryContentPage.kt`）：
  两层记忆。对话层按对话严格隔离；全局层（`user:local`）含 4 字段白名单用户画像与全局事件，
  跨对话共享，写入由「允许写入全局记忆」开关门禁（默认关）。模型按注入协议在回复末尾输出
  记忆操作（set/保存/更新/删除），解析后写入本机 Room（`memories`、`memory_op_records`、
  `user_profile` 表），后续请求按固定顺序注入系统提示词；设置 → 记忆与数据 → 记忆提供开关
  （默认关）与管理，回复下方有带层级徽章的记忆操作卡片。「记忆内容」页把画像与全局记忆合并为
  名称-内容列表，页内直接编辑保存；记忆可导出为独立 JSON 文件并导入（含全部层，追加/覆盖两种方式，
  默认追加；追加冲突两版并存并由模型询问用户收敛）。数据控制备份归档（v8）的 `memories.json`
  同样包含全部记忆层，导入支持追加/覆盖，覆盖按条目身份替换、不清空整表。
  无语义检索、无云端同步；与 3.1 移除的上游记忆系统无关。
- **群聊（1.2.0-BETA，BETA 实验性）**（`group/`、`viewmodel/ChatGroupTurnCoordinator.kt`、
  `data/local/GroupEntity.kt`、`GroupMemberEntity.kt`、`GroupFactCardEntity.kt`）：
  侧边栏「新建群聊」，多个 AI 成员各用各的人设与模型，按 @/点名与倾听模式路由、串行发言，
  群内记忆共享并标注记录成员。上下文去污染（`group/GroupTranscript.kt`）：群历史渲染为带
  说话人标签的单条用户消息，L2 最前注入「当前情境」卡，群事实卡/群记忆带记录者溯源与归属声明，
  @成员追问的指代词按程序抽取继承上一成员回复的实体。功能仍在迭代，不保证完善。
- **DeepSeek 提供商**（`api/openai/DeepSeekProvider.kt`）：内置默认端点 `https://api.deepseek.com`。
- **服务端联网搜索**：按厂商传输协议分流声明托管搜索工具/请求体开关（DeepSeek flash、GLM/星火、
  千问/混元/文心、MiniMax Responses），解析 `delta.annotations` 中的 `url_citation` 生成本地引用
  事件（`api/openai/ChatCitationEvents.kt`）；1.3.0 起兼容模式（非官方域名端点）不提供联网。
- **工具语法清洗**（`api/ServerToolMarkup.kt`）：当模型把工具调用写成正文（DSML 方言）时，请求重放与界面渲染都会剥离，
  并在声明服务端工具时追加一段系统提示，说明搜索由服务端执行、没有客户端函数可调。
- **厂商方言表与供应商预设（1.3.0 重做）**（`data/VendorDialect.kt`、`data/VendorDialectTable.kt`、
  `data/OpenAiCompatiblePresets.kt`）：思考开关形状、推理强度枚举、联网字段、长度字段与采样剥离策略
  收进一张按官方文档逐条注明来源的方言表，覆盖 10 家供应商，档位按模型级能力表裁剪；
  `VendorRequestAdapter` 改为读表投影。内置预设由 3 家扩充到 **9 家**（千问/豆包/混元 +
  智谱 GLM/Kimi/文心/星火/MiniMax/阶跃），手建端点默认按接口地址域名判定方言、可手动指定。
  接口地址非厂商官方域名时一律走标准 OpenAI 兼容请求体，不发联网字段、不按模型名猜方言。
- **生图桥与媒体查看（1.3.0）**（`viewmodel/ImageBridgeDispatcher.kt`、`ImageJobRegistry.kt`、
  `ui/chat/message/GeneratedImageCard.kt`、`ui/chat/FullScreenMediaViewer.kt`）：文本模型经正文
  标记申请生图，申请改为进程级状态流驱动的即时确认弹窗（不写消息卡片，确认才发起请求、忽略
  不扣额度）；出图落进消息图片列，视觉模型下一轮自动带图、图转文模型转写缓存。全屏看图器
  新增下载按钮，图片存 `Pictures/Jnna`、视频存 `Movies/Jnna`，按真实类型落盘并在窗口内提示。
- **会话归档（1.3.0）**：侧边栏归档区置顶，`conversations.isArchived` 纯增量列。
- **群聊增强（1.3.0）**：群头像、成员排序、成员级生图开关（默认关）、群级生图模型与每回合
  出图上限（未配置则整群不出图、不回落 1:1 默认）；成员请求配置完全隔离；群设置改为独立两屏
  界面；每回合生图名额按排序注入前 K 个成员。
- **玻璃材质配方表与配色（1.3.0）**（`ui/theme/GlassMaterialSpec.kt`）：六种材质
  （液体/亚克力/磨砂/透明/纸/黑色碳纤维）全部参数收进一张表；「拉丝金属」改为黑色碳纤维，
  存储值不变。配色 8 → 12 套（琥珀/薄荷/赤铜/梅紫），对比度均 ≥ 4.5:1。消息气泡新增
  「仅用户气泡」样式，操作条收进「复制/分享/更多」并新增耗时。
- **记忆拼图页与 type 协议（1.3.0）**：记忆内容页改为五块固定卡片，整行可点编辑，新增记忆数据
  组与注入预览卡；记忆操作改由 `type` 字段决定进画像还是全局记忆（旧 `key`/`scope` 格式完全
  兼容）；消息记忆卡片显示类型，不加数据库列。
- **更多供应商预设与原生协议（1.3.1–1.3.2，自研）**（`api/anthropic/`、`api/google/`、
  `data/ProtocolProviderPresets.kt`）：GPT / Grok / Gemini / Claude / MiMo 五条预设开放，与其余预设
  同列一份「内置供应商」列表。**Claude 走 Anthropic 原生 Messages 协议**（`x-api-key` +
  `anthropic-version`、提示缓存 `cache_control` 5m/1h、官方 `web_search` 托管工具），
  **Gemini 走 Google 原生 generateContent 协议**（`x-goog-api-key`、思考按家族
  `thinkingBudget`/`thinkingLevel` 二选一、`googleSearch` 接地联网并透出搜索词与引用）；
  GPT / Grok / MiMo 统一走 Responses API 联网（MiMo 联网字段形状未见官方文档，失败关闭）。
  新建自定义供应商可选协议：OpenAI 兼容 / Google 原生 / Anthropic 原生。
- **生图范式与生视频（1.3.3，自研）**（`api/video/`、`data/ModelMediaKind.kt`）：生图分
  独立端点（OpenAI / xAI）与聊天内嵌（Gemini Nano Banana 家族，provider 自行落盘）两种范式；
  xAI 生图改发 `aspect_ratio` + `resolution`，拦截明确报 `image_blocked`。生视频为统一异步
  轮询作业模型，三方言（OpenAI `/videos` multipart、xAI `/videos/generations`、Veo
  `predictLongRunning`），完成后自动下载落盘（512MB 上限）；媒体模型按 CHAT/IMAGE/VIDEO
  三分类，会话选择器与手动压缩只列聊天模型。
- **网络代理与隧道节点（1.4，自研）**（`di/ProxySettingsSynchronizer.kt`、
  `data/TunnelUriParser.kt`、`TunnelNodeStore.kt`、`ui/settings/SettingsNetworkProxyPage.kt`）：
  本地代理设置首次真正接入 `HttpClient`（仅本应用自身请求；回环与私网段强制 bypass，
  本机 Ollama 不会被绕进代理）；VLESS / Shadowsocks（SIP002 与 legacy）/ Trojan 分享链接
  批量导入解析，缺字段记入 `unparsableFields` 并保留原文，不崩不静默丢弃。
  **归属说明**：代理装配在上游 2.x 中已有（`ProxyConfig` / `ProxyType` 与
  `Authenticator` 接线，见 3.1 移除项）；本项目在移除后重新实现，并扩展到隧道节点管理，
  属于大幅改造与重写，不是从零发明该能力。
- **内嵌隧道引擎与自定义分流（1.5，自研）**（`tunnel/`、`data/TunnelConfigBuilder.kt`、
  `TunnelRoutingRule.kt`、`TunnelRuleStore.kt`、`ui/settings/SettingsTunnelRulesPage.kt`）：
  内嵌 sing-box libbox 引擎（见第 5 节），节点一键启用，应用自身请求经本机回环 SOCKS 端口
  走隧道；**不使用 VpnService / TUN，不申请 VPN 权限，不接管其他应用流量**。自定义分流规则
  可增删/排序/开关（域名后缀、关键词、IP 段、端口；动作代理/直连/拦截），内置 12 个主流供应商
  端点直连规则可关不可删，私网与回环强制直连。引擎启动失败即回直连；冷启动只提示恢复上次
  节点、不静默启动。视频侧同批加入：超时不判失败（30 分钟上限 + 打开会话只续查一次、绝不
  重复提交）、时长 1–60 秒透传、每次生成先确认 + 独立每日额度闸门（默认 20 可调）。
  **归属说明**：隧道引擎本身是内嵌的第三方 sing-box libbox（GPL-3.0，见第 5 节），
  上游 2.x 不含该引擎；本项目编写的是引擎的装配、配置生成、路由策略与界面，
  不得表述为「从零自研隧道引擎」或「自研协议实现」。
- **分流判定收口（1.6.0）**（`data/ProviderRoutingPolicy.kt`、`api/HttpClient.kt`、
  `api/ProviderEgressLog.kt`、`di/ProxySettingsSynchronizer.kt`）：直连 / 隧道 / 本地代理三个出口
  改由同一份数据判定，参数与选择同在「网络与代理」一页（旧数据迁移不丢），每条供应商请求记录
  实际出口与供应商名供诊断导出；供应商错误按状态类映射为一句人话加下一步，原始状态码只随
  「复制诊断信息」带出且已脱敏。1.6.0 起没单独设置的供应商一律直连，隧道或本地代理开关的启停
  不再改变任何一家的路由。
  **归属口径**：在上游代理功能基础上大幅改造，新增内嵌隧道引擎与按供应商分流；
  上游不含这两项能力，也不是从零自研隧道协议的实现。
- **品牌与标识**：应用名、启动图标（含自适应图标，1.3.0 与 1.6.0 各换新一次 Logo：标按画布
  50% / 70% 居中落在 66/108 与 72/108 安全区内，背景纯黑）、主题名 `Theme.JnnaChat`、相册目录
  `Pictures/Jnna`、引导页动画（由内置 MP4 改为 Compose 绘制）、关于页（0.6.0 起为
  「缘起 / 定位 / 重构 / 合规与边界 / 声明」五块叙事 + 许可证全文入口）。
- **提供商图标**：`res/drawable/provider_*.xml` 取自社区图标库 **lobe-icons**
  （<https://github.com/lobehub/lobe-icons>，MIT，Copyright (c) 2023 LobeHub）并转换为
  Android VectorDrawable；未知端点回落到本仓库绘制的通用端点符号，不再使用云朵占位。
  MIT 许可证全文随 APK 收录于 `assets/licenses/LICENSE-LOBE-ICONS.txt`。
- **输入区与「+」功能抽屉**（`ui/chat/bottombar/`）：控制行重排为模型、思考、联网、上下文环、
  加号与发送；新增微信输入法式的全宽半透明磨砂抽屉（`ComposerFunctionDrawer.kt` /
  `ComposerDrawerHost.kt`），两页承载上下文看板、附件入口与高级开关，打开时收起键盘，
  点抽屉外、系统返回或顶部把手均可关闭。聊天正文直接消费 IME inset，键盘升起时列表收缩。
- **内置字体**：`res/font/jetbrains_mono_*.ttf`（Copyright 2020 The JetBrains Mono Project Authors）、
  `res/font/mioutfit_variable.ttf`（Copyright 2021 The Outfit Project Authors）与
  `res/font/great_vibes.ttf`（Copyright 2010 The Great Vibes Pro Project Authors），均按
  SIL Open Font License 1.1 分发；OFL 全文与三条版权声明收录于
  `assets/licenses/LICENSE-OFL-1.1.txt`。
- **界面重做**：亚克力玻璃主题（`ui/theme/GlassDesign.kt`）、自定义聊天背景、可选消息气泡、
  粒子式思考档位滑块、120Hz 刷新率请求、侧边栏日期分组、输入框一体化布局。
- **启动与输入法**：`util/StartupTrace` 启动打点、数据库启动门优先、诊断与分词表延后到空闲线程、
  原生库改为按需 `dlopen`、语言设置改用 SharedPreferences 镜像、IME inset 量化以避免键盘抖动。
- **免责声明**：设置页页脚与每第 4 条模型回复的操作行显示「由AI生成 注意甄别」。

### 3.3 行为变化

- 请求**不再携带任何客户端工具声明**；服务端联网工具只按各厂商官方形状声明
  （DeepSeek flash、GLM/星火的 `web_search`、Anthropic `web_search_20250305`、Gemini
  `googleSearch` 等，见 3.2），兼容模式端点不声明任何联网字段。
- Room 数据库版本 47：上游 `MIGRATION_36_37` 清空语义索引与自动化表；`tasks` / `loops` / `embeddings`
  表结构保留以维持迁移链，但本分支不再写入或读取其内容。后续迁移新增记忆
  （`memories`、`memory_op_records`、`user_profile`）与群聊（`groups`、`group_members`、`group_fact_cards`）表，
  为 `memories` 增加展示用 `title` 列（43 → 44），再为 `memories` 增加 `conflictOf`、
  `user_profile` 增加 `altContent`/`altUpdatedAt`（44 → 45）；1.3.0 为群表增加
  `avatarUri`/`imageGenModel`/`maxImagesPerTurn`、成员表增加 `sortOrder`/`imageGeneration`
  （45 → 46），为 `conversations` 增加 `isArchived`（46 → 47），均纯增量。
- 设置导航仅保留：服务（提供商、模型、网络与代理）、回复（系统指令、生成、上下文、标题生成）、
  多模态（语音转写、生图/生视频）、记忆与数据（记忆、数据控制）、外观与语言、开发者（隐藏）、关于。
- `AndroidManifest.xml` 不再声明 WebUI 服务、自动化/开机/Shell/询问用户等接收器、沙箱文档提供者及相关权限。
- 应用不再发起任何遥测、评分、崩溃上传或更新检查请求。
- 引导页不再播放上游内置的四段 MP4，改为代码绘制；提供商列表以 DeepSeek 与内置预设为主。
- 0.5.0 起应用**不含任何本地推理**：Ollama 与本机 llama.cpp 推理整体移除，所有模型输出统一经
  云端服务方处理与审核监管；APK 不再包含原生库，构建不再依赖 NDK/CMake
  （1.5 起含唯一例外：可选隧道引擎 `libbox.aar`，见 3.2 与第 5 节；仍无任何本机推理）。
- 0.5.1 起移除**自建自定义提供商入口**：可用提供商收敛为 DeepSeek 内置与供应商预设
  （预设底层仍创建自定义提供商记录）；聊天背景新增选图后的裁剪选择步骤。
- 0.5.2 起聊天背景改为「选图后直接保存 + 比例提示」，不再提供裁剪步骤。
- 0.6.0 起**恢复自建自定义提供商入口与 Ollama**，但只走兼容模式：请求层只发送标准 OpenAI 字段
  （`reasoning_effort`、`web_search_options`），不按端点域名或模型名推测厂商私有字段；Ollama 以
  `http://127.0.0.1:11434/v1` 作为普通 OpenAI 兼容端点接入，不含本机推理或原生代码。
- 0.6.0 起**删除提供商详情页的 Responses API 选项**：本分支聚焦对话，不承载 Responses 编排；
  数据层的旧记录仍可解码。（1.3.1 起 Responses 仅作为 MiniMax / GPT / Grok 的服务端联网
  传输通道重新接入，不是用户可选的编排模式。）
- 0.6.0 起**默认备份目录改为 `Download/JnnaChat/Backup`**，备份与导出文件名改用 `JnnaChat_` 前缀；
  旧目录中由本分支早期版本写出的文件仍可被识别与清理。
- 0.8.0 起**默认备份目录改为 `Download/Jnna/Backup`**、相册目录改为 `Pictures/Jnna`；
  旧路径（`Agora/Backup`、`JnnaChat/Backup`）在读写时自动改写，旧备份文件仍能被识别与清理。
- 0.6.0 起**关于页改为五块叙事**（缘起 / 定位 / 重构 / 合规与边界 / 声明），并保留
  「致谢与来源」分组（原作者、原仓库、原作者官网、本版本修改说明、许可证全文入口）；
  移除的是 Issue、贡献、上游隐私政策外链与 MIT 历史等条目。
- 0.6.0 起**默认压缩提示词改写为中文**（不再是上游的英文预设），控制消息标签改为
  `<jnna_compact_control>`。
- 0.7.0 起**内置预设收敛为 4 家**（千问/智谱/豆包/混元），Kimi、MiniMax、文心、星火、阶跃、
  硅基流动的预设条目移除，改由用户以自定义端点（兼容模式）接入；已创建的记录与其
  `VendorFlavor` 保留。`data/VendorFlavor.kt` 中的方言映射不删除，仅不再暴露预设入口。
- 1.3.0 起**内置预设扩充到 9 家**（新增智谱 GLM/Kimi/文心/星火/MiniMax/阶跃），方言判定改为
  只认接口地址域名；**兼容模式不再提供联网**（请求不发联网字段、界面不显示开关）。
  MiniMax 不再提供推理档位（官方未文档化 `reasoning_effort`）；千问/豆包/MiniMax 长度字段
  改用 `max_completion_tokens`；思考模式下按厂商剥离采样参数。
- 1.3.1 起 **GPT / Grok / Gemini / Claude / MiMo 预设开放**，供应商统一为一份内置列表；
  自定义供应商可选协议（OpenAI 兼容 / Google 原生 / Anthropic 原生）；方言判断行保留手动选择，
  存储值永不迁移，解析结果并列展示。
- 1.3.3 起**生视频接入**（OpenAI / xAI / Veo 异步作业），媒体模型三分类（聊天/生图/生视频），
  会话选择器与手动压缩只列聊天模型；生图新增聊天内嵌范式（Gemini）。
- 1.4 起**本地代理设置真正生效**：仅作用于本应用自身请求，回环与私网段强制 bypass；
  视频轮询上限 10 → 30 分钟，超时保留厂商作业号、重开会话只续查一次绝不重复提交；
  视频时长 1–60 秒透传厂商；视频生成每次先确认，独立每日额度（默认 20 可调）。
- 1.5 起 **APK 含唯一原生库** `libbox.aar`（可选隧道引擎，仅 arm64-v8a）：引擎只在用户启用
  节点时启动，仅在本机回环 SOCKS 端口转发本应用自身请求；不使用 VpnService / TUN、不申请
  VPN 权限、不接管其他应用流量；启动失败即回直连，冷启动不静默恢复节点；无前台保活，
  进程被杀隧道即断。32 位设备上引擎不可用，行为是提示不支持并保持直连。

### 3.4 协议与署名

- 上游版权声明与 `LICENSE` 全文均完整保留。
- 应用内「设置 → 关于 → 致谢与来源」列明原作者、原仓库、原作者官网、许可证与
  「本版本主要修改」的说明；本文件与 `LICENSE` 另在源码分发包中提供同一署名与修改清单。
- 若再分发，请保留本文件与 `LICENSE`，注明修改，并以 GPL-3.0 提供完整对应源码。

---

## 4. 商标与标识

上游的项目名称、图标与截图**不随代码许可证授权**。本分支因此：

- 使用自有名称 **Jnna**、自有启动图标与引导动画；
- 使用独立应用 ID `uk.jnna.chat` 与独立签名密钥，可与上游版本并存安装；
- 不在应用内、文档中或以任何形式暗示本作品为官方版本或获上游背书。

上游名称仅在第 1、3 节这类必要的来源说明中作为事实性引用出现。

---

## 5. 第三方组件

| 组件 | 许可证 | 说明 |
|---|---|---|
| AndroidX / Compose / Material 3 | Apache-2.0 | UI 与生命周期 |
| Room | Apache-2.0 | 本地数据库 |
| OkHttp / Okio | Apache-2.0 | HTTP 与流式读取 |
| kotlinx.serialization / coroutines | Apache-2.0 | JSON 与并发 |
| Coil | Apache-2.0 | 图片加载 |
| BouncyCastle | MIT | 加密辅助 |
| **sing-box / libbox**（`app/libs/libbox.aar`） | GPL-3.0 | Copyright (C) 2022-2026 SagerNet (<https://github.com/SagerNet/sing-box>)。1.5（2026-12-09）引入的可选隧道引擎：由本项目从锁定 tag **v1.14.9** 源码自行构建（`scripts/build-libbox.ps1`），仅在用户启用节点时启动，只在本机回环 SOCKS 端口上转发**本应用自身**的请求；不使用 `VpnService` / TUN，不接管其他应用流量，不含任何遥测。构建参数：`gomobile bind -target=android/arm64 -androidapi=24 -tags=with_utls,with_grpc,with_clash_api -ldflags="-s -w -checklinkname=0" ./experimental/libbox`（`with_utls` 为 REALITY / uTLS 指纹所必需；`with_grpc` 为完整 gRPC 传输；`with_clash_api` 为 clash-server / API 所必需，缺该 tag 时 libbox 初始化即失败）。QUIC / WireGuard / v2ray-api / ACME / DHCP / Tailscale 未编译，本应用生成的配置亦不引用它们。供应链记录：模块 `github.com/sagernet/sing-box@v1.14.9` 的 `h1:` 校验和 `h1:q/CkUtdghc6I6zhb4NGQJXKgh/xxFS4iYZkCjvinzsI=`；产物 `libbox.aar` SHA-256 `3321E3695E9A06BC158E367BC52FD0977452ED6F0C3B930CA7428A45ADA33739`（13,967,596 字节，仅 `arm64-v8a`）。版本沿革：1.5（2026-12-09）引入时锁 v1.12.9（`h1:g6xLuM27NJR74ZQECveAKPyGDdhW2N1OR5cbDMurSQ8=`，10,543,657 字节，SHA-256 `03CF8DC3CA43EC75FA34C58D504A51B723AAAC5F4BD1060DE2353BC39136319C`），1.6（2026-12-11）升到 v1.14.9——上游 1.14.5 起移除了对 X25519MLKEM768 的过滤，REALITY 才能连上新版 Xray 服务端。1.14 起 libbox 不再有进程内 `BoxService`，改为本地 gRPC 命令服务（`newCommandServer`）加只读日志客户端（`newCommandClient`），本应用据此适配。上游许可证全文随 APK 收录于 `assets/licenses/LICENSE-GPL-3.0.txt`（与本仓库 `LICENSE` 同一份文本） |
| **Inter**（拉丁/数字字形） | SIL Open Font License 1.1 | Copyright 2016 The Inter Project Authors（<https://github.com/rsms/inter>）。内置为应用默认字体的拉丁部分 |
| **MiSans**（汉字/全角标点字形） | MiSans 字体知识产权许可协议（小米，免费商用） | Copyright © 2020-2025 Beijing Xiaomi Mobile Software Co.,Ltd. All Rights Reserved. 本应用在软件中明示使用了 MiSans 字体；字体以 GB2312 子集嵌入，未改变字形外观，版权声明保留在字体文件与本节中 |
| 其余 Gradle 依赖 | 各自 | 全文见 `app/src/main/assets/licenses/`，应用内「关于 → 开源许可」可查看 |

**字体使用声明（MiSans 许可第 2.1 条要求）**：本应用（Jnna / `uk.jnna.chat`）使用了 MiSans 字体，
仅作界面文本显示，未对字体字形进行改编或二次开发；字形以 GB2312 子集形式与 Inter 合并嵌入，
合并文件保留原始版权声明与许可说明（字体 `name` 表 ID 0/13/14）。构建流程见
`scripts/build-app-font.py`。

---

## English summary

This project is a derivative work of **Agora** (<https://github.com/newo-ether/Agora>), copyright
its respective authors, licensed under **GPL-3.0**. The upstream licence text is retained verbatim
in [LICENSE](LICENSE).

Modifications began in November 2026. In summary: the agent platform was removed (tool layer, MCP,
automation, memory/RAG, remote sessions, WebUI, network proxy, PRoot sandbox), cloud providers were
reduced to DeepSeek plus user-defined OpenAI-compatible endpoints, DeepSeek server-side web search
with citations was added, popular-provider presets and thinking dialects were added, the app was
rebranded as **Jnna** with a new icon, application id `uk.jnna.chat` and a new signing key,
and the UI was rebuilt (glass surfaces, custom wallpaper, particle thinking slider, 120 Hz, new
startup and IME handling). Telemetry, rating submission, crash upload and update checks were
removed entirely. As of 0.5.0, Ollama and on-device llama.cpp inference (including the llama.cpp
submodule and all native code) were removed as well: model output is produced exclusively by cloud
providers and moderated by them, and the build no longer needs NDK/CMake. As of 1.2.0-BETA, a
self-built long-term memory (local only, off by default; per-conversation layer plus a global
profile/events layer whose writes are gated by a separate default-off switch, a unified
memory-content page with in-place editing, standalone JSON export/import, full-layer backup
export/import with append-or-overwrite modes and model-mediated conflict resolution, no semantic
retrieval) and an experimental group-chat mode (BETA, with speaker-labelled transcripts, a
per-member situation card and recorder provenance on shared facts/memories to keep members from
absorbing each other's personas) were added; the upstream
memory/RAG system remains removed. As of 1.3.0, vendor request dialects are driven by a single
table sourced from each vendor's official documentation (10 providers, model-level thinking
caps, 9 built-in presets; non-official endpoints run in compatibility mode without web search),
image-generation requests became an instant confirmation dialog backed by a process-level state
flow, the fullscreen media viewer gained one-tap save for images and videos, conversations can be
archived, group chats gained avatars, member ordering and opt-in per-member image generation with a
group-level model and per-turn cap, six glass materials live in one spec table with 12 colour
schemes and a third bubble style, and the memory content page became a fixed-card puzzle layout
with a type-driven write protocol (legacy format still accepted). As of 1.3.1–1.3.2, five more
presets (GPT / Grok / Gemini / Claude / MiMo) joined one flat built-in provider list, with native
Anthropic Messages and Google generateContent providers (prompt caching, hosted web search /
grounding) alongside the OpenAI-compatible path, and a protocol choice for custom endpoints.
As of 1.3.3, image generation supports both standalone endpoints and chat-inline models, and
text-to-video runs as a unified async job model across OpenAI / xAI / Veo with automatic download.
As of 1.4, the stored local-proxy settings actually apply to this app's own HTTP requests (loopback
and private ranges always bypassed), tunnel share-URIs (VLESS / Shadowsocks / Trojan) can be
imported and managed, video jobs survive the local poll ceiling and are resumed exactly once,
clip length is a 1–60 s pass-through, and every video submission is confirmed against a separate
daily quota. As of 1.5, an embedded sing-box libbox engine carries this app's own requests through
a user-enabled node with custom routing rules (fail-direct on any error, no silent cold-start
reconnect). The full list is in section 3 above.

Upstream's name, logo and screenshots are not covered by the code licence and are not used as a
claim of origin or endorsement. This build carries one native library and no bundled model runtime:
the optional sing-box `libbox` tunnel engine (GPL-3.0, built from source at tag v1.14.9, arm64-v8a
only), which starts only when the user enables a node, forwards only this app's own requests over a
loopback SOCKS port, and uses no VpnService / TUN and no VPN permission. There is still no on-device
inference. Dependencies keep their respective Apache-2.0 / MIT / GPL-3.0 licences, listed in-app
under About → open-source licences.

