# 变更记录

本文件记录 Jnna 的版本变更。格式参考 Keep a Changelog，版本号遵循语义化版本的简化形式
（`主.次.修订`，不带字母后缀）。

上游 Agora 的历史变更不在此列，请查阅上游仓库。

---

## [1.1.0] — 2026-11-19

首个公开发布版本（versionCode 30，`jnna.apk`）。

### 新增

- 设置页「查看文档」不再只弹离线提示：按当前页面跳到官网手册对应章节（`/settings/<slug>`）。
- 关于页三处项目入口接通：源码仓库、官网、说明文档。
- 发布产物统一命名 `jnna.apk`（版本号写在 APK 内，不进文件名）；新增 `.gitattributes` 统一换行。

### 变更

- 应用内修改日期更新为 2026-11-19。
- release 缺少 keystore 时打印警告，避免把 debug 签名的包当正式包发出去。
- Gradle 根项目名 `Agora` → `Jnna`。
- CI 监听分支 `master` → `main`；移除已无用的 NDK 安装步骤。

### 安全

- 明文 HTTP 收敛到回环地址（`localhost` / `127.0.0.1` / `10.0.2.2`）。局域网自建的
  `http://192.168.x.x` 端点不再放行，请改用 `https` 或 `adb reverse` 映射到本机端口。

### 清理

- 删除 57 条无引用的上游遗留字符串（记忆 / 终端 / 沙箱 / 技能等）。
- 公开源码包不含内部接力文档与上游事件记录（第三方纠纷不由本分支代为陈述）。

---

## [0.8.4] — 2026-11-18

澄清许可证表述：Jnna 遵循原作者 GPL-3.0，并同样以 GPL-3.0 发布。

### 变更

- **许可证措辞撇清**：应用内「致谢与来源」与「合规边界」原文从「基于 GPL-3.0 … 修改而来」
  改为「遵循原作者 Agora 的 GPL-3.0 许可证，并同样以 GPL-3.0 发布」——明确 Jnna 自身就是
  GPL-3.0，而非在 GPL-3.0 之上另行授权，避免被误读为「非 GPL-3.0 的衍生授权」。
- **许可证全文原样保留**：`assets/licenses/LICENSE-GPL-3.0.txt` 与上游 `LICENSE` 逐字节一致
  （674 行，未作修改），许可证弹窗展示的即这份原文。
- 许可证弹窗顶部说明同步改为「遵循原作者 GPL-3.0 并以 GPL-3.0 发布，以下为随应用分发的原文」。
- 全部 12 种语言同步更新；`NOTICE.md` §1 补充同样的「遵循并发布」表述。

---

## [0.8.3] — 2026-11-18

关于页许可证可查看；新增可选的每回复 Token 统计尾部。

### 变更

- **许可证可查看**：版本行里的「许可证」字样改为可点击的主色文字，点击弹出完整
  GNU GPL-3.0 全文（随 APK 分发的 `assets/licenses/LICENSE-GPL-3.0.txt`）。关于页底部
  的「许可证」条目本就可打开同一全文，现在版本行也直接可达，不再是纯文字。
- **Token 统计（默认关）**：设置 → 生成 新增「显示 Token 统计」开关。开启后每条助手回复
  尾部打印一行：首 Token 延迟、平均 t/s、总计 Token、输入 Token。未上报的类别自动省略，
  不臆造零值。
  - 数据来源：`TokenUsage` 新增 `firstTokenLatencyMs`（请求开始到首字节，TTFT），由
    `RequestTokenUsageAccumulator` 在每次请求开始时计时；多轮工具循环取最早一次。
  - 持久化：`messages` 表新增 `firstTokenLatencyMs` 列（数据库 37→38，可空，旧消息无此值）。
  - 平均 t/s 复用既有的 `generationDurationMs`（输出 Token / 生成区间，不含首字节等待）。

---

## [0.8.2] — 2026-11-18

首屏与「自带密钥」页改用优雅书写体，并给词标加点缀。

### 变更

- **内置字体**：新增 `res/font/great_vibes.ttf`（Great Vibes，OFL-1.1，
  Copyright 2010 The Great Vibes Pro Project Authors）。许可全文与版权行并入
  `assets/licenses/LICENSE-OFL-1.1.txt`，NOTICE 同步。
- **首屏词标**：`Jnna` 改为 Great Vibes 书写体 + 银色渐变，按笔迹从左到右显出（7.2s 循环）；
  词下新增点缀——两条由中心向外的发丝线 + 中央小菱形，在字写完后 0.74→1.0 的阶段依次浮现。
- **「自带密钥」页中心**：不再使用应用图标，改为同一书写体的单个 `J`（银色渐变、圆形细边）。
- 两种场景用同一字体与同一渐变，避免出现"两个 Logo"。

---

## [0.8.1] — 2026-11-18

首屏排版返工、换新图标、关于页补许可证与引导文案。

### 变更

- **新图标**：改用新一版星空环标志（纯黑底），前景缩至 86% 居中，圆形遮罩下主体完整不裁切；
  5 个密度与传统/圆形图标同步。
- **首屏词标重排**：去掉衬线斜体、绿色 J 叠字和下划线，改为整词银色渐变的无衬线粗体，
  书写动画与笔尖光晕保留——和启动图标是同一个手势，不再像签名。
- **「自带密钥」页中心标记**：删掉手绘 J，改为启动图标本体（圆形裁切 + 细描边），
  与桌面图标一致。
- **新对话问候**：由单独一个「早上好」改为「早上好！欢迎使用 Jnna。」（四档时段各自成句，12 语言）。
- **关于页版本行**：`v0.8.1 (26) · GPL-3.0 许可证`。
- **引导页文案**：「连接 8+ 个 AI 供应商或通过 llama.cpp 本地运行模型」改为
  「连接 4 个内置模型供应商，或通过 Ollama 接入你的模型」（12 语言）。

---

## [0.8.0] — 2026-11-18

应用更名为 **Jnna**，换新图标，砍掉智谱 GLM，新对话按时段问候。

### 变更

- **更名**：显示名 `Jnna`（应用名、通知、崩溃提示、诊断包、分享标题、关于页与全部文档）。
  包名 `uk.jnna.chat` 保持不变——改包名会变成另一个应用，旧数据无法继承。
  应用创建的目录同步改名：`Download/Jnna/Backup` 与 `Pictures/Jnna`；旧路径
  （`Agora/Backup`、`JnnaChat/Backup`）在读写时自动改写，旧备份文件仍能被识别与清理。
- **新图标**：使用提供的星空 J 标志生成自适应图标（黑色背景 + 全幅前景）与各密度传统图标/圆形图标。
- **内置预设再收敛**：移除智谱 GLM。内置列表现为 DeepSeek、通义千问、豆包、腾讯混元 + 本地 Ollama；
  GLM 与其余厂商一样，用自定义端点（兼容模式）接入。历史 GLM 记录保留原方言，不受影响。
- **新对话问候按时段**：`欢迎使用 Jnna` 改为按设备时间显示 早上好 / 下午好 / 晚上好 / 夜深了
  （05–10、11–17、18–22、其余）。
- **关于页新增链接区**：信息组下方一行 `GitHub↗  Jnna 官网↗  说明文档↗`，以及
  「遇到问题？请访问说明文档，或发送邮件至 jnna.uk@outlook.com」（邮箱可点，直接调起邮件应用）。
  三个链接地址暂未配置，点击提示「链接待配置」，填地址只改 `SettingsAboutPage.kt` 三个常量。

### 验证

- 逐个核对了保留四家的请求字段：DeepSeek（`deepseek_web_search` + thinking）、千问（`enable_search` +
  `search_options` + `enable_thinking`/`reasoning_effort`）、豆包（`thinking` + 7 档 effort，联网仅 Responses）、
  混元（`web_search_options` + `reasoning_effort`），与厂商文档一致。

---

## [0.7.1] — 2026-11-18

GLM 联网真正跑通：补 `search_engine`，并修掉「系统提示禁止模型承认联网」这一根因。

### 修复

- **GLM 工具缺 `search_engine`**：请求已被接受（不再 1214），但工具不会被真正执行。
  现按文档补 `"search_engine": "search_pro"`（`search_std` 更便宜，按需可调）。
- **系统提示与联网能力互相矛盾（根因）**：默认系统提示词最后一句是
  「不要声称你能访问工具、文件或实时数据」。开启联网后模型严格照做，于是明明请求里带着
  `web_search` 工具，却回答「我无法获取实时天气」。现在按**传输协议**追加一段覆盖提示：
  - 托管工具（GLM/星火）：「必须调用 web_search 检索后再回答，不要回答无法访问实时数据」；
  - DeepSeek：保持服务端自动搜索的措辞（禁止输出工具调用语法），但补一句能力已开启；
  - 请求体开关（千问/混元/文心）与 Responses（MiniMax）：搜索由服务端执行，不要否认该能力。
  提示追加在系统消息**末尾**，兼容「系统提示作为消息存在」的会话，不再依赖
  `ProviderConfig.systemPrompt` 是否非空。

### 测试

- 新增 `WebSearchPromptNoticeTest`（5 例）：各传输的提示内容、追加位置、缺失系统消息时插入。
- `HostedSearchToolsTest` 断言 GLM 工具包含 `search_engine`。

---

## [0.7.0] — 2026-11-18

收敛内置生态：只保留 DeepSeek 与四家精选国产预设，其余厂商改为自定义端点（兼容模式）。

### 变更

- **内置预设砍到 4 家**：通义千问、智谱 GLM、豆包、腾讯混元；连同内置 DeepSeek 与「本地模型」
  Ollama，构成全部开箱可用条目。Kimi、MiniMax、文心一言、讯飞星火、阶跃星辰、硅基流动从预设表移除。
- **移除的厂商改走自定义端点**：名称 + Base URL + API Key，走兼容模式（只发标准 OpenAI 字段
  `reasoning_effort` / `web_search_options`），不再为每家维护一套私有方言。
- **历史记录不受影响**：早先由预设创建的提供商保留其持久化的 `VendorFlavor`，思考字段与联网方式
  维持原样；它们只是从「内置」挪到「自定义供应商」分组显示。图标映射（`providerIcon`）仍认得这些名字。
- **不再发送空 `tools` 数组**：没有工具时省略该字段，避免严格网关因 `"tools": []` 报错。

### 说明

- 预设表缩小直接降低了验证面：剩下四家的联网与思考字段都有官方文档与实测覆盖；
  兼容模式只依赖 OpenAI 公开字段，不会再出现「某家私有字段写错就整条请求 400」的情况。
- MiniMax 的 Responses 联网适配保留在代码中：历史 MiniMax 记录仍会在开启联网时走 `/v1/responses`；
  新添加的 MiniMax 自定义端点为兼容模式，不带该能力。

---

## [0.6.3] — 2026-11-18

修复 GLM 联网 1214 报错与 GLM-5.3 思考无法关闭；MiniMax 联网改走官方 Responses API；
联网路由从「按模型名判断」改为「按端点声明的传输协议」。

### 修复

- **GLM 联网 1214 `Tools[0].web_search 不能为空`**：`tools` 里的配置被写成了 `type` 的同级字段
  （`{"type":"web_search","enable":true}`），而智谱要求嵌套在 `web_search` 对象里。已改为
  `{"type":"web_search","web_search":{"enable":true,"search_result":true}}`；`search_result`
  是回答返回 `[来源:ref_n]` 与 `web_search[]` 来源明细的前提。
- **星火联网同源问题**：星火也要求 `web_search` 嵌套对象，之前同样把 `enable` 放在了顶层，一并修正
  （`show_ref_label` 移入对象内）。
- **GLM-5.3 / 5.3-Flash 关不掉思考**：官方文档明确这两个模型强制思考，`thinking.type=disabled`
  会被拒绝。能力表改为 `canDisableThinking=false`，请求按官方建议改为
  `thinking:{type:"enabled"}` + `reasoning_effort:"low"`（降低强度而非关闭），UI 不再谎报可关。

### 新增

- **MiniMax 联网（Responses 协议）**：开启联网时该次生成改路由到 `/v1/responses`，
  请求体为 `input` + `tools:[{"type":"web_search"}]`；文本仍按 `response.output_text.delta`
  流式追加，来源走既有的 `url_citation` 注解解析，连接/HTTP 错误沿用原重试与报错链路。
  关闭联网自动回到 `/v1/chat/completions`，聊天路径零改动。提供商详情页标注
  「联网搜索由 MiniMax 官方 Responses API 提供」。
- **搜索传输协议 `WebSearchTransport`**：`CHAT_TOOLS` / `CHAT_BODY` / `RESPONSES_API` /
  `CLIENT_SIDE` / `NONE`，按厂商声明一次，可用性判断与请求路由都读它，不再散落
  `model.contains(...)` 判断。`ANTHROPIC_MESSAGES` 与 Kimi 的客户端搜索流程只登记协议、
  尚未实现适配器。

### 重构

- 托管搜索工具声明收进 `api/HostedSearchTools.kt`，可用 JSON 断言直接回归（新增 5 个测试）。
- Responses 请求体收进 `api/openai/ResponsesBodyBuilder.kt`，`BaseOpenAiProvider` 回到 800 行以内；
  Responses 路径的思考强度也按厂商枚举收敛（此前 `minimal` 会直达只接受 low..max 的端点）。

---

## [0.6.2] — 2026-11-18

开屏不再显示应用图标，缩短「logo 停留」的观感与图标动画时间。

### 变更

- **启动闪屏去掉应用图标**：`Theme.JnnaChat.Starting` 的 `windowSplashScreenAnimatedIcon`
  由 `@mipmap/ic_launcher` 改为空白矢量 `splash_blank`，并把
  `windowSplashScreenAnimationDuration` 设为 0。Android 12+ 不再播放图标动画，闪屏只保留背景色，
  交接给首帧时不再有「先看一个 logo」的停顿。桌面图标本身不变。

---

## [0.6.1] — 2026-11-18

按厂商对照表复核请求体与返回字段；配置状态改为「有密钥才算已配置」；首屏视觉与提供商列表返工。

### 修复

- **通义千问联网无来源**：`search_options` 补 `enable_source` / `enable_citation`（文档里角标与
  `search_info` 的前提；DashScope 原生方式生效，兼容模式中继忽略时行为不变）。
- **讯飞星火联网无信源**：`web_search` 工具配置补 `show_ref_label: true`，回答才会带信源标题/地址。
- **Kimi K2.x 思考字段错配**：K2 系列文档用 `thinking.type`，K3 才用 `reasoning_effort`；按模型名分流，
  避免给 K2.6 发它不认的强度字段。
- **非 DeepSeek 厂商的搜索来源不进 UI**：新增 `VendorSearchCitations`，从响应块的
  `search_info` / `search_results` / `web_search` / `references` / `citations` / `sources`
  里提取带 URL 的条目，并入既有引用管道；没有 URL 的条目直接忽略，不臆造引用。
- **`reasoning_details` 未展示**：`reasoning_content` / `reasoning` 都为空时回退读取
  `reasoning_details[].text`（MiniMax 旧代与部分中继的写法）。

### 变更

- **「已配置」必须真的有密钥**：自建端点只填 Base URL 不再算配置（生成入口会以未配置拦截）。
  唯一豁免是本地端点——「本地模型」分组（Ollama 本地）与 loopback 地址（127.0.0.1/localhost/::1/10.0.2.2），
  它们本来就不需要密钥。列表状态同步按此规则显示。
- **首屏黑白化**：`Jnna` 词标的 J 由主题绿改为银色渐变（与启动图标一致），下划线、笔尖光晕改为中性墨色；
  「自带密钥」页的 J 徽标与圆环同样去彩色。词标书写循环 4.2s → 7.2s，标题/副标题打字间隔
  50/30ms → 80/45ms。
- **引导页提供商列表补全**：不再只给 4 家，改为与「设置 → 提供商」一致（DeepSeek + 10 家国产 +
  Ollama 本地 + 已添加的自定义端点）。

---

## [0.6.0] — 2026-11-18

供应商页收编为一份内置清单，重新开放自定义端点与 Ollama（兼容模式），关于页与压缩提示词重写。

### 变更

- **内置提供商合并**：DeepSeek 与 10 家国产预设、Ollama 合并进同一个「内置提供商」分组，
  每家都有独立图标（智谱、豆包、混元、MiniMax、文心、星火、阶跃、硅基流动、Ollama 新增
  24dp 矢量标志）；未知端点改用通用终端图标，不再出现云朵占位。
- **自定义供应商回归（兼容模式）**：设置页新增「自定义供应商」分组与添加对话框，只需名称与
  Base URL。新建记录持久化 `VendorFlavor.GENERIC`，请求层只发送标准 OpenAI 请求体
  （思考→`reasoning_effort`，联网→`web_search_options`），不再按端点域名或模型名推测厂商私有
  字段。详情页标注兼容模式并说明：不保证思考与联网生效，报错时先关掉对应开关再试。
- **Ollama 回归**：以兼容模式接入 `http://127.0.0.1:11434/v1`，不需要 API Key，模型列表以
  `/models` 同步结果为准；不含任何本机推理或原生代码。
- **删除 Responses API 选项**：提供商详情页不再提供该开关（本应用聚焦对话，不承载 Agent 的
  Responses 编排）。数据层的旧记录仍可解码，避免历史配置损坏。
- **压缩提示词中文化**：默认压缩系统提示词与控制消息改写为中文（不再是上游的英文预设），
  规则保持：控制文本不入摘要、助手提议不算用户决定、保留精确引用与凭据脱敏。
- **第三方导入收敛为一条**：ChatGPT 与 Claude 两个入口合并为「从第三方 Chat App 导入」，
  选来源后进入原有解析管线。
- **备份路径去掉旧名**：默认目录 `Download/Agora/Backup` → `Download/JnnaChat/Backup`，
  备份与导出文件名改用 `JnnaChat_` 前缀；已保存的旧路径在下次备份时自动改写，旧文件仍可被
  识别与清理。
- **关于页重写**：改为「缘起 / 定位 / 重构 / 合规与边界 / 声明」五块叙事，移除开发者、
  原作者官网、上游仓库、Issue、贡献与 MIT 历史等遗留条目，许可证全文仍在应用内可读。
- **去标识化清理**：`Theme.Agora` → `Theme.JnnaChat`；删除未引用的 `agora*.png` 旧品牌图。

---

## [0.5.4] — 2026-11-18

国产厂商 API 深度适配：各家的联网开关与思考挡位不再走通用格式。

### 变更

- **厂商风味（VendorFlavor）适配层**：预设创建的提供商持久化厂商风味；请求层按风味投影
  「思考开关 + 联网开关」到各厂商私有字段，风味可从端点域名与模型名自动推断，未知中继保持
  原有通用行为。
- **联网开关按厂商注入**（6 家支持 Chat 内联网）：DeepSeek 声明 `deepseek_web_search` 服务端工具
  （flash 系）；腾讯混元顶层 `web_search_options`；通义千问顶层 `enable_search` + `search_options`；
  智谱 GLM 与讯飞星火在 `tools` 内嵌 `web_search` 配置对象；百度文心顶层 `web_search` 对象。
  豆包/Kimi/MiniMax/阶跃的联网走 Responses 或独立搜索协议，应用内暂不注入并隐藏开关。
- **思考挡位按厂商钳制**：DeepSeek/GLM/Kimi 的 low/high/max、混元 low/medium/high、千问
  xhigh/medium/low、豆包 7 档、星火仅思考开关、MiniMax 5 档（M3.1-Flash 拒绝关闭思考）、
  阶跃 output_config.effort——滑块只提供该厂商文档声明的挡位，标准挡位自动映射到最近合法值。
  千问的 thinking_budget 与 reasoning_effort 互斥按文档处理。
- **预设更新**：混元指向 TokenHub、MiniMax 指向 minimax.cn、星火指向 X2 端点；每家预设内置
  当前文本模型清单（生图/生视频模型不收录），选中预设即种入模型列表，`/models` 同步成功后以
  端点实况为准。

---

## [0.5.3] — 2026-11-18

修复导入闪退，替换默认提示词，修复思考挡位滑块。

### 变更

- **修复数据导入闪退**：导入预览对话框的会话计数文案含 3 个格式化占位符，代码只传 2 个参数
  （`MissingFormatArgumentException: %3$d`，预览阶段本就无法统计消息数），文案改为
  「%1$d conversations · %2$d runs」（12 语言同步）。全项目审计占位符与传参数量未发现其他
  会崩溃的不匹配。
- **默认系统提示词替换**：移除上游遗留的智能体平台提示词（活动记忆、技能目录、Shell/工具政策——
  相关功能本分支已全部砍掉，且原文自称 "Agora"），默认系统提示词改为简洁的中文助手说明；
  默认用户提示词（`<agora_user_message>` 时间戳包装模板）删除，仅保留消息占位符。
  未修改过的旧默认条目会在启动时自动迁移到新默认。
- **修复思考挡位滑块拉回**：`ThinkingParticleSlider` 的手势协程按 `pointerInput` key 记忆，
  松手提交回调把首次组合时冻结的旧旋钮位置按值捕获——每次拖动松手都用旧值「结算」并跳过写入，
  旋钮弹回。改用 `rememberUpdatedState` 读取最新回调。

---

## [0.5.2] — 2026-11-18

按用户反馈回退背景裁剪，改为比例提示。

### 变更

- **回退聊天背景裁剪**：移除选图后的裁剪界面（`ChatBackgroundCropper` 及裁剪管线），恢复
  选图后直接保存的原行为；背景分组下改为显示**比例提示**（建议使用手机竖屏比例约
  9:16～9:22 的照片，比例不符可能排版错乱）。
- 提供商页不再保留任何自定义提供商分组展示（0.5.1 已移除入口，本版清理剩余展示与死字符串），
  预设派生记录仍可在详情页改名/删除/填 Key。

---

## [0.5.1] — 2026-11-18

收敛提供商入口，聊天背景新增裁剪选择。

### 变更

- **移除自定义提供商入口**：onboarding 与设置页不再允许自建任意 OpenAI 兼容端点；可用提供商
  收敛为 DeepSeek 内置 + 10 家国产预设（预设底层仍创建自定义提供商记录，改名/删除/填 Key 的
  管理入口保留）。协议选择器与 Anthropic 缓存等仅服务遗留数据的 UI 一并清理。
- **聊天背景裁剪**：选图后新增裁剪步骤——固定屏幕比例视框内拖动/双指缩放选定范围，
  确认后裁剪保存；聊天页不再对整张原图做不可控的按比例硬裁。

---

## [0.5.0] — 2026-11-17

移除 Ollama 与本机 llama.cpp 推理，应用收敛为纯云端客户端。

### 变更

- **移除本地推理**：删除 `api/ollama/`、`api/local/LocalProvider`、`LocalModelRuntime`、
  `LlamaEngine` / `LlamaChatEngine` JNI 层、`app/src/main/cpp/`、`thirdparty/llama.cpp` 子模块、
  GGUF 导入与 `mmproj` 视觉投影、`EmbeddingModelType.LOCAL` 及相关设置页、引导页与 12 语言文案。
  所有模型输出统一经云端服务方处理与审核监管。
- **构建简化**：不再依赖 NDK/CMake，APK 不含原生库；`versionName` 0.5.0，`versionCode` 14。
- 保留 o200k 分词表与 bpe 包（云端上下文估算仍依赖）；`PROVIDER_LOCAL` / `PROVIDER_OLLAMA`
  常量保留为历史会话 modelId 的遗留标识，不再注册为可用提供商。

---

## [0.4.0] — 2026-11-17

应用标识、启动路径与界面的一次整体重做。

### 变更

- **应用标识**：`applicationId` 与命名空间由 `com.newoether.agora` 改为 `uk.jnna.chat`；
  Kotlin 包路径、JNI 符号（`Java_uk_jnna_chat_*`）、cpp 中的类描述符、ProGuard 规则同步迁移。
  `versionName` 0.4.0，`versionCode` 13。
- **说明文档重构**：README 重写为中文主文档并新增英文版；新增本变更记录与新的架构说明；
  NOTICE 按 GPL-3.0 §5(a) 逐项重列修改；PRIVACY 重写为当前实际行为；删除上游 MkDocs 手册、
  MkDocs 部署工作流、评分/崩溃后端 `server/`、F-Droid 元数据 `fastlane/` 与旧截图资产。

### 新增

- 关于页「致谢与来源」区块：原作者、原仓库、GPL-3.0 全文入口、修改说明。
- 侧边栏按日期分组：今日 / 昨日 / 近七天 / 近一月 / 更早（按日历天计算）。
- 设置页与每第 4 条模型回复的 AI 生成提示（后者在回答结束后随操作行淡入）。
- 引导页首屏与「自带密钥」页改为 Compose 绘制动画，不再依赖内置 MP4。
- 国产模型预设 10 家；选中即写入 baseUrl 与思考方言。
- 自定义聊天背景、可选消息气泡、粒子式思考档位滑块、120Hz 刷新率请求。

### 修复

- **冷启动**：数据库门不再排在诊断初始化之后；诊断回放与分词表解析延后到门就绪 1.2s 后的低优先级线程；
  原生库改为首次使用时才 `dlopen`；`attachBaseContext` 不再 `runBlocking` 读 DataStore；
  首帧不再触发整屏 `AnimatedContent` 过渡。
- **输入法抖动**：取消启动自动聚焦；通知权限只询问一次；IME 与导航栏 inset 合并为一次；
  IME inset 量化，键盘动画期间重组次数大幅下降。
- **思考档位滑块**：相位改由帧时钟累加，拖动不再重启粒子动画；控制值只播种一次，
  连续拖动均可保存；手势被取消时也会提交；回写门增加 900ms 放弃阈值，不再永久卡死。
- **联网搜索**：模型把工具调用写成正文（DSML）时，请求重放与界面渲染都会剥离，
  并在声明服务端工具时追加说明，避免模型继续输出伪调用。
- 思考档位粒子起点右移，不再压在轨道左圆角上。

### 移除

- 输入框的「展开全部」模式及其状态机；输入框高度改为窗口 1/3 上限，超出后内部滚动。
- 上游的评分表单、更新检查、崩溃上传与相关网络调用。

---

## [0.3.1] — 2026-11

品牌、合规与国产模型适配的一轮集中调整。

### 新增

- `DeepSeekProvider`：内置端点、`deepseek_web_search` 服务端联网搜索、引用事件渲染。
- 国产模型预设与思考方言解析（`thinking_object` / `enable_thinking` / `reasoning_effort` / `none`）。
- 新的应用图标（含自适应图标与圆形图标）、应用内说明弹窗。

### 变更

- 内置提供商收敛为 **DeepSeek / Ollama / 本机模型**；OpenAI、Anthropic、Gemini、Groq、OpenRouter
  等改为「自定义提供商」范围。
- 全局文案 `Agora` → `Jnna`；致谢区保留原作者名称。
- 关于页去掉检查更新，新增「致谢与来源」与 GPL-3.0 全文入口。

### 移除

- 评价入口、更新检查、`newoether.space/crash` 上报、对外部服务器的链接。
- 自定义提供商里不可用的 Anthropic / Google 协议选项（适配器不存在，选择后静默失败）。

---

## [0.1.0 – 0.3.0] — 2026-11

从上游 Agora 剥离为纯聊天客户端的最初几个版本。

### 移除

- 智能体工具层、MCP、自动化（Tasks/Loops/cron）、记忆与语义检索、远程会话与 Conch 加密传输、
  内嵌 WebUI、网络代理设置页、PRoot 沙箱。
- 除 DeepSeek 外的云提供商内置适配器；保留 `CustomOpenAiProvider` 以支持任意 OpenAI 兼容端点。
- 数据库迁移 `MIGRATION_36_37` 清空语义索引与自动化表；相应表结构保留以维持迁移链。

### 变更

- 请求不再携带客户端工具声明，本地模型不会因 chat template 不支持工具调用而首发失败。
- 应用更名为 Jnna，使用独立 `applicationId` 与签名密钥，可与上游并存安装。
