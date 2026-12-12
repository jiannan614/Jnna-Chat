# 变更记录

本文件记录 Jnna 的版本变更。格式参考 Keep a Changelog，版本号遵循语义化版本的简化形式
（`主.次.修订`，不带字母后缀）。

上游 Agora 的历史变更不在此列，请查阅上游仓库。

---

## [1.6.0] — 2026-12-12

> 网络与分流收口批次。主线是两件事：把「隧道通了，但请求到底按哪条路走」查到底并留下证据；
> 把用户读到的报错从状态码换成一句人话加下一步。
> **已出包**：`jnna.apk`，versionCode 51 / versionName 1.6.0，59,944,529 字节，
> SHA-256 `8E37CB3F88707EDDBCF9D523AFBFAFE6DB7C094F7B16EC38C6E88BFA55E1D8E6`；
> 与 1.5 同签名（证书 SHA-256 `2b9a100c7f6c80d8fc62c9791cb1bace822c1b5c8d331ffc1593e010a5763f52`），
> 可直接覆盖安装。同版本前两包 vc50（59,942,081 字节 / `633E2EB8…A23B`）与 vc49
> （59,937,297 字节 / `F816851F…7360`）由 vc51 取代，不再分发。
> **真机（2026-12-12，vc51）**：隧道在真机上跑通，Google 走隧道出口拿到正常回包；默认网卡监测恢复、REALITY 握手通过，Android 17 上首次拨号崩溃已修。
> 单测全量 2742 条 / 5 条失败（与历史基线完全一致，零新增）。

### 修复

- **分流键与真实供应商对齐**（真机报「选了隧道，请求仍是直连」的根因）：
  连接方式列表原先按**预设**逐行列出，存的是预设名派生的键；而由预设创建出来的供应商
  实际以自己那份实例身份发请求，两边键不同 —— 选中的出口写在没人读的位置，
  请求照旧直连，界面上却显示已选中。现在列表逐行就是**正在运行的供应商**，
  点击写入的键与请求读取的键是同一个；旧版本已存下的选择会迁到该实例的键上，
  升级后不需要重选。未登记供应商名的请求在诊断里明确标注「未登记」，不再假装读到了选择。
- **诊断新增路由判定段**：每次请求记录「供应商名 · 分流键 · 该键下存的出口 · 实际出口」四个值，
  对不上时一眼可见卡在哪；另点名没有任何供应商指向的孤儿键，以及存储出口与实际出口不一致的条数。
- **分流判定层**（三处根因一并修掉，不是改表象）：
  1. 被设为「直连」的供应商在隧道开启时仍走隧道 —— 隧道端点占用的是全局代理槽，
     直连客户端因此继承了它；
  2. 网络页填的本地代理参数从未喂给判定层，分流页另有一份数据，两页互不可见；
  3. 本地代理的参数曾同时存在两处（设置项与分流存储），谁生效取决于走了哪条路径。
  现在三个出口由同一份数据决定；每条供应商请求在诊断里留下实际出口与供应商名，可复制导出。
- **引擎**：自建 libbox 升到 1.14.x；补齐 15 个 `PlatformInterface` 方法（出站路径上该返回空对象的不抛异常）；
  排查并修掉 Android 17 首次拨号（自检/刷新）即退的崩溃。
- **诊断脱敏**：state 行不再带出节点地址与 UUID；新增解析断言与脱敏用例。

### 变更

- **供应商名只写模型名**：预设行原先写作 `Gemini (Google)` / `Claude (Anthropic)` / `Grok (xAI)` / `OpenAI GPT`，厂商名已由图标与分组表达，行文改为 `Gemini` / `Claude` / `Grok` / `GPT`。显示名同时是供应商记录的存储键，所以启动时会把这四个旧名原地改成新名（连同 Base URL、端点解析、模型列表与 API Key 一起搬，稳定 id 不变，旧名记入 legacy），旧备份导入时同样映射到新名；手动改名撞名判断会放行正在退役的旧名。
- **设置页展开动画统一**：网络与代理页原先混用「硬切换（说明、代理认证）」与 `AnimatedVisibility` 默认展开+淡入（隧道节点），现统一走 `SettingsFade`——与供应商、模型页一致：纯淡入淡出，弱动效下不位移高度。
- **错误文案按类映射**：401/403 检查 key，402 充值，429 分开「额度用尽」与「一时限流」，
  404 刷新模型列表，400 关掉思考或联网再试，5xx 稍后重试，超时与连不上区分直连/隧道出口。
  原始状态码与供应商名只出现在「复制诊断信息」里，且不含 key。12 语种同步，zh/zh-TW 真译。
- **网络与代理页**：本地代理主机与端口改为可编辑（快捷项只负责填入，任意端口可填并持久）；
  启动时自动开启（失败明示，不静默）；免代理区三行开关；页底按供应商三选一
  （直连 / 走隧道 / 走本地代理），分流页不再重复填参数。
- **默认出口回到直连**：删除「跟随默认出口」这一层。每家供应商独立三选一，**未设置即直连**，
  隧道或本地代理的开关不再改变任何一家供应商的路由；选了某个出口但出口没准备好时，
  请求直接报错并说明原因，不会偷偷改成直连。本机与局域网端点始终直连。
- **一页到底**：本地代理参数、内置隧道、供应商连接方式合并为「网络与代理」一页的三个分区，
  上下滚动即可完成全部设置；免代理开关回到本地代理分区之内，原先独立的供应商分流页已删除。
- **分段选择**：三项占满卡片宽度三等分、单行不折行（标签就是「直连 / 隧道 / 本地代理」）；
  卡片高度收紧；点击立即保存并在杀进程重开后保持；出口未就绪时在对应卡片上直接写明原因，
  不等发请求才报错。组件与动效沿用其他设置页已有的卡片、分段选择与颜色过渡。
- **应用图标**换新（拉丝金属 N）。
- **界面文案清理**：免代理/直连列表的说明不再出现 `CIDR`、`Bypass` 这类实现术语，
  改成「主机和地址范围」，12 语种同步改写。

### 未实测（保留标注，不做提前宣布）

- **已验（2026-12-12，vc51 真机）**：隧道跑通，Google 走隧道出口回包正常。
  仍未逐项走完的：非快捷端口（如 12345）重进仍在、杀进程重开自动开启、
  同一供应商三次出口与设置一致（后者有单测与诊断文案覆盖，缺真机逐条取证）。
- 「点选隧道 → 杀进程重开仍是隧道 → 请求诊断显示隧道出口」三步真机证据尚未录；
  代码层的持久化链路与键一致性有单测断言，但真机证据仍以录制为准。
- 图片消息的直连拉取（image actions）不经分流，属已知未覆盖入口，未在本次修复。
- 1.6.0 的报错分类文案只有单测覆盖，未在真机上逐条触发验证。
- 一页流程只走通到「填代理参数 → 开隧道 → 一家供应商选隧道并回包成功」；
  两家供应商分别选不同出口的对照尚未在真机上走完。

---

## [1.5] — 2026-12-09

> 内嵌隧道引擎 + 自定义分流批次。本批次**推翻早先「只解析管理、不承载流量」的设计**，
> 改为内嵌社区引擎、由 App 自己承载隧道流量。1.3.1–1.4 为同日内迭代，未单独公开分发；
> 对外发布以 1.5 为准。
> **已出包**：`jnna.apk`，versionCode 39 / versionName 1.5，44,094,217 字节，
> SHA-256 `AD6255077CB6F6C811697E8A18B60585160F5E8FCEA69E48C2F0440EAFEFA743`。
> ⚠️ 出包 ≠ 真机验证：**引擎从未在真机上跑过一次**（启停 / 切换节点 / 隧道是否真正生效 /
> 分流是否命中均未验），仅有 JVM 单测 + 编译通过。体积由 18.0 MB → 44.1 MB（+26.1 MB）。
>
> **后续**：v39 包在真机验证中失败（该次 AAR 构建缺 `with_utls`），2026-12-10 重建 AAR 并重出
> **versionCode 40 / versionName 1.5**（48,501,513 字节，SHA-256
> `FDA153DFD50C48437FA66B3E5C5F4EBAA27AD0ED7852AFDBE5353346DD474BBD`，tag `v1.5-r2`）。
> v40 真机首跑仍然失败，两个根因与修复见下方 2026-12-10 / 2026-12-11 两条修复记录：
> **修复已入库、尚未出包**，versionCode 39 的包请勿再分发。
> 后续：本批 P0 止血（见「修复（2026-12-11，P0 止血）」）已把 **versionCode 提到 41** 并出了包，
> 但 **41 号包同样尚未在真机上验证**——出包 ≠ 已验证。

### 修复（2026-12-10，真机反馈）

- **libbox 补构建 tag**：重建 AAR，改用 `-tags=with_utls,with_grpc`。`with_utls` 是 REALITY 与
  全部 uTLS 指纹的必需项（缺了引擎启动即拒配置）；`with_grpc` 把 lite gRPC 换成完整实现。
  该产物 10,544,982 字节，SHA-256
  `8233FF09092AE206E8FC639DCD496DF6A9D125B72DD9B58B0AEAA93F26BC70A3`，已核验 `libgojni.so`
  不含「uTLS is not included」桩字符串、uTLS / reality / grpc 符号在位。
- **REALITY 节点强制开 uTLS**：分享链接不带 `fp` 时原先不发 `utls` 字段，而 sing-box 要求
  REALITY 必须跑在 uTLS 栈上——补了 tag 也会被同一句话拒。现在 `security == reality` 一律发
  `utls{enabled, fingerprint = fp 或 "chrome"}`，普通 TLS 节点行为不变。
- **Gemini 配额耗尽不再重试**：`429` 且响应体含 `exceeded your current quota` /
  `check your plan and billing` 时判为不可重试、直接透出厂商原文，不再多轮重试白烧配额；
  per-minute 限流仍按原策略重试。

### 修复（2026-12-11，离线复现定位，**已入库未出包**）

> 真机反馈「隧道引擎仍然启动失败」，本次未拿到新报错，改用离线复现定位到两个独立根因。
> 修复与重建后的 AAR 已入库，**versionCode / versionName 未动（40 / 1.5）**：
> 修复要上设备必须重新出包。

- **AAR 缺 `with_clash_api`——v40 包在任何节点下都起不来**：libbox 的 `NewService` 总是把平台
  日志写入器传给 `box.New`，`needClashAPI = … || options.PlatformLogWriter != nil` 因此恒为真，
  **必定**创建 clash-server；缺该 tag 时 `NewService` 直接失败。重建 AAR 改用
  `-tags=with_utls,with_grpc,with_clash_api`，10,543,657 字节，SHA-256
  `03CF8DC3CA43EC75FA34C58D504A51B723AAAC5F4BD1060DE2353BC39136319C`，已核验 `libgojni.so`
  不含「clash api is not included」桩字符串。真机第一次只看到 uTLS 报错，是因为 outbound
  初始化早于 clash-server 创建。
- **端口规则形状错误会让引擎拒绝整份配置**：原实现把单端口写成 `port_range:["8080"]`、区间写成
  `port_range:["8000-9000"]`，而 sing-box 要求 `port_range` 每项必须含 `:`（`from:to`），
  否则 `initialize router: parse rule[N]: port_range: bad port range`，引擎不启动——
  即「用户启用任意一条端口规则，引擎必炸」。改为单端口 → `port:[n]`、区间 →
  `port_range:["a:b"]`，越界 / 乱序 / 三段以上整条丢弃。
- **接口地址防 panic**：丢弃前缀长度非法（IPv4 > 32 / IPv6 > 128）的网卡地址，MTU 负值钳到 0——
  核心用 `netip.MustParsePrefix` 解析，非法前缀是进程级 panic。
- **离线验证手段**：用相同 tag 构建宿主机 `sing-box` 做 `check`，并用与平台层语义相同的
  hostcheck 工具跑 `Setup → NewService → Start → SOCKS 探测 → Close`；修复后 7 份配置 `check`
  全过、经 SOCKS 的域名探测成功。
- 全量单测 **2564 completed / 5 failed**，与基线相同的 5 条历史遗留，零新增。

### 修复（2026-12-11，P0 止血，**已出 41 号包，待真机验证**）

> 真机验证前的止血批次，**versionCode 40 → 41 / versionName 1.5**。
> ⚠️ 修复只有 JVM 单测覆盖，**尚未在真机上验证**；41 号包已出、未发布：
> `jnna.apk` 48,509,161 字节，SHA-256
> `07BE887BCC8704155CFB635823A3A6DF3538A0F81943EE07939CFC5D9464E985`。

- **无密钥不再预置模型**：点一个预设只是创建供应商记录，发生在任何密钥存在之前；原实现无条件把
  厂商预置模型写进可选列表，于是用户看到一份「可选、但选了必定 401」的清单。现在只有已存密钥、
  或本机 / loopback 这类本来就不需要密钥的端点才写；首次 `/models` 同步成功后整份列表被真实结果
  替换，种子不会残留。
- **升级前的存量种子一并清理**：光挡新建不够——旧版本已经写进可选列表的记录会跟着升级带过来。
  启动初始化时清空「需要密钥却没有密钥」的供应商模型列表，并从已启用集合里剔除；Ollama 等免密钥
  本地端点不受影响。
- **内核未编译的传输不再静默降级**：分享链接里的 `type=quic`（以及 httpupgrade / xhttp / kcp）在锁定
  内核中没有实现，原实现丢掉 transport 块按 TCP 拨号——隧道「启动成功」，但每个请求都失败。现在启用
  这类节点直接报「本版本内核不含 X 传输」，节点行同时标红提示；生成器与控制器共用同一份能力清单。
- **「已接入、未实测」口径三处对齐**：GPT / Grok / Gemini / Claude / MiMo 五个预设的提供商行加
  「文档实现 · 未实测」徽标与列表说明；README 中英文与官网文案使用同一句话。不为此新增数据模型
  字段，标注口径随文档走。
- **关于页文案中性化**：厂商预设的旧措辞改为「热门供应商预设」（繁体同），英文
  `domestic-vendor presets` 同步改为 `popular-vendor presets`，修改日期更新到 2026-12-11——十二个
  语种一起改。

### 新增

- **内嵌隧道引擎（sing-box libbox）**：`app/libs/libbox.aar` 由 `sing-box v1.12.9` 源码自建
  （gomobile bind，arm64-v8a，`-s -w` 剥离符号），SHA-256
  `8233FF09092AE206E8FC639DCD496DF6A9D125B72DD9B58B0AEAA93F26BC70A3`；
  构建脚本 `scripts/build-libbox.ps1`、许可证与校验和写入 `NOTICE.md`。
  `tunnel/LibboxTunnelEngine.kt` 只起**本地 SOCKS inbound（127.0.0.1:动态端口）**，
  **不使用 VpnService / TUN / `BIND_VPN_SERVICE`**——只服务本应用自身请求。
- **配置生成 `data/TunnelConfigBuilder.kt`**（纯函数）：节点 + 规则 → sing-box JSON。
  私网段 / loopback 与 `.local` 后缀强制前插 direct（延续既有设计）；`route.final = proxy`；
  端口规则解析失败**整条丢弃**（空 matcher 会被引擎读成「匹配全部」）。golden 单测逐字段断言。
- **自定义分流 `data/TunnelRoutingRule.kt` + `TunnelRuleStore.kt`**：独立 DataStore
  `tunnel_rules`（仍不碰 `SettingsManager`）；`mergeRules` 纯函数，内置规则**可关不可删**；
  内置 12 个主流供应商端点直连规则；用户规则可加 / 删 / 排序 / 开关。
- **生命周期 `tunnel/TunnelEngineController.kt`**：停旧引擎 → `ServerSocket(0)` 探端口 →
  生成配置 → 启引擎 → `HttpClient.setProxy(SOCKS)`；**任何失败都停引擎并把代理槽位还给手动
  代理设置（失败即直连）**。`TunnelSelectionStore` 持久化启用中节点，冷启**只提示恢复、不静默启动**。
- **设置 → 网络与代理 · 引擎状态卡**：未启用 / 启动中 / 运行中（节点名 + 端口）/ 失败原因 +
  「停用」「恢复上次节点」；节点行「启用此节点」单选互斥；新增分流规则子页
  `ui/settings/SettingsTunnelRulesPage.kt`。12 个 values 目录共追加 24 个键。
- **解析器扩展**：`pbk / sid / fp / alpn / host / serviceName / pluginMethod /
  pluginOpts / allowInsecure` 结构化收敛；未知 query 键进 `unparsableFields`（`query:<key>`）
  而非静默丢弃。单测扩至 20 条。

### 变更

- **`ARCHITECTURE.md` 架构声明修订**：由「应用本体不含任何原生代码」改为
  「唯一的原生依赖为可选网络隧道引擎 sing-box libbox（仅源码构建，构建方式入库）」。
- **`NOTICE.md`**：新增 sing-box / libbox 依赖行（GPL-3.0、tag、构建参数、模块校验和、
  AAR SHA-256、仅 arm64-v8a）；英文摘要改为「carries one native library」。
- **`tunnel_external_note` 文案改写**：早先「只解析不承载流量」的措辞作废，
  改为引擎事实描述（`proxy_disclaimer` 合规原文未动）。

### 验证

- 全量单测 **2561 completed / 5 failed**，5 条均为历史遗留基线（`GroupMigrationContractTest`×1、
  `MessageSourceTest`×1、`MemoryOpsCardTest`×1、`DataControlImportStrategySourceContractTest`×2），
  零新增失败；`verifyKotlinFileSize` 通过；12 语言字符串契约测试全绿。
- `aapt2` 核验 versionCode 39 / versionName 1.5；APK 内仅 `lib/arm64-v8a/libgojni.so`，其余 ABI 无原生库。
- **真机项全部未验**：引擎启停、节点切换、隧道实际生效、分流命中、杀进程恢复，仅有 JVM 单测 + 编译通过。

### 已知限制

- **仅 arm64-v8a**：32 位设备上引擎不可用，行为是「失败即直连」，UI 显示本地化提示。
- **无前台 Service**：隧道生命周期与进程一致，系统杀进程即断（不存在代理残留中间态）。
- **无连接级「命中哪条规则」可解释性**：v1.12.9 经典 `BoxService` 无该接口（v1.14+ 的
  CommandServer 才有），升版后可补。
- **规则导入导出（JSON）未做**。
- **F-Droid 可复现构建说明**待补（预编译 AAR 入库，提审材料需附构建记录）。
- **可选编译项的 tag 缺口只有真机能暴露**：JVM 单测永远碰不到 native。缺 `with_utls`、
  缺 `with_clash_api` 都是「构建成功 + 单测全绿」但真机必炸的实例——引擎升级后必须在构建后
  做符号核验（`scripts/build-libbox.ps1` 之外的人工一步）。

---

## [1.4] — 2026-12-09

> 网络代理与隧道 URI 批次，另含视频续查 / 秒数透传 / 额度闸门 / 媒体模型可见性，
> 以及供应商列表统一为一份内置单列表、方言行保留手选并并列展示解析结果。
> **已出包**：`jnna.apk`，versionCode 38 / versionName 1.4，18,013,170 字节，
> SHA-256 `30B080B47C09CE81905B4C82764B2B955481EBB73E4B7758D897D2D5BF959784`。
> ⚠️ 出包 ≠ 真机验证：**代理引擎从未在真机上验证过代理真正生效**（需一个本地代理环境自测）；
> 隧道 URI 格式依据 Xray / v2rayNG 生态标准，**未用真实节点验证**。本批次同样没有任何真实 API 调用。

### 新增

- **本地代理生效路径**：设置里早就存着七个代理键，却从来没有任何代码把它们交给
  `HttpClient`。新增 `di/ProxySettingsSynchronizer.kt`：七个键 → `resolve()` 纯函数 →
  `HttpClient.setProxy`；关闭 / host 为空 / 端口越界一律 `setProxy(null)`（失败关闭）；
  `MANDATORY_BYPASS` 强制 loopback + 三个私网段，**防止本机 Ollama 被绕进代理**；
  `mergeBypass` 按 `,` / 换行 / `;` / 空格切分去重；应用失败只记日志、绝不崩进程。
  `AppContainer.startProcessServices()` 内启动。单测 8 条。
- **隧道 URI 解析**：`data/TunnelUriParser.kt` 支持 VLESS / Shadowsocks（SIP002 与
  legacy 全 base64 两种）/ Trojan。**端口不可用直接判失败**，其余缺字段记入
  `unparsableFields` 并保留 `raw` 原文——不崩、不静默丢弃、原文可复制回外部客户端。
  `parseAll` 跳过空行与注释。单测 13 条（含 JSON 往返）。
- **隧道节点存储**：`data/TunnelNodeStore.kt` 用独立 `preferencesDataStore("tunnel_nodes")`，
  **不碰已顶格 800 行的 `SettingsManager`**；`import` 按 `dedupeKey` 去重并返回真正新增的节点
  （UI 报「新增 N 个，M 行无法解析」而不是假装全部是新的）；`remove` / `clear` / `uriOf`。
  `TunnelNode` / `TunnelType` 补 `@Serializable`。
- **设置页「网络与代理」**：两段式。本地代理段（开关 / 类型 / host / port / 用户名 /
  密码 / bypass 逐项编辑）；隧道段（批量粘贴导入 → 节点卡含协议、地址、SNI、传输层、
  `unparsableFields` 警示 → 复制 URI / 分享 / 删除 / 清空）。入口落在设置第一组。
  12 个 values 目录各追加 29 个键。

### 变更

- **视频超时不判失败 + 续查**：轮询上限 10min → 30min；新增
  `VideoJobState.Unsettled` 与 `VideoJobUnsettled` 事件；卡片把**厂商作业 id** 写进 segment
  `toolCallId`、`toolState = BACKGROUND_RUNNING`、`toolArgs` 存续查 JSON（无新列、无 Room 迁移）。
  `VideoJobResumer` 打开会话时对未完成作业**只轮询一次、绝不提交**。
- **视频秒数透传**：删除 `SUPPORTED_SECONDS` 本地白名单拒绝，改为 1–60 透传，
  厂商 4xx 原文透出；白名单降级为 `SUGGESTED_SECONDS`（仅 UI 快捷档位建议）。
- **视频额度闸门 + 永远先确认**：独立 DataStore 键（不与图片共用计数）；
  一次请求 1 条 / 一次 Run 1 条 / 每日上限默认 20 且可调；确认闸门挂在
  `ConversationComposerSubmissionController.submit()` 内部，返回 false 即完全不提交。
- **媒体模型三分类可见性**：`ModelMediaKind{CHAT,IMAGE,VIDEO}`，未知 id 恒为 CHAT；
  会话选择器与手动压缩只列 CHAT；抽屉新增「生成视频」入口。
- **供应商列表与方言行调整**：供应商统一为「内置供应商」单列表，不按地区分组；
  方言判断行最终保留为可手动选择（完整枚举），存储值永不迁移，解析结果与存储值并列展示，
  兼容模式端点始终可解释。

### 随包说明

- 本批全部功能随本包编译。
- 全量单测 **2518 completed / 5 failed**（5 条为历史遗留基线，与本批次无关）。
- 隧道节点流量当时**经外部客户端转发**，Jnna 自身不承载（1.5 起改为内嵌引擎承载，见 1.5 段）。

---
## [1.3.3] — 2026-12-09

> 供应商扩展批次：生图挂接 + 生视频挂接。
> **已出包**：`jnna.apk`，versionCode 37 / versionName 1.3.3，17,935,174 字节，
> SHA-256 `B7A137E98DC865E889934FAB754F9AE6A8D6B838E33C1C565B561B99C3721F79`。
> ⚠️ 出包 ≠ 真机验证：生图与生视频链路**没有做过任何一次真实 API 调用**（本批次仍无 key），
> 视频三端点本轮未联网复核，依据是 2026-12-09 的官方文档快照。
> 首轮真机若报 4xx，先怀疑 wire 字段名（`VideoWire.kt` 的方言表、xAI 生图的 `aspect_ratio`），不是解析逻辑。

### 新增

- **生图范式分流**（`ModelImageCapability`）：新增 `ImageGenerationParadigm`
  （`STANDALONE_ENDPOINT` 独立端点 / `CHAT_INLINE` 聊天一体）与 `paradigmOf` /
  `isChatInlineImageModel` / `bridgeImageModels`；补 `grok-imagine-image(-2.0)` 与 Gemini
  Nano Banana 家族模型识别；内嵌判定不误伤 `a-model-with-image-in-its-name`。
- **xAI 生图方言**（`OpenAiImagesClient`）：`size` 不发（xAI 明确不支持），改发 `aspect_ratio`
  （`1024x1792`→`9:16`、`1792x1024`→`16:9`、其余 `1:1`）+ `resolution=1k`；仍走 `b64_json`
  避免临时 URL 二次下载；200 响应里的 `block_reason` 判为 `image_blocked` 错误；
  `VendorFlavorResolver` 补 `api.x.ai → XAI`（否则桥接请求会带 `size` 被 400）。
- **Gemini 内嵌生图**：`ProviderConfig` 增可选 `inlineImageStore` / `inlineImageOwner`，
  provider 自己落盘——不改 `StreamEvent`、不动管线穷尽 `when`、不引入跨 Run 共享状态。
  `GeminiBodyBuilder` 对内嵌模型发 `responseModalities:["TEXT","IMAGE"]`；
  `GeminiStreamParser` 收集 `inlineData` 并 `drainInlineImages()`，有图即 `producedContent=true`
  （防重放重复出图）；`GeminiGenerateContentProvider` 逐帧 drain → 落盘 → 发既有
  `StreamEvent.ImageGenerated`。
- **生视频统一异步轮询作业模型**（`api/video/`，从零新建）：
  `VideoWire` 三方言表（OpenAI `POST /videos` multipart → `GET /videos/{id}` →
  `/videos/{id}/content`；xAI `POST /videos/generations` → `GET /videos/{id}` → `video.url`；
  Veo `predictLongRunning` → `GET /v1beta/{operation}` → `generatedSamples[].video.uri`，
  用 `x-goog-api-key`）；`VideoGenerationClient` submit → 轮询（15s 间隔 / 10 分钟上限）→
  下载 → 落盘；`VideoGenerationProvider` 占普通 provider 槽，复用 mailbox / Run /
  Accumulator 全链路；`GeneratedVideoStore` mp4 落盘 + 所有权登记，512MB 上限。
- **视频管线与 UI**：`api/VideoEvents.kt`（`VideoGenerated` / `VideoProgress`）、
  `ToolVideoAttachment` + `MessageSegment.toolVideos` + `MessageSegmentTypes.GENERATED_VIDEO`
  （字符串型 segment，零 Room 迁移）、`GeneratedVideoCard`（不做缩略图，只显示真实状态 /
  厂商状态词 / 时长与体积，点击走既有 `FullScreenMediaViewer`）。
- **设置页 OpenAI 生图提示**：新增 `image_gen_openai_verification_note`
  （org verification 未完成的账号调用 `gpt-image-*` 会报错），12 个 values 目录落齐。
- 5 个视频字符串（`video_gen_waiting_hint` / `video_gen_card_label` / `video_gen_play` /
  `video_gen_failed` / `video_gen_missing`）× 12 个 values 目录。
- 新增单测：`ImageParadigmRoutingTest`（5）、`GeminiInlineImageTest`（7）、
  `VideoWireTest`（11）、`VideoGenerationClientTest`（11）、`ModelVideoCapabilityTest`（4）；
  `OpenAiImagesClientTest` 补 5 条。

### 变更

- 错误透出：4xx 与错误体的厂商原文 + 官方 `error.code` / `type` 原样透出到进度 /
  结果卡片，verification 类错误**追加**一句中文提示（原文在前，不替换、不美化）。
- `ImageBridgeDispatcher.runJob` 对内嵌生图模型失败关闭且**不扣额度**；三处桥接模型选择器
  （`ComposerDrawerHost` / `SettingsImageGenerationPage` / `GroupSettingsScreen`）改用
  `bridgeImageModels`。
- `GenerationManager`：内嵌生图模型**不换 provider**，只 `providerConfig.copy(inlineImageStore=…,
  inlineImageOwner=…)`；视频模型换 `VideoGenerationProvider`（store / owner 复用图片侧）。
- `ChatBottomBar`：视频模型与图片模型同样隐藏思考 / 联网开关。
- `StreamTermination.carriesModelOutput` 补视频分支：视频同图片——已落盘即已计费，重放会二次扣费。
- `ProviderPassRunner`、`DeveloperDiagnostics` 的穷尽 `when` 补视频分支；
  `GenerationToolOverlay` / `GenerationOutputAccumulator` 增视频占位、落卡与失败结算。
- `HttpClient` 新增 `postTextResponse(url, bodyText, headers, callTimeoutMillis, contentType)`
  重载（原四参版委托给它，JSON 默认不变），供 multipart 提交复用。
- 版本号 `versionCode 36 → 37`、`versionName 1.3.2 → 1.3.3`。

### 随包说明

- 全量单测 **2473 tests completed, 5 failed**——5 条为 1.3.0 之前的历史遗留
  （`GroupMigrationContractTest` 1 / `MessageSourceTest` 1 / `MemoryOpsCardTest` 1 /
  `DataControlImportStrategySourceContractTest` 2），本批次无新增失败。
- `verifyKotlinFileSize`：976 个文件，最大 800 行，未超。
- **本轮未做**：视频每日额度闸门（图片有 `ImageGenerationUsage` 日额，视频当前**无任何额度限制**，
  只有失败关闭与用户取消）、视频桥接（文本模型申请生视频的 `<video_ops>` 协议不存在，未造）、
  图生视频、三家视频计费展示。均已记入待确认清单。

---

## [1.3.2] — 2026-12-09

> 供应商扩展批次：Gemini 原生协议。至此五条新增预设（GPT / Grok / Gemini / Claude / MiMo）全部可用。
> **已出包**：`jnna.apk`，versionCode 36 / versionName 1.3.2，17,911,366 字节，
> SHA-256 `94C5F0A0F1DE8E7E85CD0F9ED73F80C06DA08F9F6CC5FC33796C5E7F9011EC22`。
> ⚠️ 出包 ≠ 真机验证：本次新增厂商**没有可用 API key**，请求体与帧形状按官方文档快照实现，
> 真机验收项待后续核实。

### 新增

- **Gemini 原生 `generateContent` Provider**（`api/google/`）：`GeminiGenerateContentProvider`
  直接实现 `LlmProvider`，不改动 `BaseOpenAiProvider`。四文件分工——端点与认证
  （`x-goog-api-key` 头、五形态端点候选、`pageToken` 分页）、消息转换（顶层 `systemInstruction`、
  `role:"model"`、`inlineData` 图片、工具轮降级为文本、历史思考不重放、model 开头补前导 user）、
  请求体投影（思考按家族二选一、`includeThoughts`、采样门控、`googleSearch` 接地工具）、
  SSE 解析（每帧一个完整 `GenerateContentResponse` → 既有 `StreamEvent`，完成判定只认
  `finishReason`）。
- **Gemini 思考能力按模型家族分家**（`ModelThinkingCapabilityDefaults.geminiCapability`）：
  1.x 不发 `thinkingConfig`；2.5 走 `thinkingBudget`（Flash 1–24576 可关、Flash-Lite 下限 512、
  Pro 128–32768 且不可关）；3.x / 4.x 走 `thinkingLevel`（3 Pro / 3.1 Pro / 3.8 / 3.9 / 4 无
  `MINIMAL`，4 的 neon / hydrogen 有 `XHIGH`），两者绝不同时发。
- **Gemini 预设开放**：设置页与引导页的 Gemini 卡片从禁用态解除；模型同步走
  `GET /v1beta/models`，丢弃非 `generateContent` 的模型。
- **Gemini 接地联网**：`tools:[{"googleSearch":{}}]`；`groundingChunks[].web` → 引用（按 URL
  去重），`webSearchQueries` 原文透出（Google 条款要求展示搜索建议）。

### 变更

- `GenerationApiPathBuilder.searchEffective` 补 GOOGLE 协议分支：原生协议自带的 server tool
  不经 OpenAI 形状的能力门，否则联网开关会被判成无效而永远不发工具。
- 联网可用性新增 `isGoogleProtocolProvider` 判定（与 Anthropic 原生协议同构）。
- Gemini 3.8 起 `temperature` / `top_p` / `top_k` 已移除，请求体按能力门控不再发送。

### 测试

- 新增 51 条单测（`GeminiWireTest` 13 / `GeminiMessageConverterTest` 11 /
  `GeminiBodyBuilderTest` 14 / `GeminiStreamParserTest` 15）；
  目标批 `google.*` + `ProtocolProviderPresetsTest` 62 tests completed, 0 failed。
- 新单测抓出两处会导致静默 404 的真实 wire bug 并修复：`substringBefore(':')` 切掉 URL scheme、
  模型路径漏拼 `:streamGenerateContent`。
- 全量 **2431 tests completed, 5 failed**（5 条为批次前即存在的历史遗留）；
  `verifyKotlinFileSize` 964 文件通过（单文件 800 行硬限）。

---

## [1.3.1] — 2026-12-09

> 供应商扩展批次：基线收尾 + 预设与协议下拉 + **Anthropic 原生协议**。
> **已出包**：`jnna.apk`，versionCode 35 / versionName 1.3.1，17,894,982 字节，
> SHA-256 `F032E31ED1A989CC4145C2CA42C0350E0AF88D0E69226525967D3CE00C564CBB`。
> ⚠️ 出包 ≠ 真机验证：本次新增厂商**没有可用 API key**，请求体与帧形状按官方文档快照实现，
> 真机验收项待后续核实。

### 新增

- **Anthropic 原生 Messages Provider**（`api/anthropic/`）：`AnthropicMessagesProvider` 直接实现
  `LlmProvider`，不改动 `BaseOpenAiProvider`。四文件分工——端点与请求头（`x-api-key` +
  `anthropic-version`）、消息转换（顶层 `system`、`tool_use`/`tool_result` 配对、同角色合并、
  assistant 开头补前导 user、图片内联 base64、历史思考不重放）、请求体投影（思考三态、
  `max_tokens` 抬升、采样门控、server tool 与 `input_schema`）、SSE 解析（全帧映射到既有
  `StreamEvent`，完成判定只认 `message_stop`）。
- **Claude 预设开放**：设置页与引导页的 Claude 卡片从禁用态解除，创建出真正的原生协议供应商；
  模型同步走 `GET /v1/models`（`after_id` 分页）。
- **Anthropic 提示缓存接线**：`settings.anthropicCacheEnabled` / `anthropicCacheTtl` 此前在生成
  路径上是死变量（读了不传），现已随 `GenerationConfig` → `ProviderConfig` 贯通，注入
  `cache_control`（`5m` / `1h`，`1h` 附带 `extended-cache-ttl` beta 头）。
- **Anthropic 联网**：`tools:[{type:"web_search_20250305", name:"web_search", max_uses:5}]`；
  `server_tool_use` + `web_search_tool_result` 帧渲染为托管工具段并产出引用。

### 变更

- **新增预设（GPT / Grok / MiMo）**：三条各自 pin 方言条目（`OPENAI` / `XAI` / `MIMO`），统一
  `responsesApiEnabled=true` 走 Responses 联网；GPT 不再显示思考预算滑块（OpenAI 无 budget 参数）。
- **协议下拉放开**：新建自定义供应商可选 `OpenAI 兼容 / Google 原生 / Anthropic 原生`；
  Google 与未知协议仍不创建可对话的供应商（Gemini 原生随后开放）。
- **MiMo 联网失败关闭**：字段形状未见于官方文档，联网开关隐藏，不发任何搜索字段。

### 修复

- `ResponsesBodyBuilder` 不再对 xAI / MiMo 硬发 OpenAI 专属的 `reasoning.summary`。
- 基线收尾：`VendorFlavor` 的 maas 域名正则（源码 bug，Token Plan 用户会静默丢通义方言）、
  `ResponsesBodyBuilderTest` 两条口径、MiniMax Responses 与 Chat 路径同口径、
  `DrawerEdgeMaterialMatrixTest` ×4 的碳纤维纹理带内亮度。

### 测试

- 全量 **2380 tests completed, 5 failed**（5 条为 批次前即存在的历史遗留，与本批次无关）；
  `verifyKotlinFileSize` 955 文件通过（单文件 800 行硬限）。

---

## [1.3.0] — 2026-12-09

> 四条并行工作线合流：厂商请求方言按官方文档逐家落地、生图桥与媒体查看重做、GUI 与主题打磨、
> 群聊增强与会话归档。版本去掉 BETA 后缀。

### 新增

- **厂商方言表（VendorDialectTable）**：请求体改写的唯一真相——思考开关形状、推理强度枚举、
  联网字段形状、长度字段与采样剥离策略各占一张表，10 家供应商逐条注明官方文档来源；
  `VendorRequestAdapter` 从按厂商硬分支改为读表投影。档位不再「厂商一刀切」，按官方逐模型
  抄录（豆包系 4 档、GLM-5.2 七档而 5.3–5.4 仅三档等），并新增豆包 `thinking.type=auto` 第三态
  的请求侧支持。
- **内置供应商预设 3 → 9 家**：通义千问、豆包、腾讯混元之外新增 **智谱 GLM、Kimi、文心一言、
  讯飞星火、MiniMax、阶跃星辰**，各带官方接口地址、方言与文本模型种子清单。硅基流动仍不提供
  预设（聚合站，走兼容模式）。
- **手建供应商的「厂商方言」下拉**：新建端点默认「自动」（按接口地址域名判定），详情页可手动
  指定 13 种方言之一；12 语言同步新增文案。
- **生图申请改为即时弹窗**：模型申请生图不再写消息卡片（旧卡片要等下一条消息才出现），桥接器
  把请求发布到进程级状态流，界面直接订阅、请求一到就弹。弹窗含标题、模型提示词（最多 4 行）
  与「模型 · 尺寸」；确认才发起请求，忽略不写不扣额度，点外面/返回键等同忽略；多个请求排队
  依次弹；消息已删除则不弹。
- **生图过程状态修正**：请求在飞时发送按钮锁定并给出原因（仅锁已确认的请求，待确认不锁，卡片
  可随时取消）；出图后卡片下方常驻「已生成 · 模型 · 尺寸 · 耗时」，耗时为真实毫秒数。
- **全屏看图器下载**：右上角新增下载图标（与关闭键同尺寸同材质，保存中转圈）；图片存
  `Pictures/Jnna`、视频存 `Movies/Jnna`；保存成功/失败提示直接画在看图器窗口内（原来被弹窗
  盖住）；落盘按真实类型与扩展名，PNG 不再被错标成 JPG。
- **会话归档**：侧边栏新增归档区并置顶（归档 → 置顶 → 日期分组）；归档不改消息内容与
  `lastUpdated`。数据库 46 → 47（`conversations` 新增 `isArchived`，纯增量）。
- **群聊增强**：群头像、成员显示/发言排序（`sortOrder`，旧数据零行为变化）、成员级生图开关
  （默认关）、群级生图模型与每回合出图上限；未配生图模型的群完全不出图、不回落 1:1 默认。
  成员请求配置完全隔离（思考预算、上下文窗口、低上下文模式、图转文判定不再静默继承会话值）；
  群设置改为独立两屏界面（群设置 → 成员编辑）；每回合生图名额按排序只注入前 K 个开了生图的
  成员，所有人照常发言。数据库 45 → 46（群表 3 列 + 成员表 2 列，纯增量）。
- **六种玻璃材质收进一张配方表（GlassMaterialSpec）**：液体 / 亚克力 / 磨砂 / 透明 / 纸 /
  黑色碳纤维，绘制器不再留调参数字。「拉丝金属」改为黑色碳纤维（近黑底 + 2×2 斜纹），存储值
  仍是 `metal`，老备份导入不丢材质。
- **配色 8 → 12 套**：新增琥珀、薄荷、赤铜、梅紫，种子色压在原有明度带，13 组文字/底色对比度
  在亮暗两套主题下均 ≥ 4.5:1。
- **消息气泡第三种样式「仅用户气泡」**：AI 回复直接落在背景上；操作条收进「复制 / 分享 / 更多」，
  「更多」内含分支 / 重新生成 / 耗时（发送到返回完成的总耗时）。
- **记忆内容页改拼图模式**：五块固定卡片（身份|职业、偏好|禁忌、常用技术、长期项目|规划、
  更多记忆），整行可点编辑；新增「记忆数据」组（导出/导入/清空全局记忆）与底部注入预览卡。
  记忆协议改为 **type 驱动**：`identity`/`preferences`/`tech_stack`/`ongoing`（含中文别名）进
  画像，`memory` 进全局记忆；未知 type 回退旧 `key`/`scope`，旧格式完全兼容。消息里的记忆卡片
  改为显示类型（不加数据库列）。
- **新应用图标**：自适应图标前景 + 5 个密度的方形/圆形图标全部替换；标按画布 50% 居中落在
  66/108 安全区内，背景纯黑昼夜一致。

### 变更

- **中转站与自定义端点不再假装有联网**：接口地址不是厂商官方域名时一律走标准 OpenAI 兼容
  请求体——不发任何联网字段、输入框不显示联网开关；也不再按模型名猜方言（被改名的
  `my-qwen-pro` 不会再被误判成千问方言）。
- **DeepSeek 档位按官方映射**：`reasoning_effort` 只发 low / high / max（minimal→low、
  medium 与 xhigh→high、ultra→max）；思考模式剥离 temperature / top_p（flash 钳制 0.95–1.0，
  v4-pro 不发）与两个 penalty。
- **混元关闭思考改发 `no_think`**（hy3/hy4），TokenHub 托管 DeepSeek 系仍为 `none`，旧版
  `hunyuan-*` 端点不发该字段；`search_source` 显式发 `standard`。
- **千问 / 豆包 / MiniMax 长度字段改用 `max_completion_tokens`**（方舟两字段同发会报错，
  请求体永不同时携带）。
- **文心（千帆）改为模型级方言**：`ernie-5.1` 走 `enable_thinking` + `thinking_budget`（最小
  100）；`ernie-5.5-flash-preview` 支持 thinking 开关 + low/medium/high；`ernie-light-dt-1.0`
  支持 low/high/max；千帆托管 GLM-5.3 系仅支持开启、无档位。
- **MiniMax 不再发未文档化的 `reasoning_effort`**：不提供档位选择；M2.x 系列无法关闭思考，
  关闭请求改发 `adaptive`。
- **星火联网工具按路径分流**：X2（`/x2`）与 X1.5（`/v2`）发官方形状
  `{"enable":true,"search_mode":"deep"}`；旧 `/v1` 通用模型仍发 `show_ref_label`。
- **Kimi 采样参数全局剥离**（官方固定值，显式传其他值会报错）。
- **联网图标真隐藏**：模型级判定进入渲染条件——DeepSeek 非 flash、豆包、Kimi、阶跃与中转站
  一律不显示；生图模型不再显示思考/联网开关。
- **设置页顶栏**：去掉黑底（顶栏区域排除出滚动容器），标题固定 22sp 收起态，「大下巴」消失。
- **视觉效果材质选择**：7 行单选改为 1 行下拉（与主题选择器同套交互）。
- **「+」面板与侧边栏互斥**：拉侧边栏自动收起「+」面板，展开「+」时侧边栏手势不生效。
- **侧边栏「新建群聊」「新对话」按钮压暗**（高亮 0.62 → 0.30，回退色 28% 透明主色）。
- **返回键统一返回上层**：群设置整页与记忆内容子页补上返回拦截（原来群设置按返回会直接退出
  App）；成员编辑先回群设置，群设置再回聊天。
- **过渡动画统一**：记忆页、关于页、群设置页补齐 `GuardedAnimatedContent` 标准过渡，消除瞬切。

### 修复

- **内置 DeepSeek 联网回归**：内置供应商原先拿不到默认接口地址，被 host-only 判定判成兼容
  模式导致联网图标隐藏、请求不声明搜索工具；现在内置供应商同样回落自己的默认地址。
- **生图申请卡片延迟出现**：根因是只取结构列的消息投影 + 已结算行的内存内容压住数据库重发；
  新机制完全不写卡片、不写数据库，请求直达界面。
- **生图秒报失败**：「是否还在跑」原来接的是文本生成状态，而桥接生图在文本结算之后才跑；
  现改判「文本生成在跑 或 该生图作业仍存活」。
- **两处构建阻断**：`vendor_flavor_desc` 未转义撇号导致资源合并失败（12 语言全量扫描仅一处）；
  `MESSAGE_BUBBLE_USER_ONLY` 重复声明导致声明冲突与重载歧义（保留唯一归属，删除另一份）。

### 验证

- Release 构建与出包通过（versionCode 34 / 1.3.0）；生图桥与图片保存相关测试单独跑过全绿。
- 少量契约测试（厂商能力表收缩、材质像素矩阵）的期望值仍待对应改动收尾，不阻断构建与出包。

### 已知限制

- 豆包 `auto` 第三态请求侧已就绪，UI 开关尚未提供。
- 旧版「申请生图」卡片仍照旧显示，新机制只对新请求生效，不回填历史行。
- 耗时计时起点是 AI 消息行创建时刻；历史消息与生成中被杀后重启的消息显示「暂无记录」。
- 新增厂商批次（GPT / Grok / Gemini / Claude / MiMo）尚未开工。

---

## [1.2.0-BETA] — 2026-12-02

> 实验性：群聊（多成员各用各的模型），入口在侧边栏「新建群聊」。BETA 功能不保证完善。

### 新增

- **全局记忆层（画像 + 事件）**：在按对话隔离的记忆之上新增 `user:local` 全局桶。
  用户画像为 4 个固定字段（identity / preferences / tech_stack / ongoing，白名单封闭），
  模型经 `set` 覆盖写入；带时间点的事件经 `save scope:"user"` 写入，注入编号 `[g1..gn]`。
  注入顺序：画像 → 全局事件 → 对话记忆 → 协议；全局事件上限 20 条 / 2000 字符（丢最旧，
  pinned 不丢），画像每字段 200 字。「允许写入全局记忆」开关默认关，关闭时全局操作记 missed。
  卡片新增层级徽章与「提升为全局」。数据库 42 → 44。
- **记忆内容页（画像 + 全局合并）**：设置 → 记忆与数据 → 记忆 → 记忆内容。画像 4 字段与全局
  记忆合成一张「名称 - 内容」列表，点条目直接在列表里改名称与内容并保存，不再逐字段弹窗。
  画像名称为固定白名单字段；全局记忆名称可自定义（仅展示用，不参与注入）。数据库 43 → 44
  （`memories` 新增 `title` 列，纯增量）。
- **记忆导入导出**：记忆内容页底部「导出记忆 / 导入记忆」。导出为独立 JSON 文件，含画像、
  全局与全部对话记忆；导入按身份合并覆盖（画像按字段、记忆按条目），本机不存在的对话其记忆
  自动跳过，导入前确认、完成后报告各层条数。
- **数据控制：全量记忆导出 + 追加/覆盖导入**：备份归档（`.jnna`/`.agora`）的 `memories.json`
  现在包含全部记忆层——对话记忆、全局事件与用户画像（归档 v8）。导入时记忆可选「追加」或
  「覆盖」：追加保留现有记忆，同一条目内容不同时两版并存并标记冲突，随后对话里助手会先询问
  用户保留哪一版再收敛；覆盖按条目身份替换，不再清空整表（修复旧版覆盖导入会误删全局记忆
  与画像的问题）。记忆内容页的独立记忆导入同样支持这两种方式，默认追加。数据库 44 → 45
  （`memories` 新增 `conflictOf`，`user_profile` 新增 `altContent`/`altUpdatedAt`，纯增量）。
- **群聊上下文去污染**：群成员请求不再把其他成员的回复当成自己的历史——历史渲染为一条带
  `[用户]`/`[成员名]` 说话人标签的用户消息；L2 最前新增「当前情境」卡，声明当前身份、本轮
  触发方式（用户@你 / 全听模式 / 程序判断命中）与其他成员；群事实卡与群记忆注入带记录者
  溯源（`【群事实·由X记下·已定/进度】`、`【群记忆·由X记下】`），并声明事实与记忆不是当前
  成员的观点、画像与事件属于用户；@成员追问含指代词（它/这个/刚才那个等）时，自动从上一条
  成员回复抽取实体并附「指代解析」行（纯程序抽取，抽不到就静默降级，不阻断发言）。
- **长期记忆（按对话隔离）**：模型按协议在回复末尾写入记忆操作（保存/更新/删除），
  存入本机 Room 数据库，后续请求自动注入系统提示词。设置 → 记忆与数据 → 记忆：
  「长期记忆」总开关（默认关）与「允许模型保存记忆」（默认开，关闭则只读不写）；
  按对话分组管理，支持编辑、删除、恢复与一键清空。每对话注入上限 50 条 / 4000 字符
  （超出丢最旧），每条 500 字、每回复最多 10 项操作。记忆随「对话与消息」分类导出
  （归档内 `memories.json`）。无语义检索、无跨对话共享、无云端同步。
- 对话内的记忆折叠卡片：AI 回复会用一张默认收起的卡片列出「这一轮记住了什么 / 改了什么 /
  删了什么」，展开可逐条查看。卡片里可以直接停用某条记忆——该条变灰并划掉，**下一轮起不再注入**；
  行本身保留（软删除），设置页也同步显示灰 + 划线，并给「继续记住」把它恢复。
  数据库升级到 v40，新增 `memory_op_records` 表（只建表与索引，不改消息表）。
- 联网搜索状态常驻：输入框的联网开关现在记住最后一次位置（`DEEPSEEK_WEB_SEARCH_STICKY`）。
  在一个会话里开启后，下一个新窗口、新建会话以及从未单独设置过的旧会话都沿用该状态；
  会话自己的显式取值优先。请求侧与界面侧读同一个默认值，不会出现「图标亮着但请求没带工具」。
- 外观 → 视觉效果新增「动态色彩背景」（默认关）：设置页与聊天页底层的主色光晕会缓慢漂移、
  呼吸（34–47 秒一个循环），与当前配色方案联动。开启「减少动态效果」时自动回到静止布局，
  开关状态保留；随 `.agora` 设置归档导入导出。
- 外观 → 视觉效果新增「液态玻璃」（默认关，需先开启亚克力玻璃），并按全局材质生效：着色不透明度
  46–78%，壁纸切片提高饱和度并放大 2.5% 模拟曲面折射，顶部镜面辉光、底部弧面阴影与三层边缘取代
  原来的单层描边；材质静态、没有常驻流动高光。输入框、顶栏胶囊、侧边栏、设置分组、双栏导航与助手消息气泡
  都使用同一材质；气泡用更厚的 `CONTENT` 档并跳过切片采样，避免长列表滚动时逐帧对齐。

### 变更

- 输入框重做：控制行依次为模型、思考、联网、上下文环、加号、发送，行高 42→38dp，内边距同步收紧。
  「+」改为微信输入法式抽屉：全宽贴底、玻璃材质、打开时收起键盘并把输入框顶上去，再点加号、
  点输入框或点顶部把手都能关闭。抽屉内是精确的上下文看板（完整 token 数、一位小数百分比、两列图例）、
  相机/照片/视频/文件四个 56dp 方块、上下文压缩、高级，以及按可用性出现的服务层级、代码执行、
  Shell 与低上下文模式。上下文环点击直接打开抽屉看明细，不再自带弹层。
- 功能抽屉拆成两页（可滑动、可点页码点）：第一页看板与附件，第二页压缩、高级与其余开关。
  侧边栏在手机上改为整屏宽（此前 360dp 上限会在 20:9 机型露出右边缘），打开时聊天页整体
  做 22dp 背景模糊，玻璃侧边栏第一次有了真实磨砂底。
- 液态玻璃改为 Apple Liquid Glass 的静态材质：去掉 26 秒流动高光，只保留背景切片折射、
  顶部镜面辉光与三层边缘；侧边栏不再是一块「半透明色板」。
- 所有 `AlertDialog` 改用统一的玻璃容器（对话框窗口无法跨窗口模糊，靠边缘与着色在系统遮罩上
  呈现玻璃感）；玻璃着色提高到 46–78%，避免背后文字透过面板干扰阅读。
- 聊天正文区域改为直接消费 `WindowInsets.ime`：键盘升起时消息列表整体收缩，旧消息不再被覆盖；
  去掉了量化 inset 与逐帧滚动补偿，输入法切入不再卡顿。
- 功能抽屉打开时立即收起输入法并清焦点，展开期间只消费导航栏 inset，抽屉高度不再被键盘撑满；
  点抽屉外任意位置、系统返回或顶部把手都能关闭，不再只能靠加号。聊天正文在抽屉展开时做 18dp
  背景模糊（API 31+、液态玻璃开启），抽屉底片是半透明磨砂。
- 覆盖层统一半透明磨砂：所有 `ModalBottomSheet` 走 `agoraSheetGlass()`，设置页卡片
  （`CardSurface`、双栏分类卡、诊断事件卡）改用 `GlassWeight.PANEL`；页面背景与未选中导航项
  仍保持原有透明。
- 所有下拉菜单（顶栏「更多」、模型选择、设置页选择器、输入框的「+」卡片）改用液态玻璃底：
  弹出窗口透明，菜单透出实时界面；胶囊按钮在展开时旋转 45° 变成关闭图标。
- 用户消息气泡在液态玻璃开启时改为「半透明强调色 + 玻璃边缘」：底色保留 `primaryContainer` 的
  身份，只是从实心块变成带高光与折射边缘的着色玻璃。

### 修复

- **通义千问的联网开关点不动**：开关的可点判定原来只看模型名里有没有 `flash`，于是
  `qwen-plus`、`qwen4-max` 一律置灰，而请求层其实会发 `enable_search`。现在界面与请求读同一张
  能力表，并带上端点 URL 解析厂商方言，自建端点填百炼地址 + `deepseek-…` 型号时也不再两头打架。
  官方 DeepSeek 的行为不变（flash 可点、pro 仍禁用并说明原因）。
- **百炼上的 DeepSeek 开了联网却不联网**：`deepseek-v4-pro` / `deepseek-v4*.flash` / `deepseek-v3.2`
  现在按百炼的能力表接上网；蒸馏型号（`deepseek-r1-distill-*`）与未登记型号仍然禁用（fail-closed）。
  请求走 `enable_search` + `search_options`，不会误用官方 DeepSeek 的 `deepseek_web_search` 工具。
- 思考 + 联网的警告文案只对官方 DeepSeek 弹出：百炼把两个开关当独立能力，原来的文案会描述一个
  用户的请求根本不会触发的机制。
- 发了联网却整条回复没有任何来源时，写一条 `AgoraWebSearch` 诊断日志（不改界面）：服务端可以
  接受参数并 200 返回、却不真正搜索，客户端无法单方面保证，至少要能查。
- **群聊里第二个成员的联网开关失效**：成员请求原来继承会话快照的厂商方言（`vendorFlavor` /
  `thinkingDialect`），而显式方言优先于端点推断——会话钉在 A 厂商时，B 厂商成员的联网工具声明
  与思考字段全按 A 厂商接线，联网被静默关掉。现在每个成员按自己的提供商解析方言，与单聊请求
  同一套逻辑；思考字段同理修复。
- **群聊输入框的思考开关没有隐藏**：群模式下模型选择与联网开关已隐藏，但思考开关漏了——它改的是
  会话级思考设置，而群成员各用各的思考档位，这个开关没有任何成员请求会读。现在群模式下思考开关
  与思考卡片一并隐藏。

### 验证

- 全量单测 2024 用例 0 失败；`verifyKotlinFileSize`、`assembleFdroidRelease` 通过。
- 第三批（记忆全层导出/追加覆盖导入、群聊去污染、成员方言修复）：16 个记忆/群聊/导出契约测试类
  共 142 用例全绿。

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
- 公开源码包不包含项目内部文档与上游事件记录。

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

收敛内置生态：只保留 DeepSeek 与四家精选供应商预设，其余厂商改为自定义端点（兼容模式）。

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
- **引导页提供商列表补全**：不再只给 4 家，改为与「设置 → 提供商」一致（DeepSeek + 10 家供应商预设 +
  Ollama 本地 + 已添加的自定义端点）。

---

## [0.6.0] — 2026-11-18

供应商页收编为一份内置清单，重新开放自定义端点与 Ollama（兼容模式），关于页与压缩提示词重写。

### 变更

- **内置提供商合并**：DeepSeek 与 10 家供应商预设、Ollama 合并进同一个「内置提供商」分组，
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

供应商 API 深度适配：各家的联网开关与思考挡位不再走通用格式。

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
  收敛为 DeepSeek 内置 + 10 家供应商预设（预设底层仍创建自定义提供商记录，改名/删除/填 Key 的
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
- 供应商模型预设 10 家；选中即写入 baseUrl 与思考方言。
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

品牌、合规与供应商模型适配的一轮集中调整。

### 新增

- `DeepSeekProvider`：内置端点、`deepseek_web_search` 服务端联网搜索、引用事件渲染。
- 供应商模型预设与思考方言解析（`thinking_object` / `enable_thinking` / `reasoning_effort` / `none`）。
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
