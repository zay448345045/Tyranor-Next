# App 页面与公共组件规范

新增或修改 App 页面、公共组件、弹窗或相关资源时，按对应场景查阅本文件。窗口与反馈的运行规则见[界面动效与窗口规范](ui-motion.md)，主题与材质规则见[主题色与材质规范](ui-theme.md)。

## 页面顶部栏统一规范

一级页面（导航对应的首页 / 游戏 / 引擎 / 工具 / 设置；关闭「显示首页」后为后四个）使用 `com.tyranor.next.ui.common.AppTopBar`；
二级页面使用 `com.tyranor.next.ui.common.AppSecondaryTopBar`（加粗返回箭头 + 标题，可保留右侧操作）。
禁止页面手写顶栏结构；二级占位页可复用 `PlaceholderPage`。

### 0. 统一入口（AppTopBar / AppSecondaryTopBar）

- 一级页面调用 `AppTopBar(title, ...)`，二级页面调用 `AppSecondaryTopBar(title, ...)`；两者共用状态栏留白、64dp 标题行和附加区布局。
- 参数约定：
  - Material 页面（默认）：不传 `background`/`contentColor`，组件默认 `Color.Transparent` / `PageTextColor`。
  - Miuix 风格页面（设置类 MiuixScaffold 的 `topBar` 槽）：传 `background = Color.Transparent`（顶部栏背景恒为透明，交由根部背景层——`MiuixTheme.colorScheme.background` 实为 `PageGrey`，传它会盖住玻璃/根部背景）、`contentColor = PageTextColor`，并设 `contentWindowInsets = WindowInsets(0.dp)`。
  - 需要按页面背景取文字色的页面：保持 `background = Color.Transparent`，传 `contentColor = TextColor`，背景仍由页面根层提供。
  - 右侧图标用 `trailing` 槽传入 `TopBarIcon`；标题下方的折叠内容（如游戏页搜索框）用 `underTitle` 槽。
- 新页面/组件禁止再书写「背景层 + statusBarsPadding + 64dp + titleLarge Bold」结构。

### 1. 结构

- 顶部栏由公共组件内部使用 **Column + Row**，页面不自行使用 Material3 `TopAppBar` 替代；Miuix 页面壳按下文约定接入。

- 页面由外层 `Column` 组装为「顶部栏 → 正文内容」，Material 页与 Miuix 页均保持上下分离布局；Miuix 页由透明 `MiuixScaffold` 的 `topBar` 槽承载对应层级的公共顶栏，正文位于顶栏下方，不启用顶栏模糊叠层。

- 新增页面时：页面主体内容放入 `Column` 的正文区域即可，顶部栏保持相同。

- 顶部栏下方禁止放置页面说明/描述文案；正文区域应直接展示该页面的实际内容或列表。

- 一级顶部栏不放返回按钮；二级顶部栏内置无底色的加粗返回箭头（24dp 图标、48dp 触控区），触控区距标题 9dp，图标用 drawable，颜色跟随标题的 `contentColor`（默认 `PageTextColor`）。按钮通过宿主 `OnBackPressedDispatcher` 触发系统返回，复用页面的返回处理与退出转场，无需页面传回调。

### 2. 高度

- 标题区高度固定为 **64dp**。

- 顶部栏整体无需在 64dp 之外再叠加额外高度。

### 3. 标题

- 标题**居左**，水平内边距 `horizontal = 16.dp`，纵向居中。

- 标题字号使用 `MaterialTheme.typography.titleLarge`。

- 标题**必须加粗**：`fontWeight = FontWeight.Bold`。

### 4. 背景色

- 顶部栏背景**恒为透明**（`AppTopBar` 默认 `Color.Transparent`），露出页面根部背景层：默认外观风格为纯色底（`PageGrey`）+ 可关闭的主题色背景粒子（气泡上升 / 按键瀑布，`theme/DefaultPageBackground.kt`，气泡上升约 30fps，按键瀑布随显示帧更新，两者均只在绘制阶段更新，系统关闭动画时静止），复古玻璃为玻璃页面渐变，白雾玻璃为模糊图片底图。标题与二级页返回图标默认使用 `PageTextColor`，右侧操作图标取色见[顶部栏图标按钮](#7-顶部栏图标按钮)（白雾玻璃为近白；Miuix 页须显式传入，不能依赖 `MiuixTheme.colorScheme.onBackground` 的深色卡片文字槽）。
- 页面根容器（`MiuixScaffold(containerColor = …)`、页面级 Box）同样**不得铺不透明背景色**（一律 `Color.Transparent`），背景由根部背景层负责；否则会把根部背景整片盖掉。

- **玻璃系外观风格（复古玻璃 / 白雾玻璃）**：页面背景透明，顶栏保持透明（露出渐变/图片/色斑与环境光）。
  因此**页面内容必须整体垫在顶栏下方**（用持久 `Modifier.padding(top = 顶栏高度)`，而不是滚动区的
  `contentPadding`），否则滚动内容会从顶栏下方穿过与标题重叠。设置类页面（MiuixScaffold）的
  `innerPadding` 顶部值一律加到列表 modifier 上，`contentPadding` 只保留额外的间距。

- 禁止使用主题色 `primary` 作为顶部栏背景。

### 5. 状态栏

- 状态栏必须是**透明沉浸式**，经 `enableEdgeToEdge` 配置，顶部栏的
  页面背景色向上延伸覆盖状态栏区域。

- 状态栏和导航栏图标跟随实际外观。浅色背景使用深色图标（`SystemBarStyle.light`），深色与玻璃风格使用浅色图标（`SystemBarStyle.dark`）。独立窗口由 `AppScreenActivity` 设置图标颜色，同窗口二级页沿用 `MainActivity` 的系统栏。

- 顶部栏需使用 `Modifier.statusBarsPadding()`，使标题内容避开状态栏但背景色连续延伸。

- 不要自行给状态栏设置非透明背景色。

### 6. 位置顺序

```
Column(fillMaxSize)                                // 页面根
├── AppTopBar(background = Color.Transparent)       // 根背景透出；内部管理状态栏留白
│   └── Row(height 64dp, padding horizontal 16dp)    // 标题与 TopBarIcon
└── 正文内容
```

> 设置类页面若使用 `MiuixScaffold`，`containerColor` 取 `Color.Transparent`（背景由根部背景层绘制）；`topBar` 槽调用对应层级的公共顶栏，并设 `contentWindowInsets = WindowInsets(0.dp)`，不要自行重写顶栏结构。

### 7. 顶部栏图标按钮

- 顶部栏右侧图标按钮**必须使用公共组件** `com.tyranor.next.ui.common.TopBarIcon`（排版规范对齐游戏页顶部栏），**禁止**自行用 `IconButton`/`Icon` 拼装。

- 组件排版：`Image` 渲染 + `size(34.dp)` 触控区 + `clip(RoundedCornerShape(6.dp))` 圆角 + `clickable` + `padding(4.dp)` 内边距，并 `ColorFilter.tint` 主题色；组件左侧自带 `padding(start = 2.dp)`，保证相邻图标之间留白统一。

- `tint` 由调用方传入当前主题色：Material 页面传 `MaterialTheme.colorScheme.primary`，Miuix 页面传 `MiuixTheme.colorScheme.primary`。

- 顶部栏图标一律使用 drawable 资源（`R.drawable.ic_*`）；需要新图标时在 `res/drawable` 新建资源（PNG 或 vector XML），禁止直接用 `Icons.*` 矢量图标充当顶部栏按钮。

### 8. 明文豁免

- **明文豁免（按键方案布局编辑器）**：`ui/settings/PadLayoutEditScreen.kt`（`PadLayoutEditActivity`）**不设顶部栏**，编辑画布占满全屏（含系统栏区域）——为有意设计，不受本节 0–7 条约束。理由：该页的核心契约是与游戏内按键层**同视口**（按钮位置按视口归一化存储，横竖屏按比例重映射），顶栏会压缩画布高度、使「所见即所得」失效。操作方式与退出方式由进屏 Toast 说明，保存经编辑面板内的「保存」触发，退出走系统返回键。**该豁免仅限本页**，其余页面一律使用对应层级的公共顶栏，不得援引。
- **同一豁免的延伸（该页复用 engine 原生编辑 UI）**：本页把 engine 侧的原生按键层与编辑面板（`com.core.input.VirtualPadView` / `VirtualPadEditPanel`，由 core 门面 `PadEditorHost` 提供 `rootView`）整体当作画布，因此**该页内的自绘弹窗与文字尺寸**同样随本页豁免应用统一弹窗材质、圆角与两档排版（面板为深色卡片、随游戏画面同视口呈现，见 `VirtualPadEditPanel.showDarkDialog`）。延伸豁免**同样仅限本页与游戏内按键层**：设置域的其它弹窗（`AppAlertDialog`）必须照常遵守弹窗点击反馈、动态面板取色与 `AppComponentShape` 规范。**理由修正**：该页 Activity 固定 `sensorLandscape`（见 `AndroidManifest.xml`），编辑器本身不经历横竖屏切换；「横竖屏按比例重映射」描述的是**游戏内**按键层的行为。

***

## 提示条圆角与标准弹窗

- **圆角豁免（应用内提示条）**：`ui/common/notice/NoticeHost.kt` 的「灵动岛」胶囊（`NoticeSurface`）使用 `CircleShape`（圆角 = 半高，随尺寸从「岛」长成内容大小时始终是完整胶囊），为该提示既定形态，有意设计；该豁免仅限该组件，其余组件不得援引。

- 标准应用弹窗使用 `AppAlertDialog`（全屏封面搜索与裁剪等专用窗口见[界面动效与窗口规范](ui-motion.md)），背景由动态主题常量决定、圆角统一取 `AppComponentShape`：默认浅色通常为白底，深色模式使用 `NavWhite`，玻璃风格使用对应面板材质；不得写死白色或圆角数值。原生按键编辑器的明文豁免仍仅限该页与游戏内按键层。

## 页面内容文字尺寸规范

页面内容（顶部栏除外）只允许使用**两种**文字尺寸，与引擎设置页保持一致：

1. `MaterialTheme.typography.titleMedium`（大字号，15sp，在 `theme/Type.kt` 中全局覆盖，Material 默认 16sp）—— 卡片头、对话框标题、列表项主标题（可加粗）。
2. `MaterialTheme.typography.bodyMedium` —— 正文、行值、辅助描述、按钮文字、空态/错误提示。

- **禁止**使用 `bodySmall` / `bodyLarge` / `labelMedium` / `labelLarge` / `headlineMedium` / `headlineSmall` 等其它排版尺寸。

- 存量组件例外：`AppNavItem` 内部摘要及其行尾 `trailingText` 当前使用 `bodySmall`，仅限该共享组件既有实现；页面不得据此新增第三档字号。

- Miuix preference 组件标题默认用 `headline1`(17sp)，已在 `MiuixSettingsTheme` 中全局覆盖为 15sp（`defaultTextStyles(headline1 = TextStyle(fontSize = 15.sp))`），使其严格落入两档并匹配 `titleMedium`；不要自行在单行上改字号。

- 顶部栏标题不受此限制，仍用 `MaterialTheme.typography.titleLarge` Bold。

- **明文豁免**：分享页署名与印文弹窗的字符计数是输入框附注，保留 `ShareTextEditDialog` 已调好的 `bodySmall`。弹窗正文、输入框和按钮仍遵循两档制。

- **明文豁免**：首页快捷启动卡（`ui/home/HomeScreen.kt` 的 QuickLaunchCard）以封面模糊图 + 黑色压暗遮罩为背景、白色文字展示，卡片内游戏名使用 `MaterialTheme.typography.titleLarge` Bold、引擎名使用 `MaterialTheme.typography.headlineSmall` Bold，均不受两档制限制；该卡片其余文字仍遵循两档制。

- **明文豁免**：工具页置顶横幅入口卡（`ui/common/BannerEntryCard.kt`）以标题为视觉重心，标题使用 `MaterialTheme.typography.titleLarge` Bold；标题下方的状态文案（发现模块数量）与摘要仍为 `bodyMedium`，其余正文仍遵循两档制。

- **明文豁免**：游戏页卡片左上角的引擎类型角标（`ui/game/GameScreen.kt` 的 `GameCoverEngineBadge`，`GameCard` 与 `UniformGameCard` 共用，仅覆盖在封面上）使用 `MaterialTheme.typography.labelSmall`（11sp）——角标属封面上的小型标注，按两档制会过大；仅此一处豁免，其余正文仍遵循两档制。角标底色/文字色为**固定样式**（`theme/Color.kt` 的 `CoverBadgeBackground` / `CoverBadgeText`：半透明黑底 + 白字），**不随主题色与外观模式变化**。

- **明文豁免**：游戏页瀑布流卡片（`ui/game/GameScreen.kt` 的 `GameCard`）标题在 `bodyMedium` 基础上缩小 2sp（12sp），以兼顾高列数下的窄卡片；仅此一处豁免，其余正文仍遵循两档制。

- **明文豁免**：游戏页「书架」的 `ShelfSpine` 宋体书名用 `labelSmall`（11sp，行高 13sp）；`ShelfCoverPlaceholder` 以 150dp 宽封面上的 `bodyMedium` 为基准等比取字号，飞行与落位交接时维持相对尺寸和不透明度。翻开的书保留书脊、页眉、索引编号、空态标注、`ShelfBookFramedCover` 的引擎题签、`ShelfBookSpreadVerso` 的原名脚注与 `ShelfBookCoverCard` 的无图封面字样。藏书阁保留 `ShelfCatalogRangePlaque` 的层区间铭牌及 `ShelfCatalogCoverFace` 封面序号角标的小字号。这些都是附属于纸面或封面的小型标注；对话框、存档数据、「我的书架」卡、进度轨道气泡等正文仍遵循两档制。保留 `ShelfBookTabItem` 的双墨色切角标签与 `ShelfBookPrimaryFooterButton` 的倒角造型。

***

## 搜索/输入框统一规范

全 App 的搜索过滤框与弹窗内单行文本输入框，必须统一使用公共组件
`com.tyranor.next.ui.common.AppSearchField`（`app/src/main/java/com/tyranor/next/ui/common/AppSearchField.kt`）。
**禁止**在页面内直接拼装 Miuix `SearchBar`/`InputField`，也**禁止**使用 Material 的
`TextField`/`OutlinedTextField` 充当搜索框或弹窗输入框。

### 1. 组件形态（Miuix 风格，非展开内嵌式）

- 组件内部固定为 `MiuixSettingsTheme + SearchBar` 模板，`expanded` 恒为
  `false`（内嵌式），不使用 Miuix 的展开式全屏搜索页形态。默认参数组合走 `InputField`；
  API 26/27 兼容、非恒等文本变换或显式键盘/IME/autofill 语义走组件内部
  `EmbeddedSearchInputField`，页面不得自行复制该分支。

- 前导图标固定 **26dp**，内边距固定 `SearchBarDefaults.LeadingIconStartPadding /
  LeadingIconEndPadding`，`tint` 统一取 `MiuixTheme.colorScheme.primary`——以上均由组件
  内部处理，调用方不要传色值/尺寸，保证全局样式单点可改。

### 2. 参数约定

- `query` / `onQueryChange`：必传，输入状态由调用方持有。

- `onSearch`：键盘 IME 动作回调。本地即时过滤场景可不传（默认空实现）；
  需显式触发时传入（如网络请求、回车即保存）。

- `imeAction`：键盘 IME 动作，默认 `ImeAction.Search`；普通搜索依赖默认值，用户名、URL、
  密码及弹窗内其它非搜索身份输入显式传 `ImeAction.Done`。

- `autofillContentType`：Compose autofill 内容类型，默认 `null`。用户名与现有密码按身份分别传
  `ContentType.Username` / `ContentType.Password`；URL 等无对应语义的字段保持 `null`。
  文本变换、键盘类型和 autofill 类型彼此独立，不得根据 `visualTransformation` 自动推断。

- `keyboardType`：键盘类型，默认 `KeyboardType.Text`；URL 字段传 `KeyboardType.Uri`，密码字段传
  `KeyboardType.Password`，用户名使用默认文本键盘。

- `visualTransformation`：只控制文字显示变换，默认 `VisualTransformation.None`；密码掩码不代表
  autofill 身份。密码字段必须另传 `keyboardType = KeyboardType.Password` 与
  `autofillContentType = ContentType.Password`，内部按密码键盘/身份补充 `password()` 无障碍语义。
  当前 API 没有 `secureInput` 参数；不得引用不存在的参数。

- `leadingIcon`：drawable 资源（`R.drawable.ic_*`）。搜索语义用默认 `ic_game_search`；
  其他语义必须传对应图标（如名称修改用 `ic_sheet_rename`），禁止搜索图标滥用。

- `iconContentDescription`：保留此参数名以兼容既有调用；实际同时作为输入框的无障碍 label，
  文案跟随字段语义，并不只描述前导图标。

- `modifier`：仅用于布局微调（如外边距），宽度由组件内部 `fillMaxWidth` 保证。

### 3. 现有调用点（新增场景照此对齐）

| 场景          | 位置                                 | 图标                | onSearch        |
| ----------- | ---------------------------------- | ----------------- | --------------- |
| 游戏库过滤       | `GameScreen.kt`（顶栏下方）              | `ic_game_search`  | 即时过滤，不传         |
| 封面搜索（五源统一） | `GameScreen.kt`（`CoverSearchDialog`） | `ic_game_search`  | `search()` 网络请求 |
| 安卓游戏选择过滤 | `AndroidGameAddDialog.kt`（已安装应用列表） | `ic_game_search` | 即时过滤，不传 |
| krkr 在线补丁过滤 | `KrkrOnlinePatchActivity.kt`（列表首项） | `ic_game_search`  | 即时过滤，不传         |
| 名称修改        | `GameQuickActionsDialog.kt`（RenameGameDialog） | `ic_sheet_rename` | Done，内容有效即保存 |
| WebDAV 地址/用户名/密码 | `WebDavSettingsActivity.kt` | 对应字段语义图标 | Done，显式 Uri/Text/Password 与身份 autofill |
| 云端游戏标识 | `SaveVersionsPanel.kt`（身份编辑） | `ic_sheet_rename` | Done，内容有效即保存 |
| 条目绑定搜索 | `PlayStatusDialog.kt`（SubjectBindDialog） | `ic_game_search` | `search()` 网络请求 |
| VNDB token 粘贴 | `CredentialTokenDialog.kt` / `CoverScraperSettingsActivity.kt`（`VndbTokenDialog`） | `ic_cover_source` | Done；Password 掩码 + Password 键盘与 autofill 身份 |
| Bangumi 个人令牌粘贴 | `CredentialTokenDialog.kt` / `CoverScraperSettingsActivity.kt`（`BangumiTokenDialog`） | `ic_cover_source` | Done；Password 掩码 + Password 键盘与 autofill 身份 |
| 图形倍率 | `GraphicsNodeParameters.kt` | `ic_graphics_parameters` | Done，Decimal 键盘 |
| 输入目录 | `SettingsScreen.kt`（路径弹窗） | `ic_sheet_folder` | Done，内容有效即保存 |
| 目录/方案名称/端口/自定义 URL | `SettingsScreen.kt`（通用文本弹窗）、`PerGameSettingsScreen.kt`（`OverrideText`）、`InputSettingsScreen.kt`、`AppSettingsActivity.kt` | 当前为 `ic_sheet_rename` | Done；URL 为 Uri，端口为 Number |

***

## 标签栏统一规范

全 App 的「标签栏 / 分类栏」（横向排布、单选切换、选中项带背景指示器的场景）**必须**统一使用公共组件
`com.tyranor.next.ui.common.SlidingTabRow`（`app/src/main/java/com/tyranor/next/ui/common/SlidingTabRow.kt`）。
**禁止**在页面内手写指示器偏移、等分宽度、选中背景与文字取色（引擎页原自绘 `GlassTabRow` 已并入本组件）。

### 1. 组件形态与参数

- 选中项为**独立背景指示器**（不是逐项背景），切换时以弹簧「蠕动」滑到目标标签（前沿先到、后沿跟上，到位轻微回弹）；滚动态标签宽度不齐时宽度同步过渡。指示器圆角统一 `AppComponentShape`，玻璃系由组件内部调用 `glassBorder` 补 0.5dp 发丝描边。
- 指示器底色与文字颜色由组件内部按外观风格分派，**调用方不得传色值**：
  默认风格指示器 `NavWhite`、选中文字 `TextColor`（不跟随主题色，加粗作选中标识）、未选中 `onSurfaceVariant`；
  复古玻璃 `GlassSurfaceHigh` + `GlassText`/`GlassTextSecondary`；
  白雾玻璃指示器 `NavWhite`（白纱）、选中 `TextColor`（深色）、未选中 `PageSecondaryTextColor`（深底浅字）；例外：藏书阁控制栏 `ShelfCatalogControlDeck` 底板为白纱亮面 `ShelfCatalogHeaderSurface`，通过内部独立作用域 `LocalSlidingTabLightPanel` 切换为亮面指示器 `MilkSurfaceStrong` 与 `SecondaryTextColor` 未选字色，不影响 `LocalAppSheetContent` 与其它页面的既有配色。
- 标签高度统一 42dp，文字统一 `MaterialTheme.typography.titleMedium`，选中加粗；无障碍统一 `selectable(selected, role = Tab)`。
- 参数：`tabs`（标签文案）、`selectedIndex`（越界自动收敛）、`onTabSelected`、`modifier`（仅外边距）、`scrollable`（形态开关，默认 false）。

### 2. 两种形态

- `scrollable = false`（默认）：标签**等分宽度**，适合数量固定、宽度一致的分页。
- `scrollable = true`：标签按**内容宽度横向滚动**，适合数量多 / 宽度不齐的分类；两端内置 12dp 留白，选中项在屏幕外（程序化回退、进程恢复）时自动滚动到可见（首次直接定位，之后带动画）。页面侧不得用 `LazyRow` 自行拼装等价物。

### 3. 现有调用点（新增场景照此对齐）

| 场景 | 位置 | 形态 |
| --- | --- | --- |
| 引擎页顶部分页（玻璃外观） | `EngineScreen.kt` | 等分 |

> 等分形态可传入 `TabPagerState`（`ui/common/TabPagerState.kt`）：选中块就是**底栏「液态玻璃 · 透镜」同一个运动控制器**（`ui/common/glass/LensMotionController`，赴按 / 跟手 / 吸附刚度统一 1000、阻尼比 1，取法与 `EnhancedLiquidGlassNavigation` 完全一致，不做速度拉伸），所以分类栏选中块的运动与底栏透镜完全一致：点选时带按压脉冲滑过去，静止时与原白色胶囊指示器一模一样。配合 `Modifier.tabDragSelect` 在分类栏 / 标题区唤出玻璃透镜：分类栏**按下即抓取**（与底栏透镜一致：DOWN 同帧起跳，滑块马上朝手指飞去，不等长按；分类栏传 `grabImmediately = true`，点按也走这条路径），标题区没有标签可按，仍是长按（约 0.26s）或开始横向拖动后抓取；抓取后先原地按压、同帧朝指尖移动（分类栏的透镜**不放大**：按压时选中块与里面的文字都保持原大小，放大只属于底栏透镜），按住时以绝对位置连续跟手，**松手才切换**（只切到所选的那一页，分页只动旧页和新页，中间的分页不会闪过）；长按未满的点按 / 滑动（含左缘右滑唤出侧栏）原样放行，长按接管期间经 `SidePanelGestureExclusions.suppressed` 暂时屏蔽侧栏手势。透镜玻璃层近乎不透明、直接盖住底下的原文字，只露出里面的那一份——不要把原文字淡出一部分，否则会和里面的文字叠出错位重影；里面的「选中样式」（粗体）只在透镜静下来时才平滑出现（`lensSettle`），飞速经过标签时文字保持常规，不要让文字随透镜经过快速闪动（像抽搐）；透镜里的粗体 / 常规两份文字在绘制阶段交叉淡入，滑动中不重组。改动透镜运动请改 `LensMotionController` 的统一参数，不要在分类栏里另起一套弹簧。分类栏透镜按压时不放大（`LensSpec` 的 `pressedScaleX/Y = 1`，运动参数与底栏一致）；边缘描边是中性的白 → 淡灰，不带主题色；阴影用系统 `shadowElevation`（自己画的多层阴影观感更差）；描边不要用 `Modifier.border`（胶囊形路径在左右正中会冒出斜接尖角），用圆角连接的 `drawOutline`。
> 引擎页所有外观风格（含默认）现在都走本组件（静止外观与原 Miuix `TabRow` 一致：白色胶囊指示器、42dp 高、6dp 间距）：切换时指示器 Q 弹「蠕动」（前沿带过冲、后沿慢跟、被拉长越多纵向压得越扁），刚选中的标签文字弹一下；新增场景一律用本组件。标签文字的按压反馈只做以中心为轴的轻微缩放（`pressSquish(follow = 0.dp)`），**不要**让文字跟手偏移或被扯动：它会随手指落点滑到指示器的上下半边，看起来「太自由」。

***

## 功能跳转条目统一规范

所有「功能跳转列」——即点击后进入 / 跳转 / 打开下一级的条目（如封面来源列表、弹窗内的群聊/频道项、设置里的二级跳转项等），**必须**统一使用公共组件
`com.tyranor.next.ui.common.AppNavItem`（`app/src/main/java/com/tyranor/next/ui/common/AppNavItem.kt`）。
**禁止**在页面/弹窗内手写 `Row`/`Column` 拼装此类条目，也禁止混用 Material 的 `ListItem`/`ColumnItem` 等。

- **例外（一级页独立入口卡）**：设置、工具与关于应用页整页排布的独立功能入口卡不属于本节所说的列表条目，分别使用 `SettingsEntryCard`（设置 / 关于应用）、`FeatureEntryCard`（工具页常规条目）与 `BannerEntryCard`（工具页置顶横幅），不强制 `AppNavItem` 与右箭头；`FeatureEntryCard` 以右侧出血的装饰图标取代跳转箭头，「执行动作」与「进入下一级」在外观上不再区分。

### 1. 组件形态与参数

- 排版固定：圆角 `AppComponentShape`（统一取「应用圆角调整」值，见 `theme/AppShapes.kt`）+ 背景取 `theme/Color.kt` 常量 `NavWhite`（页面场景默认）+ 内边距（横向 16dp / 纵向 12dp）+ 左侧图标 24dp + 右侧指示箭头 `BoldChevronRight`（统一加粗）。均由组件内部处理。

- 背景色约定（与白底弹窗对偶，详见[主题色与材质规范](ui-theme.md)）：**页面上的条目**默认 `NavWhite`（页面背景 `PageGrey` → 灰底白卡）；**弹窗内的条目**必须传 `containerColor = DialogItemSurface`（默认风格 = `PageGrey` 白底弹窗灰卡；玻璃风格 = 亮玻璃面），保证条目与弹窗背景反色、层次分明；玻璃风格下 `PageGrey` 透明、`NavWhite` 变为半透明玻璃面，`DialogItemSurface` 自动切换为亮玻璃面。

- `drawSurface`：是否绘制条目自身的圆角背景与描边，默认 `true`。条目已位于
  `MiuixCard` 等卡片表面时传 `drawSurface = false`，使用卡内平面样式，避免卡片套卡片；
  点击、内边距、图标与文字排版保持不变。

- 标题用 `MaterialTheme.typography.bodyMedium`、颜色取 `TextColor`；摘要可选，用 `bodySmall` + 半透明辅助色。均不依赖 `colorScheme.surface*`，相关背景色约定见[主题色与材质规范](ui-theme.md)。

- `leadingIcon`：左侧图标 drawable；未提供时组件自动使用**默认占位图标** `DEFAULT_LEADING_ICON`，不允许调用方在不该出现空图标时留白。

- `showLeadingIcon`：是否展示左侧图标，默认 `true`。**纯动作条目**（如存档导出/导入/删除等无图标的动作项）可传 `false` 隐藏图标位，此时标题顶格排列；不得为隐藏图标而乱传占位图。

- `onClick`：点击回调；传 `null` 表示不可用（整条变灰且不可点击）。

- 进入跳转的 icon 统一用共享的 `BoldChevronRight`（加粗），组件内置，调用方不传。

- 设置类页面的 `ArrowPreference` 统一使用 `ui/common/ArrowPreference.kt`（Miuix 同名组件的加粗箭头版本），不要直接 import Miuix 的 `ArrowPreference`。

- `showArrow`：是否显示右侧跳转箭头。**「进入下一级」的跳转条目必须 `true`（默认）**；「执行动作」的条目（如启动游戏、删除等不产生跳转的动作）传 `false` 隐藏箭头，避免误导为可跳转。

- `verticalPadding`（高度豁免条款）：条目纵向内边距默认 **12dp**。**豁免**：底部抽屉面板（`ModalBottomSheet`）内展示的条目可使用更大纵向内边距（当前游戏操作抽屉取 17dp，条目总高 +10dp），仅限抽屉内条目；`AppAlertDialog` 弹窗内条目一律保持默认 12dp。

- `leadingIconTint` / `titleColor`：显式覆盖左侧图标与标题颜色（如游戏操作面板用主题色 `MaterialTheme.colorScheme.primary` 统一图标、危险条目用 `colorScheme.error` 上色）。传 `null`（默认）时使用面板默认行为（深色染白、浅色原图 / `TextColor`）。

- 深色模式适配：左侧图标（PNG drawable）与右侧箭头在深色模式下自动染色为 `Color.White`，浅色模式保持原色不变；不可点击状态（`onClick = null`）保留 `contentAlpha` 衰减。这一适配由组件内部完成，调用方无需处理。

- 设置页入口卡片（`SettingsEntryCard.kt` 的 `SettingsItemIcon`）左侧图标统一染 `MiuixTheme.colorScheme.primary`，跟随主题色调。

- 颜色判断依赖全局 `AppThemeColors.isDark` 快照，切换外观模式自动重组刷新，与整体主题保持同步。

### 2. 侧边栏面板（AppSidePanel）内条目

主界面的原「妙妙工具」入口现由「工具」一级页承载。工具页置顶的「模块管理」（引擎模块管理入口）使用 `BannerEntryCard` 横幅卡（图标旁为大标题，其下为发现模块数量与摘要，右下装饰图标出血）；其余功能入口统一使用 `FeatureEntryCard`（主题色色块图标 + 标题，右侧为同一图标的低透明度放大装饰，出血部分由卡片圆角裁切；整卡按压反馈）。这两种版式需要色块图标与出血装饰，`ArrowPreference` 行无法表达，因此与设置类入口卡分开实现。设置与关于应用页的独立入口卡共用 `SettingsEntryCard`，卡内使用公共 `ArrowPreference`。下文的 `AppSidePanel` 约定适用于使用该面板的宿主，表中的「妙妙工具面板」调用点为原入口记录。 [当前工具页](../../app/src/main/java/com/tyranor/next/ui/tools/ToolsScreen.kt) · [工具页横幅卡](../../app/src/main/java/com/tyranor/next/ui/common/BannerEntryCard.kt) · [工具页入口卡](../../app/src/main/java/com/tyranor/next/ui/common/FeatureEntryCard.kt) · [设置/关于应用入口卡](../../app/src/main/java/com/tyranor/next/ui/common/SettingsEntryCard.kt)

妙妙工具侧边栏（`ui/common/AppSidePanel.kt` 的 `content` 槽）内的条目必须使用 `AppNavItem`，统一采用**与弹窗条目一致的完整形态（带图标 + 右侧指示标）**：

- `containerColor = DialogItemSurface`（面板底色为 `NavWhite`，条目反色灰卡，与弹窗内条目为同一对偶关系）。
- `leadingIcon` 必须传与功能语义对应的具体图标，不得使用组件默认占位图标，也不得隐藏图标位。
- `leadingIconTint = MaterialTheme.colorScheme.primary`：左侧图标统一跟随主题色调。
- `showArrow = true`（默认）：面板内条目统一保留右侧指示标，**「执行动作」条目（如启动 kr2 原生）同样不隐藏箭头**——本条优先于上文「执行动作传 `false`」条款。
- 条目之间的纵向间距由 `AppSidePanel` 内部统一加（`SidePanelItemSpacing` = 8dp，与弹窗内条目列表一致），调用方不得自加外边距。

### 3. 现有调用点（新增场景照此对齐）

| 场景              | 位置                                       | leadingIcon                         |
| --------------- | ---------------------------------------- | ----------------------------------- |
| 选择封面来源（五源统一）    | `GameScreen.kt`（CoverSourcePickerDialog） | `ic_cover_source`（云端）               |
| 加入群聊（企鹅群聊/飞机频道） | `SettingsScreen.kt`（加入群聊弹窗）              | `ic_group_qq` / `ic_group_telegram` |
| 妙妙工具面板（启动 kr2 原生） | `MainScreen.kt`（`AppSidePanel` 的 `content` 槽） | `ic_settings_engine` |
| 妙妙工具面板（解封包工具） | `MainScreen.kt`（`AppSidePanel` 的 `content` 槽） | `ic_sheet_archive` |
| 妙妙工具面板（WebDAV 存档同步） | `MainScreen.kt`（`AppSidePanel` 的 `content` 槽） | `ic_save_cloud` |
| 妙妙工具面板（输入与手柄） | `MainScreen.kt`（`AppSidePanel` 的 `content` 槽） | `ic_input_gamepad` |
| 妙妙工具面板（引擎模块管理） | `MainScreen.kt`（`AppSidePanel` 的 `content` 槽） | `ic_engine_manage` |
| 游玩状态同步（来源/状态选项/解绑/绑定搜索候选/重试） | `PlayStatusDialog.kt`（`PlaySourceRow` / `PlayStatusPickDialog` / `SubjectBindDialog`） | `ic_play_status_source` / `ic_sheet_play_status` / `ic_sheet_delete` / `ic_cover_source` / `ic_game_scan` |

***

## 开关按钮统一规范

所有需要**布尔二态开关**（开/关）的场景，必须统一使用 **Miuix 风格** 的开关组件，禁止混用 Material3 的 `Switch` 或其他库的开关，避免深浅色 / 主题色 / 触感样式不一致。

### 1. 组件选型（按场景二选一）

- **设置条目式开关**（标题行 + 右侧开关，如设置清单中的配置项）：统一使用
  `com.tyranor.next.ui.common.SwitchPreference`（与 Miuix 同名同参，外观完全一致；右侧开关为 iOS 26 手感：
  拖动跟手、果冻回弹、轨道颜色随拇指位置由灰到主题色连续过渡；**按住（含按住拖动）时拇指保持正圆、只放大 1.127，与 Miuix 原版一致，不能拉成椭圆 / 胶囊**，只有松手后的滑动 / 回弹里才按速度略微拉长（果冻感，按压程度越大拉长越少，平滑过渡））。

- **行内独立开关**（列表项右端内嵌、无标题行的纯开关）：统一使用
  `com.tyranor.next.ui.common.Switch`（checked / onCheckedChange，规则同上）。

- 带刻度的离散滑条（扫描深度、应用圆角调整等）统一使用 `com.tyranor.next.ui.common.Slider`（与 Miuix 同名同参、外观一致；
  支持单点跳格、逐格轻震、拖出两端拉伸回弹；连续滑条沿用 Miuix 原组件）。

### 2. 现有调用点（新增场景照此对齐）

导航栏样式曾提供四选一。当前由下拉选择经典 MD、液态玻璃 · 经典及 Android 13 及以上可用的液态玻璃 · 透镜。悬浮按钮暂停提供，旧配置按液态玻璃 · 经典读取，已保存样式和位置保留。 [导航与外观规格](../../SPEC.md#2-导航与外观) · [设置页](../../app/src/main/java/com/tyranor/next/ui/settings/AppSettingsActivity.kt)

| 场景                                   | 位置                                                | 组件                 |
| ------------------------------------ | ------------------------------------------------- | ------------------ |
| 设置清单开关（KRKR/ONS/Artemis/RPG Maker 等） | `SettingsScreen.kt`                               | `SwitchPreference` |
| 应用设置开关（平板侧边栏等）                        | `AppSettingsActivity.kt`                          | `SwitchPreference` |
| 应用设置「导航栏样式」选择                      | `AppSettingsActivity.kt`                          | `OverlayDropdownPreference`（非布尔选择，见本节第 3 条例外） |
| WebDAV 总开关与同步提示 | `WebDavSettingsActivity.kt` | `SwitchPreference` |
| 封面来源启用开关（行内）                         | `CoverScraperSettingsActivity.kt`（CoverSourceRow） | `Switch`           |

### 3. 例外

- 单游戏布尔覆盖项用 `OverrideSwitch`，按本节第 1 条用 `SwitchPreference` 显示生效的开关状态。跟随全局时显示摘要，单独设置后提供「恢复跟随全局」。覆盖值仍保存为 `null` / `true` / `false`。
- 非布尔多选项（例如含「跟随全局」的模式选择）用 Miuix `OverlayDropdownPreference`。

- 引擎原生代码（engine 模块）内的开关不属于 Compose 层，不适用本节。

***

## 弹窗点击反馈统一规范

`AppAlertDialog` 弹窗（含标题、正文和 `actions`）内的
**所有按钮与组件不得使用涟漪、水波、高亮、透明度/颜色变化等点击反馈效果**。
唯一允许的按压反馈是[界面动效与窗口规范](ui-motion.md)中的 Q 弹按压（`ui/common/motion/PressSquish.kt` 的 `pressSquish`，只改绘制图层的缩放/跟手偏移，
松手回弹、静止时与原样一致）；`NoRippleButton`、`NoRippleTextButton`、`AppNavItem` 已内置。

### 1. 组件选型

- 标准应用弹窗及书页二级弹窗的底部操作通过 `actions: List<DialogActionButton>` 声明。自绘弹窗和有确认／取消操作区的底部抽屉复用 `DialogActionButtons`。
- 每个按钮占满操作区宽度，最小高度 46dp，间距 8dp，统一使用 `AppComponentShape`。主操作使用 `Primary`（主题实底），次要选项使用 `Secondary`（浅色强调底），删除、覆盖等使用 `Danger`（红色实底），取消与关闭使用 `Cancel`（中性底）。声明主操作在前，布局将取消类动作排在最后。
- 按钮区只接受 `DialogActionButton`，禁止使用 `TextButton`、`NoRippleTextButton` 或另写布局。Android CI 运行 `tools/check-dialog-actions.py`。按钮无涟漪，按压反馈使用 `pressSquish`，取消类默认先播放窗口退场或书页翻回再交付动作。关闭前有条件判断或异步处理时，保留既有的回调时机。
- 弹窗正文中的可点击组件（输入框、列表项、开关、单选等）必须禁用点击反馈：
  - 区域级：外层包 `CompositionLocalProvider(LocalIndication provides NoIndication)`（`NoIndication` 由 `ui/common` 提供）；
  - 单点级：对 `Modifier.clickable` 显式传 `indication = null`；
  - 共享条目组件：`AppNavItem` 显式传 `indication = null`。
  - 正文链接与行内动作可用 `NoRippleTextButton`，保持原有条目样式。
- 遮罩层点击关闭已由 `AppAlertDialog` 内置 `indication = null`，无需调用方处理。

### 2. 现有调用点（新增场景照此对齐）

| 场景 | 位置 | 处理方式 |
| --- | --- | --- |
| Winlator / Web 端口等文本值弹窗（全局） | `ui/settings/SettingsScreen.kt` | `DialogActionButton` + 输入区包 `NoIndication` |
| 单游戏覆盖文本弹窗（Winlator 容器、Web 端口等） | `ui/settings/PerGameSettingsScreen.kt`（`OverrideText`） | `DialogActionButton` + 输入区包 `NoIndication` |
| 添加 PC 游戏弹窗 | `ui/game/PcGameAddDialog.kt` | `DialogActionButton` + 行内 `indication = null` |

### 3. 页内按钮（同一意图，非弹窗）

`AppScreenScaffold` 的 `WithoutPressIndication` 只影响走 `LocalIndication` 的组件；Material3 的
`Button` / `TextButton` 内部显式使用 `ripple()`，**不受其约束**。页内需要无按压反馈的按钮统一使用
`ui/common/NoPressFeedbackButtons.kt`：

- 填充按钮：`NoRippleButton`（`tonal = true` 为浅底次级样式，可用于「前往授权」类动作）；
- 文本按钮：`NoRippleTextButton`。

| 场景 | 位置 | 组件 |
| --- | --- | --- |
| 解包 / 封包页（授权 / 选择目录 / 解包 / 封包 / 重新扫描 / 更换目录） | `ui/archive/ArchiveUnpackActivity.kt` | `NoRippleButton` / `NoRippleTextButton` |
