# 文档维护

状态：仓库维护基线，2026-11-17 起适用。

## 目录所有权

| 位置 | 内容 |
|---|---|
| `README.md` | 中文主说明：定位、功能、构建、限制、许可证入口 |
| `README.zh-CN.md` | `README.md` 的简体中文版，改动需与英文同步 |
| `ARCHITECTURE.md` | 当前代码结构、所有权边界、不变量 |
| `NOTICE.md` | GPL-3.0 §5(a) 修改声明、商标说明、第三方组件 |
| `PRIVACY.md` | 实际的数据流向与权限 |
| `CHANGELOG.md` | 版本变更，按 Keep a Changelog 组织 |
| `LICENSE` | GPL-3.0 全文，**不得修改** |
| `INCIDENT-2026-09-jinlong-ai-pro.md` | 上游重授权记录，**原样保留** |
| `development/` | 内部工程契约与历史基线，不对外发布 |

上游的 `docs/` MkDocs 用户手册、`mkdocs.yml` 与部署工作流已删除：其中绝大多数页面描述的是
本分支已移除的子系统（MCP、自动化、沙箱、技能、语义检索、代理、WebUI）。**不要恢复 MkDocs 站点**；
用户文档以 README 为准，应用内说明走 `DocumentationFab`。`development/baselines/` 是历史证据，不具备契约效力。

## 需要同步的改动

任何影响行为、默认值、设置项、网络目的地、持久化、安全或许可证的改动：

1. 更新 `CHANGELOG.md` 的当前版本条目；
2. 行为变化 → `ARCHITECTURE.md` 对应章节与 `development/` 相关模块契约；
3. 网络目的地、权限、密钥处理变化 → `PRIVACY.md`，并同步英文摘要；
4. 删除或新增子系统 → `NOTICE.md` 的修改清单（GPL 要求，不能省）；
5. 构建方式、依赖、SDK/NDK 版本变化 → `README.md` 与 `README.zh-CN.md` 的构建章节；
6. 版本号变化 → `NOTICE.md` 的版本表、`CHANGELOG.md`、README 顶部。

## 写作约定

- 中文为主，英文摘要位于文件末尾（`NOTICE.md`、`PRIVACY.md`）或独立文件（`README.zh-CN.md`）。
- 只写当前代码能支撑的结论。写「支持 X」之前先找到 X 的实现；写「不收集 Y」之前先搜一遍网络调用。
- 不保留「上游曾经如何」的长篇描述，除非是许可证或来源说明。历史归 CHANGELOG。
- 已知限制要写清楚触发条件（例如联网搜索需要 DeepSeek + flash 模型），不要只写「部分支持」。
- 引用代码时给相对路径与类名，不给行号（行号会漂移）。

## 完成前检查

- `README.md` 与 `README.zh-CN.md` 的版本号、包名、功能列表一致；
- `NOTICE.md` 的修改清单覆盖本次改动新增/删除的子系统；
- `PRIVACY.md` 的网络目的地表与 `AndroidManifest.xml` 权限表一致；
- 文档里不再出现已删除的路径（`docs/`、`mkdocs.yml`、`server/`、`fastlane/`、`assets/webui/`）；
- 文档里不再出现已废弃的包名 `com.newoether.agora`（来源说明除外）；应用名为 `Jnna Chat`，
  不得虚构或引入其他曾用名；
- 代码块中的命令可直接执行，路径与实际产物一致。
