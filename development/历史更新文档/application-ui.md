# 应用界面契约（Application UI）

状态：现行契约，2026-11-17 起适用于 Jnna Chat 0.5.0。
范围：不归消息生成、引用或导入导出管的**应用级**界面行为。

> 上游版本中描述 MCP 页面、任务/自动化、沙箱、WebUI、评分与崩溃提交的章节已随对应功能一并删除。
> 本文件只描述当前仍然存在的界面。

## 1. 所有权

| 关注点 | 所有者 |
|---|---|
| 会话页根布局、侧边栏、覆盖层 | `ui/chat/ChatApp.kt` |
| 输入框外壳与内边距 | `ui/chat/bottombar/ChatComposerSurface.kt` |
| 输入框内容布局（文本区、控件行） | `ui/chat/bottombar/ChatComposerLayout.kt` |
| 模型胶囊、能力开关 | `ui/chat/bottombar/ChatBottomBarComponents.kt` |
| 思考档位卡片与粒子滑块 | `ui/common/ThinkingEffortCard.kt`、`ThinkingParticleSlider.kt` |
| 侧边栏列表与日期分组 | `ui/chat/ChatDrawerContent.kt`、`DrawerDateGroups.kt` |
| 设置页容器 | `ui/settings/SettingsScaffold.kt`、`SettingsScreen.kt` |
| 玻璃与背景 | `ui/theme/GlassDesign.kt` |
| 动效策略 | `ui/motion/`（`LocalAgoraMotionPolicy`） |
| 引导流程 | `ui/onboarding/WelcomeScreen.kt`、`OnboardingHeroes.kt` |

尺寸与圆角在本文件与上述文件里各只有一处定义。复制常量、为单个页面另写一套动画，都属于违约。

## 2. 动效

- 所有空间过渡与连续动画先问 `LocalAgoraMotionPolicy`：系统开启「移除动画」时不做位移与连续粒子，
  只保留 ≤120ms 的淡入。
- 同一布局槽内的状态变化用 250ms 交叉淡入；跨页面用 `SettingsAnimations.kt` 的共享过渡。
- 动效不得阻塞输入：任何动画进行中，输入框必须保持可聚焦、可输入、可发送。
- 不在组合阶段写入动画状态（那是「输出取决于何时被组合」的经典错误）；动画状态一律由
  `LaunchedEffect` / `Animatable` / `withFrameNanos` 推进。
- 连续动画（粒子、背景漂移）必须在离开组合或不可见时停止；粒子相位只能在 `draw` 阶段读取，
  不得触发重组。

## 3. 引导流程

- 页面顺序：欢迎 → 自带密钥 → 提供商 → API Key → 模型 → 自动备份 → 完成。
- 欢迎页与「自带密钥」页由 `OnboardingHeroes.kt` **用代码绘制**：
  `JnnaWordmarkHero` 以 Serif Italic 书写字标并带笔尖光晕，`KeyOrbitHero` 为中心 J 徽标 + 三个品牌芯片轨道。
  上游的内置 MP4 不再使用，也不得为了省事重新引入视频资源。
- 提供商页列出的内置项为 **DeepSeek**；随后是 OpenAI 兼容预设（通义千问、Kimi、智谱 GLM、豆包）与
  预设派生的提供商记录。0.5.1 起没有「自建任意自定义端点」入口。
- 选中预设即在后台创建对应自定义提供商（baseUrl + OpenAI 协议 + 思考方言），下一页只要求填 Key。
- 每一步都只有一个主操作；返回不丢失已填内容。

## 4. 会话页

### 4.1 标题与顶栏

- 会话页不套 `Scaffold`：顶栏与消息列表是同一个 `Box` 的兄弟，**顶栏最后绘制**，所以它压在滚动内容之上。
  顶栏的三个高度常量集中在 `ChatTopBar.kt`（`ChatTopBarScrimHeight` / `ChatTopBarContentHeight` /
  `ChatMessagesTopInset`），页面侧只引用常量，不再写字面量。
- 顶栏标题胶囊显示当前会话标题；过长时省略，不换行、不挤压右侧按钮。
- 新建会话状态下顶栏显示应用名，不显示空标题。

### 4.2 消息列表

- 只渲染当前分支路径；分支切换不重建整棵树。
- 助手消息的操作行为：复制、重新生成、分支、分享，外加可选的 AI 提示。
- **AI 提示**（`ai_disclaimer_inline`）只出现在每第 4 条模型回复上，并且只在回答**结束**后随操作行一起淡入；
  流式过程中不出现，也不得进入正文区域或改变正文行高。
- 思考块默认收起，标题显示实际耗时或档位；展开后与正文同宽，不额外套一层卡片。

### 4.3 侧边栏

- 会话按 **今日 / 昨日 / 近七天 / 近一月 / 更早** 分组，置顶会话单独成组排在最前。
- 分组按**日历天**计算（`java.time`），不是按小时差；缺时间戳的旧数据落入「更早」，不得丢弃。
- 设置按钮位于**右下角**，整行右对齐；单右手拇指可达是这条布局的唯一理由。
- 侧边栏自身不额外加窗口内边距：`windowInsets = WindowInsets(0,0,0,0)` + `statusBarsPadding()`。
- 列表顶部时下拉不触发刷新；滚动位置在切换会话后保留。

## 5. 输入框

**「+」功能抽屉速览**：控制行从左到右是模型、思考、联网、上下文环、加号、发送；三个能力图标紧贴模型。
上下文环只报占用，点击打开**上下文明细悬浮窗**（精确 token 看板），不再进抽屉。抽屉是微信输入法式的全宽贴底
半透明磨砂面板，只有**一页**三带：相机/照片/视频/文件四格，一道分隔线，下面是**两列动作网格**（上下文压缩、高级，
以及按可用性出现的服务层级、代码执行、Shell、低上下文模式）；单数动作占满整行，不留半格空洞。
打开抽屉会收键盘并清焦点，抽屉高度随内容、四边内边距相同；再点加号、点抽屉外、按系统返回、点顶部把手或点输入框都能关闭。
抽屉展开时聊天正文做 18dp 背景模糊（API 31+ 且液态玻璃开启）。覆盖层（对话框、底部弹层、菜单、设置卡片）统一半透明磨砂，
页面背景与未选中导航项保持原有透明。

- 输入区高度上限为**窗口高度的 1/3**，超出后在框内滚动；不存在「展开全部」全屏模式。
- 输入框只画**一块**玻璃面板：`ChatComposerSurface` 负责外框与内边距，
  `ChatComposerLayout` 与控件组不再各自铺底色（双层卡片属于违约）。
- 内边距使用 `WindowInsets.navigationBars.union(WindowInsets.ime)` 单次计算；
  禁止 `navigationBarsPadding()` 与 `imePadding()` 串联（IME inset 已包含导航栏）。
- 聊天正文区域（消息列表、回底按钮、覆盖层）用 `Modifier.imePadding()` 直接吃掉键盘 inset，
  键盘升起时列表整体收缩，旧消息不会被盖住；禁止在 `ChatApp` 里量化 inset 或用逐帧滚动补偿。
- **控制行**：模型胶囊、思考、联网、上下文环靠左成组，加号与发送靠右，行高 38dp，模型胶囊 32dp。
  三个能力图标必须紧跟模型胶囊，不得被推到发送一侧。思考与联网只表达状态（开启为主题色、
  关闭为 `onSurfaceVariant`），点思考在输入框内联展开档位卡。
- **上下文环**只表达占用，不再自带弹层：点击后打开 `ContextBreakdownOverlay`（同窗口浮层），
  里面是精确 token 数、一位小数百分比、完整五行图例与自动压缩阈值。
- **功能抽屉**（`ComposerFunctionDrawer.kt`）是微信输入法式的抽屉，不是浮层卡片：全宽、贴底、
  玻璃材质、顶部圆角；打开时立即收起键盘并清焦点，展开期间只消费导航栏 inset（不再读旧 IME
  inset），高度随内容自适应。点加号、点抽屉外任意位置、点输入框、点顶部把手或按系统返回都能关闭。
  点抽屉外的遮罩（`FunctionDrawerDismissScrim`）**只在抽屉展开时存在**：它是全屏可点击层，
  收起态若仍留在组合树里就是全屏最高命中目标，会吃掉顶栏（左侧菜单、右侧加号与「更多」）的
  点击和消息列表的滑动；它的 `BackHandler` 同样按可见性开关，否则会抢走系统返回。
  抽屉只有**一页**，三条带自上而下、间距统一：抓握条、相机/照片/视频/文件四格（56dp 方块、18dp 圆角）、
  一道 hairline 分隔线，然后是**两列动作网格**（每格 `heightIn(min = 44dp)`、14dp 圆角）：
  上下文压缩、高级，以及按可用性出现的服务层级、代码执行、Shell、低上下文模式。
  网格按 `chunked(2)` 铺排，单数动作占满整行（`weight(2f)`），所以左右永远填满、不会出现半边空白；
  面板四边内边距相同（14dp），上下空白对称。token 看板已移出抽屉：它需要整行图例的宽度，
  放在抽屉里只会把动作挤到第二页。
  抽屉由聊天页渲染（`ComposerDrawerHost`），附件启动器仍归输入框所有，
  通过 `ComposerAttachmentActions` 这层桥接调用。打开抽屉时聊天正文做 18dp 背景模糊
  （API 31+、液态玻璃开启），抽屉自身是半透明磨砂板，背后的文字不再干扰阅读。
  侧边栏打开时则是 22dp 背景模糊。
- 联网开关只在当前模型支持服务端搜索时可用；不可用时置灰并给出原因，不做静默降级。
- 联网开关状态常驻：每次切换同时写入全局默认（`DEEPSEEK_WEB_SEARCH_STICKY`）。没有自己取值的会话
  ——尤其是下一个新窗口——沿用这个状态，而不是回到「关」；会话一旦有显式取值，仍以会话为准。
- 深度思考胶囊显示当前档位（如「中」），点击关闭卡片并在输入框内**内联展开**档位卡；
  档位卡不使用 `DropdownMenu`（focusable popup 会收起键盘），拖动滑块即视为开启思考。
- 所有下拉菜单（顶栏「更多」、模型选择、设置页各选择器、本卡片）统一由 `AgoraDropdownMenu`
  绘制玻璃底；弹出窗口透明，菜单底片用 `THICK` 档，背后的实时文字被压暗而不是穿透。
  **菜单是 `PopupProperties(focusable = false)` 的非聚焦弹窗**：focusable popup 会抢走窗口焦点，
  Android 随即收起输入法——原来键盘开着点「更多」就把键盘顶掉了。非聚焦弹窗仍需能返回关闭，
  所以 `AgoraDropdownMenu` 在展开时挂 `BackHandler`。玻璃开启时 `tonalElevation` 强制归零。
  **菜单底板用不透明感更强的磨砂**（`surface` 92% 底 + `GlassWeight.THICK`，仍走 `liquid = false`）：
  Material 的菜单表面在容器之上还会画一块**直角矩形底板**，玻璃一旦半透明它就从圆角面板里透出来，
  变成「菜单里还套一个方块」。同色近实心底能把它完全吃掉；只调 `tonalElevation` 或容器色都去不掉。
- 侧栏「新对话」是**着色玻璃胶囊**（`DrawerNewChatButton`）：26% primary 淡膜 + primary 图标 +
  `fill = false` 的玻璃肩线 + 按下回弹，不再是实心主色块。抽屉是一整块材质，实心块会像贴上去的外来物。
  它被单独拆成一个文件，是为了守住 800 行源码上限。
- **所有对话框统一走 `AgoraDialog`**（`ui/theme/DialogGlass.kt`），不要再用 Material 的 `AlertDialog`：
  槽位签名一致（`title` / `text` / `confirmButton` / `dismissButton` / `icon` / `properties`），
  外壳自带窗口模糊、28dp 玻璃卡、缩放入场与 24dp 内边距。调用点**不要**再传 `modifier = Modifier.agoraDialogGlass()`。
- **弹窗/弹层走液态玻璃的 `FROST` 底面**：`backdrop = true` 且窗口内没有壁纸切片时自动切到厚磨砂
  （暗 93/86、亮 94/88），再按窗口是否真的模糊了背后减 `0.14`。减薄的前提是**模糊真的生效**，
  否则就是聊天文字透上来——两者必须成对出现。
- **跨窗口模糊**：对话框用 `rememberCrossWindowBlur()`（必须在 `Dialog` 内容里调用），
  弹层用内容里的 `SheetBackdropBlur()` + 调用方的 `rememberCrossWindowBlurSupport()`（预估密度），
  菜单用 `PopupBackdropBlur()`。窗口查找走 `findDialogWindow(view)`：
  Compose 的 `DialogLayout` **自己**就是 `DialogWindowProvider`，`LocalView.current.parent` 恒为 null。
  半径必须直接写 `window.attributes` 并在首帧后再写一次，`setBackgroundBlurRadius()` 在 show 之后是空操作。
- 底部弹层统一走 `AgoraModalBottomSheet`（自带透明容器、edge-to-edge、去系统暗化、模糊）；
  若只写 `containerColor = Color.Transparent` 而不挂材质，整块背景就是纯透明。
- `ContextBreakdownOverlay` **不是 `AlertDialog`**：它和消息列表、输入框在同一个窗口里（铺一层 28% 遮罩 +
  居中玻璃卡），所以键盘开着点上下文环，键盘不会被收走；卡片用 `imePadding()` 在键盘上方居中。
- 设置页覆盖式卡片（`CardSurface`、双栏分类卡、事件卡）也用 `GlassWeight.PANEL` 半透明磨砂底；
  页面背景与未选中导航项保持原有透明，不把「该透的空隙」填成色块。
- 输入框底部不再放免责声明；该提示只出现在消息操作行与设置页页脚。

## 6. 设置页

- 首页分组固定为：服务（提供商、模型）、响应（提示词、生成、上下文、标题生成）、
  多模态（语音转写）、记忆与数据（数据管理）、外观与语言、关于；开发者分组仅在解锁后出现。
- 标题栏为垂直渐变，不使用实心色条；分组容器透明，条目各自一块玻璃面板。
- 设置页字级：页面标题 `headlineMedium`（28sp）+ Bold；分组标题 `titleMedium`（16sp）+ Bold +
  `onSurface`。**分组标题不要用 primary 或 labelLarge**——那会让每个分组看起来像链接，整页失去层级。
  单栏与双栏两条渲染路径必须同步改（`SettingsTwoPane` 里有两处）。
- 宽屏（≥ 双栏阈值）使用 `SettingsTwoPane`，左列分类、右列内容；窄屏使用单列下钻，
  返回键先回到分类首页再退出设置。
- 关于页包含：应用名与版本、致谢与来源（原作者、原仓库、GPL-3.0 全文、修改说明）、开源许可、链接。
  **不包含**检查更新、评分、崩溃上传入口。
- 设置首页 `LazyColumn` 尾部固定一行 `ai_disclaimer_settings`，居中、12sp、45% 透明度。

## 7. 玻璃与背景

- `Modifier.glassSurface(shape, weight, fallbackColor, tint, liquid, interactive, backdrop, fill, behindBlurred)`
  是唯一玻璃实现。玻璃关闭时必须回退为不透明 `fallbackColor`，不得留下半透明空洞。
- **`.glassSurface()` 必须接在调用方的修饰符之后**（`glassSurface` 内部是 `this.then(pane)`）。
  它的渲染器返回的是一条独立链，直接 `return` 会吃掉调用点的 `fillMaxWidth` / `padding`，且不报错。
- **亮暗同源**：材质表只有一列暗色数值，亮色 = 暗色 − `LIGHT_THINNER`(0.14)。不要再单独调亮色，
  那正是"修好一边另一边必坏"的根源。
- **`refract = true`**：设置卡片/导航列这类"浮在壁纸上但不在活文字上"的面板用它——有壁纸就折射，
  没有就留在 AMBIENT，**不会**退化成厚磨砂。没有它，设置页透出的是清晰壁纸 + 白纱 = 亚克力的观感。
- **所有数值只在 `ui/theme/GlassMaterial.kt` 里改**：三种底面（`REFRACT` / `AMBIENT` / `FROST`）×
  四档 × 亮暗。底面由 `backdrop` 推导（`backdrop = true` 且无壁纸 → `FROST`；`backdrop = false` → `AMBIENT`），
  调用点不再自己决定透明度。`FROST` 在窗口已模糊时整列减 0.14。
- 材质构成：着色膜 + 顶部 22dp 镜面辉光 + 底部 18dp 弧面阴影 + 三层边缘
  （4dp 软斜面 / 1.2dp 高亮肩线 / 2dp 暗下缘）。肩线亮度按档位（`rimStrength`），THICK 最亮。
- 消息气泡使用 `GlassWeight.CONTENT`，且**不采样背景切片**（`backdrop = false`）——气泡随列表滚动，
  逐帧对齐切片会把滚动吃掉；设置分组同理，其背后是本就柔和的动态色彩光晕。
- 液态玻璃**默认开启**（`LIQUID_GLASS_ENABLED ?: true`）。关掉时走磨砂（acrylic）路径，
  那套数值在 `acrylicAlphas()`，**不要和液态的表互相借用**。
- 只有固定在屏幕上的聊天 chrome（输入框、顶栏、侧边栏）在存在聊天壁纸时采样模糊切片；
  切片按窗口坐标对齐，并做 2.5% 放大以模拟曲面玻璃的折射。
- **设置页复用同一张聊天壁纸作为 backdrop**（`SettingsScreen` 在 `chatBackgroundPath` 非空时画
  `ChatBackground`，否则退回 `AmbientOrSolidBackground` 光晕）：分组、卡片、双栏导航因此能采样真实切片，
  液体玻璃在设置里也成立；文字一律落在 `PANEL` 玻璃卡上，不直接压在图面上。
- 按压反馈统一走 iOS 式下沉（`ui/motion/IosPress.kt`）：行与卡片 `iosClickable` / `optionClickable`
  0.965，下拉菜单项与图标按钮 `pressFeedback` 0.965，发送键 0.92。缩放只作用在 `graphicsLayer`，
  不得改布局（列表行下沉不能触发重排）。水波纹保留，它是平台契约与可访问性反馈。
- 「减少动态效果」下保留静止材质（着色、边缘、辉光、切片），只去掉按压回弹与弹窗缩放入场。
- 聊天背景支持相册选图与压暗；背景关闭时使用主题纯色。背景图不得影响文字对比度：
  正文区域必须保证可读性，必要时由压暗层而非文字颜色来补偿。
- 气泡样式（有/无气泡）由 `MessageBubbleStyle` 统一开关，两种样式共用同一套间距与操作行位置。
- 消息列表是 `Arrangement.Top`：短对话从顶栏下方往下长，像文档一样**顶格**。
  上一版曾改成贴底（`Arrangement.Bottom`），主人明确要求改回顶格；长对话两者表现一致。

## 8. 文案与本地化

- 所有用户可见文案走 `strings.xml`；英文标题使用句首大写，中文不加句末句号。
- 界面语言 12 种；新增文案至少补齐 `values` 与 `values-zh`，其余语言缺失时回退英文。
- AI 提示文案：输入框不再出现；消息行用 `ai_disclaimer_inline`，设置页用 `ai_disclaimer_settings`。

## 9. 验证

- 深色/浅色、玻璃开/关、有无气泡、12 种语言下各页不溢出、不重叠、不出现空面板。
- 键盘弹出与收起过程中，输入框不抖动、不重复抬升，列表不被顶飞。
- 键盘弹起时列表视口从底部收缩：若用户原本在读末尾，必须重新贴住底部，最新一条不能被输入法盖住。
  新对话页的欢迎语按**当前剩余高度**居中（含 `imePadding()`），键盘弹起后不得被输入框或屏幕边缘切掉。
- 系统「移除动画」开启时，所有页面仍可完整操作。
- 120Hz 设备上滚动列表与拖动思考滑块无可见撕裂或掉帧。
- 屏幕阅读器可读出模型胶囊、能力开关状态、思考档位与操作按钮。
