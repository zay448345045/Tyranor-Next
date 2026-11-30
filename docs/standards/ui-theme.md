# 主题、材质与圆角规范

修改应用主题、外观风格、控件取色、背景、导航材质或组件圆角前须阅读本文。顶部栏参数见[公共组件规范](ui-components.md#页面顶部栏统一规范)，浮层手势与窗口行为见[动效与窗口规范](ui-motion.md)。

## 主题色调统一使用规范

应用主题色（primary）由用户通过 **应用设置 → 色调轮盘** 修改，必须全局统一生效。规范如下：

### 1. 主题色的唯一定义与入口

- 全局主题色唯一状态：`com.tyranor.next.theme.AppThemeColors.primary`（`mutableStateOf`，变化即触发全 App 重组）。

- 持久化：`com.tyranor.next.core.settings.AppSettingsStore`（独立 prefs 文件 `app_settings`，key `theme_color`，默认 `#307DEF`）。

- 修改主题色的唯一入口：持久化后调用 `AppThemeColors.refresh(context)`；任何页面不得自行修改 `primary`。

- `TyranorNextTheme`（Material 页面）与 `MiuixSettingsTheme`（Miuix 页面）的 `primaryColor` 参数**必须为** **`Color? = null`**，并在**函数体内**以 `val primary = primaryColor ?: AppThemeColors.primary` 读取全局主题色；两个主题函数都必须标注 `@NonSkippableComposable`（配合函数体内读取，保证轮盘切换时主题必然重组、全局同步变色，不依赖调用点对默认参数表达式的订阅）。内部均会先 `ensureLoaded` 从存储加载，禁止传入写死颜色。

### 2. 页面如何获取主题色

- **Material 页面**（首页/游戏/引擎等 Tab、在线补丁等 Activity）：统一使用 `MaterialTheme.colorScheme.primary`（选中态图标/文字、按钮、开关、输入框聚焦指示等）。

- **Miuix 页面**（设置页/引擎设置/单游戏设置/应用设置/存档管理等）：统一使用 `MiuixTheme.colorScheme.primary`（Preference 图标、Slider、Switch、下拉选中等）。

- 图标 tint、高亮文字、选中态等一切"强调色"位置只能从上述 colorScheme 获取，**禁止**在页面里硬编码 `Color(0x...)`、`#307DEF`、`Blue40` 或任何品牌蓝。

### 3. 中性色与语义色（非主题强调色）

以下中性色/语义色不是主题强调色；它们包含随外观与主题色计算的动态值，统一从 `theme/Color.kt` 引用，**禁止**在页面中直接写 `Color(0x...)`：

- `PageGrey` 页面背景色、`NavWhite` 卡片/导航栏组件色。`TextColor` 正文深灰、`UnselectedGrey` 导航栏未选中灰。

- 语义色：`colorScheme.error`（错误/删除）、引擎封面色（`EngineType.coverColor()`）、封面占位白字等。

- **主题色实底组件**（背景为不透明 `primary` 的按钮/徽标等）内的文字与图标**固定使用白色**（`Color.White`），
  **禁止**使用 `MaterialTheme.colorScheme.onPrimary` 等会随主题色变化的跟随色；浅底（primary 加透明度）
  的次级样式才使用主题色文字。

- 新增任何颜色先检查 `Color.kt` 是否已有现成常量；中性色必须统一收口到 `Color.kt`，不在页面内散落硬编码。

### 3.5 组件容器/背景色的取色约定

组件（卡片、列表项、弹窗内容项、设置项容器等）的背景色**不得依赖**
`colorScheme.surface*` / `surfaceContainer` 等 scheme 颜色来自动跟随外观模式——这些 scheme
颜色可能被主题函数固定写死（如 `MiuixSettingsTheme` 深浅色分支都设为 `NavWhite`），且弹窗等
`Dialog` 组合可能不在目标 Miuix/Material 主题作用域内，导致背景色不随「外观模式」变化。

统一做法：需要随「外观模式」变色的组件容器，**直接引用** **`theme/Color.kt`** **的计算常量**（`get()`
读取 `AppThemeColors.isDark` 的 snapshot state，变化即触发重组）：

- 卡片/导航栏/组件容器（含弹窗背景） → `NavWhite`

- 弹窗内的条目容器（如 `AppNavItem` 传 `containerColor = DialogItemSurface`、手写条目行用
  `DialogItemSurface`） → 与弹窗背景形成对偶反差

- **复古玻璃外观风格（应用设置 → 外观主题 = 复古玻璃）**：页面背景固定深色画面
  （黑灰渐变 + 主题色对角环境光，见 `theme/GlassStyle.kt`），
  `PageGrey` 透明、`TextColor` 恒浅色；卡片/条目/弹窗/输入框统一 0.5dp 发丝描边（`Modifier.glassBorder()`）。
  此模式下「外观模式」不可用（置灰），色调轮盘保持可用（环境光随主题色变化）。
  新增组件必须走动态常量与 `glassBorder`，不得硬编码玻璃色值。真 backdrop 采样仅限白名单
  （液态玻璃底栏、透镜底栏及保留的悬浮按钮导航主子按钮）；弹窗/抽屉是独立窗口，**无法**采样主窗口内容，
  只能用半透明面板 + 遮罩 + 光学描边，不要为它们接 backdrop。

- **白雾玻璃外观风格（应用设置 → 外观主题 = 白雾玻璃）**：页面背景为模糊图片底图
  （`drawable-nodpi/bg_milk_glass.webp`，运行期 64dp 高斯模糊）+ 16% 白纱 + 38% 压暗 + 主题色低透明度环境光；
  `PageGrey` 透明，页面级文字用 `PageTextColor`（近白），条目正文用 `TextColor`（深灰黑）。
  `NavWhite` 为 70% 白纱（`MilkSurface`，目标 L≈211），条目直接叠在模糊底图上；弹窗/抽屉面板用
  `MilkGlassPanelBackground`（同一张页面底图 + 50% 白纱），弹窗内条目用 `DialogItemSurface`
  （`MilkItemOnPanel` = 45% 白纱；面板已有 50% 白纱，叠加后最终 L≈215，与页面条目视觉一致）。
  白雾条目**不加**
  `glassBorder`、不加投影；圆角仍只取「应用圆角调整」统一值（默认 15dp）。
  白雾玻璃下，Miuix 的 `onBackground` 仍取深色，库内 preference 标题与卡片共用该色槽。顶部栏的文字槽和调用参数见[顶部栏背景规范](ui-components.md#4-背景色)。
  此模式下「外观模式」不可用（置灰），色调轮盘保持可用。
  未显式选择样式时，底部导航默认使用「液态玻璃 · 经典」。白雾玻璃沿用现有导航形态，经典玻璃采用亮玻璃与主题色轻染的配色
  （表面亮度高于页面 item，阴影同样减弱），主题色变化时导航栏同步换色。

- **底部抽屉和面板**沿用共享 `AppBottomSheet` 的取色。默认外观的 `containerColor` 用随深浅变化的 `PageGrey`，复古玻璃用 `GlassPanelSolid`。这两种外观的条目（`AppNavItem` 等）必须传 `NavWhite`，保持页面灰底与白卡的层级。条目用 `PageGrey` 会与默认抽屉背景融为一体（如游戏操作抽屉 `GameActionsSheet`）。
  白雾玻璃使用透明的 `containerColor`，由面板内的 `MilkGlassPanelBackground` 绘制页面底图和白纱，条目用
  `DialogItemSurface`（`MilkItemOnPanel` 45% 白纱；叠加在 50% 面板后与页面条目同亮度），
  仍保持亮面板/亮条目的层级。

- 游戏操作抽屉的拖拽交接、自绘遮罩和浮层景深见[游戏操作抽屉与浮层景深](ui-motion.md#游戏操作抽屉与浮层景深)。

- 页面背景 → `PageGrey`

- 文字 → `TextColor`

通过 `MiuixTheme`/`MaterialTheme` 的 `colorScheme` 取容器背景属于**反例**（例：弹窗内项目用
`MiuixTheme.colorScheme.surfaceContainer` 不会随外观模式变色，应改用 `theme/Color.kt` 对应容器常量——
页面条目 `NavWhite`、弹窗内条目 `DialogItemSurface`）。
仅当某 scheme 颜色确为实时计算且随外观模式变化时才允许引用。

### 4. 层级要求

- 任何页面根组件必须包在 `TyranorNextTheme {}` 或 `MiuixSettingsTheme {}` 内，且主题必须最外层（Activity `setContent` 中包裹）。

- `MiuixSettingsTheme` 只提供 Miuix 主题，页面内部若用到 `MaterialTheme.*`（如弹窗、typography），外层仍须有 `TyranorNextTheme`（所有现有 Activity 均已满足，新增页面须遵循）。

- XML / drawable 资源中**禁止**出现主题色（启动图标等除外）。

## 组件圆角

- 组件统一圆角由应用设置「应用圆角调整」控制（**5–50dp，十档：5/10/15/20/25/30/35/40/45/50，默认 15dp**），默认外观、复古玻璃与白雾玻璃共用该值；列表项卡片、功能项卡片、弹窗等圆角组件统一引用 `theme/AppShapes.kt`：
  `AppComponentShape`、Miuix 组件用 `AppComponentCornerRadius`、
  抽屉顶部用 `AppSheetTopShape`；禁止再散落圆角字面量。外观风格不得自带圆角默认值或按风格覆盖该设置。
- 游戏页的瀑布、网格和封面流卡片经 `AppShapes.kt` 的 `gameCardShape` 取值，裁切与玻璃描边共用该形状。「游戏卡片单独圆角」默认关闭，跟随应用圆角；开启后使用保存的独立值。

游戏盒实物轮廓的适用范围见[书架与藏书阁](game-shelf.md#书架与藏书阁)。透镜底栏的专用形状见[动效与窗口规范](ui-motion.md)，应用内提示条与原生按键编辑器的豁免见[公共组件规范](ui-components.md)。

## 悬浮按钮导航保留约定

悬浮按钮导航当前暂停提供。`AppSettingsStore.FLOATING_NAV_ENABLED` 为 `false`，设置页隐藏该选项，读取历史选择时显示液态玻璃 · 经典，仍保留已保存的样式和位置。下列规则适用于维护这份保留实现。当前导航样式见[功能规格](../../SPEC.md#2-导航与外观)。

- **圆角豁免（悬浮按钮导航）**：「导航栏样式 = 悬浮按钮」后挂载的 `ui/common/FloatingGlassNavButton.kt`
  主按钮与弧上导航项使用 `CircleShape`（圆形是本样式既定形态），为有意设计；该豁免仅限该组件，其余组件不得援引。
  **材质固定为液态玻璃的浅 / 深两档**（浅色 = 白玻璃、深色 = 深色玻璃），**只按 `AppThemeColors.isDark` 取档，
  不随外观风格（默认 / 复古玻璃 / 白雾玻璃）分档**（本样式自带固定观感，是 3.5 节「组件必须走动态常量」的豁免；
  固定色取自 `theme/Color.kt` 的 `FloatingNavGlassSurface` / `FloatingNavGlassSurfaceDark` /
  `GlassUnselected` / `FloatingNavGlassUnselectedDark`，
  沿用原版图标，图标强调色与接近光效跟随主题色，触边使用半透明主题色玻璃覆盖），组件内不得引入 `AppThemeColors` 的**风格**判断（深浅取档是允许且必须的）。
  **长按拖动位置**：位置以归一化坐标存 `AppSettingsStore`（安全区内换算，见 `floatingNavPositionPx` /
  `clampFloatingNavPosition`），展开方向按象限自适应（`floatingNavArcStartAngle`），设置页有「重置悬浮按钮位置」；
  收起时长按展开并连续滑选；展开后长按主按钮收起并进入自由移动，同一手指可持续拖动。
  展开后单点子控件切页保持展开，连续滑选松手确认后收起；主控件维持 64dp，主子图标统一为 28dp。
  展开位置固定，触碰子控件不得带动其它子控件移动；圆球靠近时只缩放并按固定间距限制相交。
  页面点击由共同父层观察，事件不得消费：同一次点击同时收起导航并执行页面选项，不铺全屏拦截层。
  触觉反馈保留展开/收起、确认选中、长按进入移动与实际落位；接近、移入或切换子控件候选时不得震动。
  悬浮按钮在平板也保持圆球导航，弧形半径与选项尺寸按安全区自适应；其它样式的平板侧栏规则不变。
