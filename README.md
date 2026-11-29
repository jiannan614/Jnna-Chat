# Jnna

**一个只接云端大模型的 BYOK 安卓聊天客户端，衍生自 [newo-ether/Agora](https://github.com/newo-ether/Agora)。**

- 包名 `uk.jnna.chat` · 版本 1.1.0 · Android 8.0+（API 26）· 目标 API 36
- 许可证 **GNU GPL-3.0**（[LICENSE](LICENSE)）· 修改声明见 [NOTICE.md](NOTICE.md)

> 本项目是 Agora 的独立衍生作品，**不是** Agora 官方版本，与上游项目及其作者无隶属关系，也未获其背书。上游名称、图标与截图不随代码许可证授权；本应用使用自有名称、图标、包名与签名密钥，可与上游版本并存安装。

---

## 这是什么

上游 Agora 是一个 BYOK **智能体平台**：MCP、工具调用、定时任务、语义检索、内嵌 WebUI、远程设备控制、PRoot 沙箱。本分支把这一整套全部剥离，只保留并重做了一件事：

> **一个私有、云端优先的聊天客户端。** 不设云端中转：所有对话都走你自己的云端 API Key，直连你选择的模型厂商，输出内容由云服务方审核监管；对话、附件、密钥只存在这台设备上。

与上游相比的主要差异（完整清单见 [NOTICE.md](NOTICE.md)）：

| | 上游 Agora | Jnna |
|---|---|---|
| 定位 | 智能体平台 | 纯聊天客户端 |
| 工具层 | 工具调用、MCP、多轮工具循环 | 无。请求不带任何客户端工具声明 |
| 云提供商 | 8 家内置 | 内置列表：DeepSeek + 3 家精选国产预设（千问/豆包/混元）+ Ollama；其余厂商用自定义端点接入（兼容模式） |
| 国产模型 | 无专门适配 | 3 家精选预设深度适配：思考挡位与联网开关按各厂商私有字段注入；其余走兼容模式 |
| 本地推理 | — | 无。不含 llama.cpp / JNI / GGUF；0.6.0 起 Ollama 仅以 OpenAI 兼容端点接入（兼容模式），模型输出仍经模型服务方监管 |
| 联网搜索 | 自建搜索服务商 + 抓取工具 | DeepSeek 服务端 `deepseek_web_search`（附带引用） |
| 自动化 / 记忆 / 沙箱 / WebUI / 远程 | 有 | 全部移除 |
| 包名 | `com.newoether.agora` | `uk.jnna.chat` |

因为从不声明客户端工具（仅 DeepSeek/GLM/星火等服务端联网工具除外），模型把客户端工具语法写进正文的路径在显示层与请求层都会被剥离（见 `api/ServerToolMarkup.kt`）。

---

## 功能

**对话**

- 树状消息模型：编辑、重生成、分支、分支切换，任意节点都能长出新的对话路径
- 流式 Markdown + LaTeX 渲染，代码块高亮与复制
- Compact：超长对话压缩成摘要胶囊，保留上下文但不占满窗口
- 消息操作：复制、重新生成、分支、分享；每 4 条模型回复附带一次「由AI生成 注意甄别」提示
- 会话按今日 / 昨日 / 近七天 / 近一月 / 更早分组，可置顶
- 长期记忆（可选）：每个会话一份独立记忆，模型在对话中自行记下关于你的事实并在后续轮次使用；
  设置 → 记忆与数据 → 记忆 里可按会话查看与删除。记忆通过正文输出协议实现，**请求不携带任何客户端工具声明**

**输入区与「+」抽屉**

- 底部控制行从左到右是：模型、思考、联网、上下文环，最右是「+」与发送；思考、联网、上下文环紧贴模型，
  联网仅在模型支持时可用。上下文环显示占用比例，点击打开抽屉查看精确 token 看板。
- 「+」打开一个全宽半透明磨砂抽屉：第一页是上下文用量与相机 / 照片 / 视频 / 文件四格，第二页是
  上下文压缩、高级，以及按可用性出现的服务层级、代码执行、Shell、低上下文模式；可左右滑动或点页码切换。
- 打开抽屉会收起键盘并清焦点，抽屉高度固定；再点「+」、点抽屉外、按系统返回、点顶部把手或点输入框都能关闭。
  键盘弹出时消息列表自动收缩，旧消息不会被盖住。

**模型接入**

- **DeepSeek**（内置）：含 `deepseek_web_search` 服务端联网搜索与引用来源
- **内置提供商一份清单**：DeepSeek、通义千问、豆包、腾讯混元、Ollama，每家一个图标；其余厂商（智谱 GLM、Kimi、MiniMax、文心、星火、阶跃、硅基流动等）用自定义端点接入
- **3 家国产预设**（深度适配）：千问、豆包、腾讯混元的思考挡位与联网开关按厂商私有字段注入（Chat 内联网：DeepSeek/混元/千问；豆包的联网需 Responses，应用内暂不提供）
- **自定义供应商（兼容模式）**：填名称、Base URL 与 API Key 即可接入任意 OpenAI 兼容端点（只填 URL 会显示未配置）；只发送标准 OpenAI 请求体（思考→`reasoning_effort`，联网→`web_search_options`），不推测厂商私有字段，因此不保证思考/联网生效——报错时先关掉对应开关再试
- **Ollama（兼容模式）**：默认 `http://127.0.0.1:11434/v1`，无需 API Key，模型以 `/models` 同步结果为准
- 思考挡位（关 / 低 / 中 / 高 / 极高）按厂商文档的挡位枚举钳制与映射，请求时生成各厂商认的字段（`thinking.type`、`enable_thinking`、`reasoning_effort`、`output_config.effort` 等）

**数据**

- 附件：图片、文件、相机；图片可被视觉模型读取
- `.jnna` 归档导入导出（含设置、记忆与可选密钥；仍可读取旧的 `.agora` 归档），兼容上游格式
- 从第三方 Chat App（ChatGPT、Claude）导出的 .zip 导入对话
- 自动备份（可选周期与保留份数）
- API Key 走 Android Keystore 的 AES-256-GCM 信封加密
- 系统提示词、标题自动生成、语音转写（OpenAI 兼容 `/audio/transcriptions` 端点）

**外观**

- 亚克力玻璃质感：输入框、侧边栏、设置页、消息气泡共用一套 `glassSurface`
- 可选动态色彩背景：主色光晕在设置页与聊天页底层缓慢漂移，与配色联动（默认关）
- 可选液态玻璃：静态的 46–78% 着色、壁纸切片折射与镜面边缘高光，全局作用于所有玻璃面板
  （默认关，需开启亚克力玻璃）；对话框、底部弹层、菜单与设置卡片统一半透明磨砂，页面背景保持原有透明
- 自定义聊天背景（相册选图 + 压暗可调）；选图入口会提示建议使用手机竖屏比例的照片，避免背景裁切错乱
- 可选消息气泡、自定义字体、深色/浅色/跟随系统
- 思考档位粒子滑块：雪粒随档位加速，帧时钟驱动，只重绘不重组
- 120Hz：启动时请求设备同分辨率下的最高刷新率
- 12 种界面语言（含简繁中文）

---

## 构建

需要 **JDK 21+** 与 Android SDK 36。无子模块、无 NDK/CMake 依赖（0.5.0 起不含任何原生代码）。

```bash
git clone https://github.com/jiannan614/Jnna-Chat.git
cd Jnna-Chat
export JAVA_HOME=/path/to/jdk21        # Android Studio 自带 JBR 也可以
./gradlew :app:assembleFdroidRelease
```

产物：`app/release/jnna.apk`。`copyFdroidApk` 会把 `app/build/outputs/apk/fdroid/release/` 下的 APK 复制并改名为 `jnna.apk`，版本号写在 APK 内部，不写进文件名。

签名：若 `local.properties` 里提供 `storeFile` / `storePassword` / `keyAlias` / `keyPassword` 则用该密钥签名；缺省时**回退 debug 签名并打印警告**。debug 签名的包只适合自己安装：换机器就换签名，老用户无法覆盖升级，因此不要对外发布。CI 用的仓库密钥变量为 `KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`。

本仓库**只放源码，不提交 APK**；发布产物在官网下载页与 Releases 中提供，并附 SHA-256。

**Windows 构建注意**

- 偶发 Gradle daemon 卡死可先杀掉 `java.exe` 重跑；不需要任何 NDK 相关环境。

源代码单文件硬上限 800 行，由 `verifyKotlinFileSize` 在构建时校验；超限需按职责拆分，不允许压缩语句规避。

---

## 项目结构

```
app/src/main/java/uk/jnna/chat/
├── api/           提供商适配（openai/）、HTTP、流式解析
├── data/          Room 数据库、设置、导入导出、备份、默认提示词、国产预设
├── viewmodel/     会话运行时：命令邮箱、生成管线、上下文装配、Compact、分支
├── ui/            chat/（列表、输入框、侧边栏）、settings/、onboarding/、theme/、common/
├── diagnostics/   本地诊断事件缓冲（开发者模式）
└── service/       前台生成服务、自动备份 Worker
```

详细架构见 [ARCHITECTURE.md](ARCHITECTURE.md)，版本变更见 [CHANGELOG.md](CHANGELOG.md)。

---

## 已知限制

- **联网搜索**：DeepSeek 仅 flash 系模型；混元（TokenHub 需先在控制台开通联网插件）、千问按各自私有开关注入。MiniMax 开启联网时自动切到官方 Responses API（`tools:[{"type":"web_search"}]`），关闭即回 Chat Completions。豆包/Kimi/阶跃的联网走 Responses API 或独立搜索协议，应用内暂不支持。
- 不提供客户端工具调用。模型若把工具语法当正文输出，显示层与请求层都会剥离（见 `api/ServerToolMarkup.kt`）。
- **明文 HTTP 只在回环地址放行**：`localhost` / `127.0.0.1` / `10.0.2.2`（Ollama 与本机开发用）。自定义供应商若填的是局域网 `http://192.168.x.x`，会被系统拒绝——请改用 `https`，或通过 `adb reverse` 把它映射到本机端口。
- 不含任何本地推理：所有模型输出都经云端服务方处理与审核监管，应用离线时无法对话。
- 数据库版本 37，沿用上游 Room schema；`tasks` / `loops` / `embeddings` 表结构保留但不再写入。

---

## 许可证与致谢

本项目以 **GNU General Public License v3.0** 发布，全文见 [LICENSE](LICENSE)。

- 上游：**Agora**，作者 newo-ether，<https://github.com/newo-ether/Agora>。上游自 v2.2.0 起重授权为 GPL-3.0，本分支沿用同一许可证。
- 本分支对源码的修改、删除与行为变化，按 GPL-3.0 §5(a) 逐项列在 [NOTICE.md](NOTICE.md)。
- 上游版权声明与许可证全文完整保留；本仓库即对应的完整源代码。
- AndroidX、Compose、Room、OkHttp 等依赖各自保留其 Apache-2.0 / MIT 许可，全文见应用内「关于 → 开源许可」。

如果你再分发本应用或其修改版，请同样保留上述声明、注明修改，并以 GPL-3.0 提供完整源码。

```
Copyright (C) 2026 Jn
SPDX-License-Identifier: GPL-3.0-only
```
