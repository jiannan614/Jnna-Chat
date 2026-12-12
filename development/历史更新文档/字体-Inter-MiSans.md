# 应用字体：Inter + MiSans 合并方案

日期：2026-11-26（交办 #42）
适用：Android 客户端默认字体（`fontPreference = "app_default"`）

## 一、结论

应用默认字体是 **Inter（拉丁/数字）+ MiSans（中文）**，每个字重合并成一个文件：

| 资源 | 字重 | 大小 |
|---|---|---|
| `res/font/jnna_sans_regular.ttf` | 400 Normal | ~1.8 MB |
| `res/font/jnna_sans_medium.ttf` | 500 Medium | ~1.8 MB |
| `res/font/jnna_sans_semibold.ttf` | 600 SemiBold | ~1.8 MB |
| `res/font/jnna_sans_bold.ttf` | 700 Bold | ~1.8 MB |

代码入口：`ui/theme/Type.kt` 的 `InterMiSansFamily`，`Theme.kt` 的
`effectiveFontFamily()`（`system` / `custom` 仍是用户可选项）。

## 二、为什么合并而不是 fallback 链

Compose 的 `FontFamily` **没有逐字符 fallback**：`FontListFontFamily` 只按
weight/style 匹配，一段文本最终解析到单一 family；缺字形时走 Android 系统 fallback，
无法指定第二个自定义字体。所以"英文 Inter、中文 MiSans"只能在**文件层面合并**：
一个文件、一张 cmap，拉丁码位映射到 Inter 字形，汉字/全角标点映射到 MiSans 字形。

可变字体也不行：Inter VF 与 MiSans VF 无法逐字重组合。

## 三、字体来源与许可

| 字体 | 来源 | 许可 |
|---|---|---|
| Inter | <https://github.com/rsms/inter>（rsms/inter，v4.x 静态 TTF；或 `@expo-google-fonts/inter` npm 包的 `Inter_400Regular.ttf` 等） | SIL OFL 1.1，可商用可嵌入 |
| MiSans | <https://hyperos.mi.com/font/download> 下载 `MiSans.zip`（227 MB，含 10 字重 ttf/otf + VF） | 小米官方"免费商用"，见其许可文件 |

`MiSans.zip` 里用 `MiSans/ttf/MiSans-{Regular,Medium,Semibold,Bold}.ttf`（不要 otf——合并要求
两边同为 glyf 轮廓）。

### 许可合规（必读）

《MiSans 字体知识产权许可协议》的关键约束与我们的对应：

| 协议条款 | 我们的处理 |
|---|---|
| 第 2.1 条：**在软件中特别注明使用了 MiSans 字体** | `NOTICE.md` 第 5 节"字体使用声明"列明；字体文件 `name` 表 ID 0/13/14 带版权与许可说明 |
| 第 4 条：任何字体副本中**保留版权声明与本协议** | `name` 表 ID 0 = 小米版权原文 + Inter 版权；ID 13 = 双许可说明；ID 14 = OFL 链接 |
| 不得对字体做**外观上的更改** | 只做 GB2312 子集化（删字形）与 cmap 合并，**未改任何字形轮廓**；子集化属于官方 FAQ 允许的"嵌入式字体"用法 |
| 不得单独再分发字体文件 | 字体只随应用 APK 分发，不作为独立字体包提供 |

**禁止事项**：不要"修字形"（改 outline/度量以对齐基线），不要生成改名字体家族对外发布。
如果未来要换更大字符集，重新跑脚本并通过契约测试即可。

## 四、可复现的构建流程

脚本：`scripts/build-app-font.py`（依赖 `fonttools` + `brotli`：`pip install fonttools`）。

```
python scripts/build-app-font.py <解压出的 Inter ttf 目录> <MiSans/ttf 目录>
```

每个字重的处理：

1. **统一 em 坐标系**：Inter 是 2048 upem，MiSans 是 1000——`scale_upem` 把 Inter 缩到 1000。
   不缩直接合并，字形会差 2 倍大小。
2. **子集化 MiSans 到 GB2312**（6763 汉字 + 符号区 + 少量常用标点）：全量 CJK 每字重
   7–8 MB，子集后 ~1.8 MB。ASCII/拉丁**不放进 MiSans 子集**，由 Inter 承担，合并时无码位冲突。
3. **裁表 + 重写 `post`**：两个字体的 `STAT`、`post` 名字表、OS/2 光学尺寸字段不一致时，
   fontTools 的 merger 会在 `mergeObjects` 抛 `NotImplemented` 比较错误。两边只保留渲染核心表
   （cmap/glyf/head/hhea/hmtx/loca/maxp/name/OS-2），`post` 重写为 format 3.0（无字形名）。
4. **merge**，随后写 name / OS/2 / head（family `Inter MiSans`、正确的 `usWeightClass`、
   `fsSelection` bold/regular 位）。

**已知取舍**：GSUB/GPOS 被裁掉——没有英文 kerning 和连字（16sp UI 文本下影响很小）；
GB2312 之外的生僻字走系统字体 fallback（不会乱码，只是字形来自系统）。

## 五、契约测试

`app/src/test/java/uk/jnna/chat/ui/theme/InterMiSansFontSourceContractTest.kt`：

- `Type.kt` 必须声明 `InterMiSansFamily` 且恰好引用四个 `R.font.jnna_sans_*`；
- `res/font` 里的 `jnna_sans_*` 恰好是四个文件，每个**大小在 1.0–2.6 MB**（防全量 CJK 字体误入）；
- 不允许残留 `mioutfit_*` 资源或 `mioutfit_variable` 引用（旧 20 MB Outfit 可变字体已退役）。

## 六、UI 字号规则（用户与助手）

同一字族，**只靠字号区分声音**（主人要求"字体不能改，否则违和"）：

| 层 | 字号 / 行高 | 用在哪 |
|---|---|---|
| 助手正文 `ChatType.body` | 16 / 24 | markdown 正文（阅读主体） |
| 用户消息 `ChatType.userBody` | **14 / 21** | 用户气泡正文（紧凑，像一句插话） |

改字号不要动 family：任何"给用户消息换字体"的方案都会破坏统一感。

## 七、体积账

旧方案：`mioutfit_variable.ttf` 单文件 **20.2 MB**（可变字体 5 档）。
新方案：4 × 1.8 MB ≈ **7.2 MB**。APK 因此净减约 13 MB。
