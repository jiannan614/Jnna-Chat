# docs 文档索引

> 当前版本基线：**1.6（versionCode 49）**，2026-12-12 出包，对应 [CHANGELOG](../CHANGELOG.md) 的 1.6.0 条目。
> 文档的唯一事实来源是**源码**。表述冲突时以源码为准，其次 [ARCHITECTURE.md](../ARCHITECTURE.md) 与
> [NOTICE.md](../NOTICE.md)，再改本目录的说明文档，不要反向改。

---

## 一、文档地图

**面向用户与文案**

| 文档 | 适用读者 | 内容 |
|---|---|---|
| [Jnna使用手册.md](Jnna使用手册.md) | 最终用户 | 产品介绍、亮点、设置概览、FAQ |
| [设置功能介绍-用户版.md](设置功能介绍-用户版.md) | 最终用户 | 设置逐项讲解 |
| [新功能介绍.md](新功能介绍.md) | 对外文案 / 用户 | 1.3.0 的厂商适配功能说明 |
| [新功能介绍-界面与主题.md](新功能介绍-界面与主题.md) | 对外文案 / 用户 | 界面与主题相关的功能说明 |

**根目录配套文档**

| 文档 | 角色 |
|---|---|
| [NOTICE.md](../NOTICE.md) | GPL-3.0 §5(a) 正式修改记录，第三方组件与供应链校验和的事实来源 |
| [CHANGELOG.md](../CHANGELOG.md) | 版本变更流水，功能归属哪个版本以此为准 |
| [PRIVACY.md](../PRIVACY.md) | 应用数据行为的事实来源 |
| [README.md](../README.md) / [README.zh-CN.md](../README.zh-CN.md) | 仓库门面：定位、构建、签名 |
| [ARCHITECTURE.md](../ARCHITECTURE.md) | 工程结构与关键不变量 |

---

## 二、内容分工（避免重复维护）

- **参数、默认值、能力边界**：以源码与设置页文案为准；说明文档写口径一致的通俗版，不另造数字。
- **法律披露（许可证、署名、修改清单、校验和）**：只在 `NOTICE.md` 维护，其余文档引用不复制。
- **版本号与出包事实**：只在 `CHANGELOG.md` 维护，其余文档写「见 CHANGELOG」。
- **BETA 功能（当前：群聊）**：只写概念，必须标注「BETA / 实验性」，不承诺功能完善，不进主卖点。

## 三、维护规则

1. **改动顺序**：源码 → `ARCHITECTURE.md` / `NOTICE.md` → `docs/` 说明文档。先改下游文档是此前失实的主要原因。
2. **文件名不要改**：官网重定向与文档间互链依赖现有文件名；整理内容，不重命名。
3. **发版同步清单**（版本号出现的所有位置）：
   - `app/build.gradle.kts` 的 versionName / versionCode
   - `CHANGELOG.md` 版本标题与日期
   - `NOTICE.md` §2 版本行与第三方组件版本
   - `README.md` / `README.zh-CN.md` 版本行与引擎 tag
   - 本文件头部的版本基线
   - 应用内「关于」页的版本与最近修改日期（12 个语言文件）
4. **历史快照不追改**：CHANGELOG 的旧版本条目保留原样并注明时期，新状态另起条目，不覆盖旧记录。
5. **行号引用会漂移**：文档里的 `file:line` 是快照，交付后以源码为准，改代码的一方负责更新引用。

---

## 四、当前状态（2026-12-12，1.6.0）

- 失败单测固定在 **5 条历史遗留**（`GroupMigrationContractTest`×1、`MessageSourceTest`×1、`MemoryOpsCardTest`×1、`DataControlImportStrategySourceContractTest`×2）；全量 2730 条，各批次零新增。
- 隧道引擎：libbox 升到 sing-box v1.14.9，Android 17 首次拨号崩溃已修，真机上启停跑通；**四项分流对照与图片直连拉取未验**（见 CHANGELOG 1.6.0）。
- 三个出口（直连 / 隧道 / 本地代理）由 `ProviderRoutingPolicy` 单一判定；显式选择的出口不可用时报错并给出下一步，不静默回落。
- 待办：使用手册补厂商与代理/隧道章节；`新功能介绍*` 两份仍是 1.3.0 时期的说明，未覆盖 1.5/1.6 的网络层。
