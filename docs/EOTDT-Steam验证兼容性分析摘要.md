# EOTDT（神树残响）Steam 正版校验：TynMV-0.2 与 JoiPlay 差异分析

> 本文是摘要。完整版见 [EOTDT-Steam验证兼容性分析报告.md](EOTDT-Steam验证兼容性分析报告.md)。

> **实施状态（2026-12-05 追加）**：后续以默认关闭的可选开关 `rpg_steam_compat` 落地
> （仅 MV `v2` / MZ `v2` 会话；关闭时行为与本文一致），实现见
> `engine/src/main/assets/rpgmaker/__steam_compat.js`，验收项见 `SPEC.md`。

> 结论先行：这不是 TynMV-0.2 的加载/兼容 bug，而是游戏在开场显式调用
> `OrangeGreenworks.isSubscribedApp(2961460)` 做 Steam 所有权校验。**截至本文写作时**
> TynMV-0.2 按设计把 `Utils.isNwjs()` 钉为 `false`、也不提供 greenworks 冒充层，所以校验
> 恒为 false；JoiPlay 则把 `Utils.isNwjs()` 改成 true，并在 `require` 模块表里
> 内置了一个 `isSubscribedApp() => true` 的 greenworks 假模块，所以能“过”。
> （现状：默认关闭的 `rpg_steam_compat` 已提供后者那套形态，见文首实施状态。）

## 1. 游戏的校验点

`data/CommonEvents.json` 的公共事件 145（名称 `----检测----`）：

```
111  脚本：OrangeGreenworks.isSubscribedApp(2961460)
 0   条件分支开始（true 分支为空）
411  否则
101  显示文字：“请使用steam打开游戏，接下来将跳转入标题界面。”
354  返回标题画面（Game_Interpreter.command354 -> SceneManager.goto(Scene_Title)）
412  条件分支结束
230  等待 60 帧
```

它由开场地图直接调用（`data/Map001.json` 事件 13 第 0 页第 3 条指令
`117 / 145`；`data/Map057.json` 也有同样调用）。因此非 Steam 环境会看到提示，
并被送回标题画面。

`js/plugins/OrangeGreenworks.js` 的默认实现：

- 第 103-105 行：`$.isSubscribedApp = function(appId) { return false; };`
- 第 107 行：只有 `if (Utils.isNwjs())` 成立才会进入 greenworks 初始化，
  用 `require('./greenworks')` 加载 Steamworks 原生模块；
- 初始化失败（`$.greenworks = false`）时，所有 API 都停留在上面的默认桩。

## 2. TynMV-0.2 为什么过不了

`engine/src/main/assets/rpgmaker/__nwjs_polyfill.js` 第 11-27 行把
`Utils.isNwjs()` 和 `StorageManager.isLocalMode()` 钉死为 `false`（v2 会话也
注入这份基础层，`__nwjs_polyfill_v2.js` 没有把它们改回 true）。所以：

1. `OrangeGreenworks.js` 的 `if (Utils.isNwjs())` 不成立，greenworks 初始化
   整段被跳过；
2. `isSubscribedApp(2961460)` 调到的就是默认桩，恒为 false；
3. 游戏走 `else` 分支，显示提示并 `SceneManager.goto(Scene_Title)`。

即使把 `Utils.isNwjs()` 改成 true，`require('./greenworks')` 在 v2 里会按
游戏根目录解析到 `greenworks.js`，再尝试加载 `lib/greenworks-linux64`（本作只有
win32/win64 的 `.node`，且 v2 的 `require` 没有 `.node` 解析）；Android 上必然失败，
`catch` 后 `$.greenworks` 仍是 false。所以单改 `isNwjs` 也过不了。

## 3. JoiPlay 为什么能过

- `assets_html/js/plugins/JoiMV.js` 第 83-85 行：
  `Utils.isNwjs = function() { return true; };`
- `assets_html/globals.js` 第 5 行预载 `require('greenworks')`；
- `assets_html/nwjsapi.js` 内置的 `greenworks` 模块把
  `initAPI`、`isSteamRunning`、`isSubscribedApp` 全部写死为 true；
- 同一 bundle 还注册了 `"./greenworks"`、`"./greenworks/greenworks"`、
  `"./js/libs/greenworks"` 等别名，所以游戏里的 `require('./greenworks')`
  不会去读 Windows 原生模块，而是拿到这个假模块；
- `log.txt` 第 6 行可直接看到：`Steam User: JoiPlay`，说明它走的就是这条路径。

## 4. 兼容边界

这是 Steam 所有权校验，不是 NW.js 环境缺失。让 TynMV“过”校验的唯一做法是
伪造 `isSubscribedApp` 返回值（JoiPlay 的做法），属于绕过游戏正版校验，不应
作为引擎兼容层实现。
（历史口径：该判断已被文首的默认关闭开关 `rpg_steam_compat` 取代——它正是对这类
作品的可选兼容路径，用户显式开启才注入。）

可行且不伪造校验的路径：

1. 用 Winlator 等外置 Windows 环境运行 Steam 版（真 Steam 客户端完成校验）；
2. 用 Steam Link / Remote Play 串流已购副本；
3. 使用开发者提供的非 Steam / 移动版构建；
4. 若只是研究兼容性，保留当前行为（提示后退回标题）即可。（历史口径：现在也可以
   显式打开 `rpg_steam_compat` 走可选兼容路径，默认关闭。）

## 5. 本次未做

- 未修改任何引擎代码；未添加 greenworks 冒充层；（历史口径：后续按文首实施状态补上了
  可选的兼容层，默认关闭）
- 未在真机复跑（游戏目录缺图片/音频，且当前只做静态证据核对）。
