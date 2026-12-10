# 隐私说明

**适用版本：Jnna 1.5（`uk.jnna.chat`）**
**最后更新：2026-12-09**

Jnna 是一个 BYOK（自带密钥）客户端。本项目**不设云端中转**、不运营账号系统或分析后端：
你的 API Key 与对话数据仅保存在本地设备，并直接发送至你选择的模型厂商；应用不会把你的对话发送给本项目，也没有任何自动上报通道。

---

## 1. 数据存在哪里

以下数据全部保存在应用私有目录（Room 数据库、DataStore、文件目录）内，卸载或清除应用数据即删除：

- 会话、消息树、分支选择、生成记录与队列、归档标记
- 附件（图片、文件、相机拍摄）及其缩略图；模型生成的图片同样落在消息的图片列
- 系统提示词、自定义提供商配置、模型参数
- 设置项、界面偏好、聊天背景图、自定义字体
- 长期记忆（可选，默认关闭）：对话记忆、全局事件与用户画像
- 群聊（BETA）：成员配置、群头像、群事实卡与群记忆
- 网络与代理：本地代理设置、隧道节点配置、自定义分流规则、启用中节点与视频生成额度计数
  （均为独立 DataStore，仅存本机）

**例外**：你在全屏看图器里主动点「下载」保存的图片/视频写入**公共相册目录**
（`Pictures/Jnna` / `Movies/Jnna`），不属于应用私有目录，卸载应用不会删除它们。

**API Key 与密钥类设置**使用 AES-256-GCM 信封加密，密钥由 Android Keystore 持有。若设备不支持或加解密失败，
应用会退回明文保存以保证功能可用——此时数据保护依赖设备自身的存储加密与锁屏，请自行评估。

## 2. 什么会离开设备

只有你主动使用的功能才会产生网络请求，且目的地由你配置：

| 场景 | 目的地 | 内容 |
|---|---|---|
| 发送消息 | 你选择的云提供商（内置预设厂商），或你自己添加的端点（OpenAI 兼容 / Google 原生 / Anthropic 原生）、Ollama 服务（本机回环地址；局域网明文 HTTP 被系统拒绝，需 https 或 `adb reverse`） | 对话上下文、附件、系统提示词、模型参数；开启长期记忆时，注入的记忆内容随系统提示一并发送 |
| 开启联网搜索 | 同上（支持服务端搜索的厂商），搜索由**服务端**执行 | 由模型生成的搜索词；返回结果与引用一并回到对话 |
| 生图（弹窗确认后） | 生图模型所属的提供商（与聊天同一套提供商配置） | 模型写的提示词与尺寸参数；忽略或点外面不发起请求 |
| 生视频（每次先确认，受每日额度限制） | 视频模型所属的提供商（OpenAI / xAI / Google Veo） | 提示词与时长参数；完成后应用自动下载结果视频落盘；超时续查只携带厂商作业号，绝不重复提交 |
| 语音转写 | 你配置的转写端点 | 你选择的音频 |
| 标题生成 | 你配置的提供商 | 首条消息内容 |

本项目不运营任何中转：请求直接发往你配置的目的地（若你启用隧道节点，则经该节点转发，见 §3），
项目侧不记录、不缓存这些请求。第三方端点各自的隐私政策与数据保留策略由其运营方决定。
若你把 Base URL 指向自建服务或 Ollama，这些请求只在你与该地址之间传输；本机 Ollama 的数据仍会离开应用进程，
是否落盘、保留多久由该服务的配置决定。

**本应用不包含**：崩溃上报、使用统计、评分提交、启动时检查更新、广告 SDK、任何形式的遥测。
上游版本中的 `newoether.space/api/rating` 与 `/crash` 调用已全部移除。

## 3. 网络代理与隧道

设置 → 网络与代理提供本地代理与内嵌隧道引擎（1.5 起）。可确认的事实边界：

- **配置仅存本机**：代理设置、隧道节点、分流规则都在应用私有 DataStore 里，不上传、不同步。
- **只转发本应用自己的请求**：引擎在应用内运行，只监听本机回环（127.0.0.1）的 SOCKS 端口；
  **不使用 VpnService / TUN，不申请 VPN 权限，不接管整机或其他应用流量**。
- **节点由你自行提供、自行管理**：Jnna 不提供、不运营、不推荐任何代理或隧道服务。
  启用节点后，§2 所列请求经该节点转发；请确保你的使用方式符合所在地区的法律法规。
  节点运营方能看到什么，取决于节点协议与目的地加密——HTTPS 请求的内容仍是端到端加密的。
- **失败即直连**：引擎启动失败或节点不可用时，应用联网立即回到原状；冷启动不会自动连接
  上次节点，只在设置页提示由你确认恢复。
- **无后台保活**：隧道与应用进程同生共死，系统杀进程即断，不会留下「代理还挂着但隧道没了」
  的中间态。引擎本身不含任何遥测。
- 回环与私网段强制直连（本机 Ollama 不会被绕进代理或隧道）；内置主流供应商端点直连规则
  可关不可删。

## 4. 诊断信息

「设置 → 开发者 → 诊断捕获」会在**本机**记录最近若干条协议事件（请求元数据、流式事件、错误），
用于排查联网或解析问题。这些记录：

- 只写入应用私有目录，不会自动上传；
- API Key 等敏感字段在写入前被脱敏；
- 只有你在该页面手动导出/分享时才会离开设备。

关闭开发者模式或清除该页面数据即可删除。

## 5. 备份与导出

`.jnna` 归档是一个 ZIP（兼容读取旧的 `.agora`），含会话、设置与**全部记忆层**。若你在导出时勾选「包含密钥」，
这些值在归档内是**明文**；请像对待密码一样保管导出的文件。
自动备份写入你选择的目录（通常是应用外部文件目录），保留份数由设置决定。

导入 ChatGPT / Claude 的对话记录只读取你选择的文件，不联网校验。

## 6. 权限

| 权限 | 用途 |
|---|---|
| `INTERNET` | 访问你配置的模型端点 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` | 生成过程中保持前台服务，避免被系统回收 |
| `POST_NOTIFICATIONS` | 生成完成与进行中的通知（仅询问一次） |
| `VIBRATE` / `WAKE_LOCK` | 完成提醒、长生成期间保持唤醒 |
| `CAMERA` | 仅在你在输入框选择拍照时使用 |
| `WRITE_EXTERNAL_STORAGE`（≤ Android 9） | 导出归档到公共目录、保存图片/视频到相册 |

应用不申请通讯录、定位、通话状态、后台读取剪贴板等权限；隧道引擎**不新增任何权限**
（不申请 `BIND_VPN_SERVICE`，也不新增前台服务类型）。

## 7. 儿童与变更

本应用不面向 13 岁以下儿童。本说明随版本更新，重大变更会写入 [CHANGELOG.md](CHANGELOG.md)。

## 8. 联系

问题请开在本仓库的 Issue；本项目不提供邮件或表单收集通道。

---

## English summary

Jnna is a BYOK client. The maintainers run no relay, no accounts and no analytics backend.
Conversations, attachments, prompts, settings, models, long-term memory (optional, off by default)
and backups stay in app-private storage; API keys use AES-256-GCM with an Android Keystore-held key
(plaintext fallback if the keystore fails). Data leaves the device only through features you invoke,
and only to the endpoints you configure: the selected model provider, the transcription endpoint and
the title-generation provider. When long-term memory is enabled, injected memory content travels with
the system prompt to that provider. Web search is executed server-side by the supporting vendor.
Image generation requests go to the provider owning the configured image model, and only after you
confirm the prompt in a dialog; dismissing it sends nothing. Video generation likewise asks for
confirmation every time, is capped by a separate daily quota, and resumes an unfinished vendor job
exactly once without resubmitting. Media you explicitly save from the
fullscreen viewer is written to the public gallery folders `Pictures/Jnna` / `Movies/Jnna` and
survives uninstall.
The optional network features (local proxy and the embedded tunnel engine) only affect this app's
own requests: proxy settings, tunnel nodes and routing rules stay in app-private DataStores; the
engine listens on a loopback SOCKS port, uses no VpnService / TUN, requests no VPN permission and
never carries other apps' traffic. Nodes are supplied and managed by you — Jnna does not provide,
operate or recommend any proxy or tunnel service. Any engine failure falls back to direct
connection, cold start never reconnects silently, and the tunnel dies with the process (no
background keep-alive). The engine contains no telemetry.
There is no crash reporting, telemetry, rating submission, update check or ad SDK. Local diagnostics
are stored on device, redacted, and leave only if you export them. `.jnna` archives (reading old
`.agora` too) contain all memory layers and may contain plaintext keys if you opt in. Permissions:
internet, foreground service, notifications, vibrate, wake lock, camera, and legacy external storage
for exports on Android 9 and below.
