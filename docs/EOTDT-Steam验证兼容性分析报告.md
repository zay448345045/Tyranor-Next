# EOTDT（神树残响）Steam 正版校验兼容性分析报告

- 报告日期：2026-12-05
- 工作分支：`analyze-eotdt-steam-check`
- 基线提交：`95f6eeecec2287da453418eee38f03861d4ca802`
- 工作区：`D:\code\Tyranor-Next\.agents\worktrees\analyze-eotdt-steam-check`
- 分析对象：
  - 游戏：`D:\Games\EOTDT`（《神树残响》，RPG Maker MV 1.6.1，Steam App 2961460）
  - JoiPlay 逆向资料：`D:\code\joiplay\joi-dex-逆向成果`（JoiPlay 1.21.000-patreon）
  - 宿主：Tyranor Next 的 `TynMV-0.2`（MV `v2` 会话）
- 方法：静态代码/数据核对 + 现有 JoiPlay 运行日志 + 不启动游戏的 Node 行为复现
- 结论：**这不是 TynMV-0.2 的加载或兼容 bug。游戏在开场主动调用
  `OrangeGreenworks.isSubscribedApp(2961460)` 做 Steam 所有权校验；TynMV-0.2
  如实返回 `false`，JoiPlay 因为内置了一个 `isSubscribedApp()` 恒为 `true` 的
  greenworks 假模块而“通过”。**

> 本文只做事实核对与兼容边界说明，不包含“让 TynMV 伪造 Steam 所有权”的实现方案。
> 详见 §9。
>
> **实施状态（2026-12-05 追加）**：本报告的根因与兼容边界结论不变；§9 的“不做实现”
> 是分析当时的建议，后续改为**默认关闭的可选开关**落地——`rpg_steam_compat`
> （全局 + 单游戏覆盖，仅 MV `v2` / MZ `v2` 会话），实现见
> `engine/src/main/assets/rpgmaker/__steam_compat.js` 与
> `engine/src/main/java/com/core/rpgmaker/RpgSteamCompat.kt`，行为与验收项见 `SPEC.md`。
> 开关关闭、v0 会话或 `require` 不可用时，行为与本报告描述的现状完全一致。

---

## 1. 摘要

### 1.1 一句话结论

游戏不是“没加载起来”，而是**主动拒绝非 Steam 环境**：

1. `data/CommonEvents.json` 的公共事件 **145**（`----检测----`）执行脚本
   `OrangeGreenworks.isSubscribedApp(2961460)`；
2. 结果为 `false` 时显示“请使用steam打开游戏，接下来将跳转入标题界面。”，
   紧接着执行指令 `354`，即 `SceneManager.goto(Scene_Title)`，直接退回标题；
3. `OrangeGreenworks.js` 只有在 `Utils.isNwjs()` 为真时才会尝试加载
   `require('./greenworks')` 的 Steamworks 原生模块；否则 `isSubscribedApp`
   就是默认桩 `return false`；
4. TynMV-0.2 的基础 NW.js 垫片把 `Utils.isNwjs()` 和
   `StorageManager.isLocalMode()` 钉死为 `false`（仓库 `SPEC.md` 明确记录），
   且 v2 没有 greenworks/steamworks 模块；所以校验恒为 `false`；
5. JoiPlay 的 `JoiMV.js` 把 `Utils.isNwjs()` 改成 `true`，`globals.js` 预载
   greenworks，`nwjsapi.js` 内置的假 greenworks 的 `isSubscribedApp()` 直接
   `return true`，并注册了 `"./greenworks"` 等别名；所以游戏认为它是 Steam
   正版环境。

### 1.2 关键差异表

| 项目 | 桌面 NW.js + Steam | TynMV-0.2 | JoiPlay |
| --- | --- | --- | --- |
| `Utils.isNwjs()` | 真（有 `require`/`process`） | 被基础垫片钉为 `false`；钉之前即使为 `true`，下一步也会失败 | 被 `JoiMV.js` 改成 `true` |
| `StorageManager.isLocalMode()` | `true`（本地文件存档） | `false`（Web 存档模式） | `true`（存档走 NWJSApi 桥） |
| `require('./greenworks')` | 游戏根 `greenworks.js` → Windows `.node` | 游戏根 `greenworks.js` → Linux `.node` 不存在 / v2 的 `require` 没有 `.node` 解析 | 命中 `"./greenworks"` 别名 → 假模块 |
| `greenworks.initAPI()` | 真 Steamworks | 到不了；或在 `require` 阶段失败 | 假模块直接 `return true` |
| `isSubscribedApp(2961460)` | 查真实许可证 | 默认桩 `false` | 假模块 `true` |
| 开场结果 | 通过 | 显示提示 + 回标题 | 通过 |
| 存档模式 | 本地文件 | Web 存档（按游戏隔离） | Storage 劫持 + 原生桥 |

---

## 2. 样本与环境

### 2.1 游戏目录

`D:\Games\EOTDT` 当前只保留了运行所需的脚本与数据，**没有图片和音频**（用户说明）。
这一点不影响本文结论：正版校验发生在 `data/` 与 `js/` 的脚本层，图片/音频缺失
只会影响后续画面与声音，不会让 `isSubscribedApp` 变成 `true`。

关键文件：

| 文件/目录 | 大小/数量 | 用途 |
| --- | --- | --- |
| `index.html` | 1,843 B | 页面入口，按顺序加载 `rpg_core.js` … `plugins.js`、`main.js` |
| `package.json` | 235 B | `main: index.html`，`js-flags: --expose-gc`，窗口 816×624 |
| `steam_appid.txt` | `2961460` | 与校验脚本里的 App ID 一致 |
| `greenworks.js` | 7,709 B | 桌面 greenworks 的 Node 入口，按平台加载 `lib/*.node` |
| `lib/` | 10 个文件 | `greenworks-win32.node`、`greenworks-win64.node`、Steam SDK DLL/LIB；**没有 Linux/macOS 的 `.node`** |
| `js/plugins.js` | 3,560,877 B / 271 行 / 266 个条目 | 插件清单；223 个启用、43 个禁用 |
| `js/plugins/OrangeGreenworks.js` | 8,901 B / 353 行 | Hudell 的 Steamworks 包装插件（v1.2） |
| `data/CommonEvents.json` | 公共事件表 | 事件 145 是正版校验入口 |
| `data/Map001.json`、`Map057.json` | 地图事件 | 直接调用公共事件 145 |
| `log.txt` | 679 行 | **JoiPlay 的 console 日志**，不是游戏自带日志，也不是 TynMV 日志 |

游戏元数据：

- `data/System.json`：`gameTitle = 神树残响`，`versionId = 33562597`，
  `startMapId = 2`，`switches[1] = 基础`，`switches[2] = 传送开关`。
- `js/rpg_core.js:173`：`Utils.RPGMAKER_NAME = 'MV'`；
  `js/rpg_core.js:183`：`Utils.RPGMAKER_VERSION = "1.6.1"`。
- `index.html` 的脚本顺序：pixi → tilemap → picture → dragonbones → fpsmeter →
  lz-string → iphone-inline-video → `rpg_core.js` → `rpg_managers.js` →
  `rpg_objects.js` → `rpg_scenes.js` → `rpg_sprites.js` → `rpg_windows.js` →
  `plugins.js` → `main.js`。
- `js/main.js` 只有两句：`PluginManager.setup($plugins);` 和
  `window.onload = function() { SceneManager.run(Scene_Boot); };`。

### 2.2 插件清单

`plugins.js` 是 MV 的“名字 + 参数 + 启用状态”清单。与本文直接相关的条目：

| 行 | 条目 | 状态 | 说明 |
| --- | --- | --- | --- |
| 222 | `{"name":"OrangeGreenworks","status":true,"description":"Steamworks Integration <OrangeGreenworks>","parameters":{}}` | 启用 | 第一次出现 |
| 255 | 同上 | 启用 | 第二次出现（重复条目） |

重复条目不会执行两遍：游戏自己的 `PluginManager.setup`（`js/rpg_managers.js:2801-2809`）
有 `if (plugin.status && !this._scripts.contains(plugin.name))` 判断，同名插件只加载一次。
所以 `OrangeGreenworks.js` 实际只执行一次。

`plugins.js` 里还有大量 Drill、YEP、MOG、MYTH 等插件，以及 71 处
`OrangeGreenworks.activateAchievement(...)`、2 处 `isDLCInstalled(...)` 调用；
这些是 Steam 成就/DLC 集成，不是开场门槛。真正的门槛是 18 处
`isSubscribedApp(2961460)`（详见 §3、附录 B）。

### 2.3 JoiPlay 逆向资料

`D:\code\joiplay\joi-dex-逆向成果` 是 JoiPlay 1.21.000-patreon 的反编译资料：

- `jadx_java/`：`HTMLActivity.java`、`n.java`（NWJSApi）等；
- `smali/`：对应 smali，`a.smali` 是响应工厂/插件清单改写；
- `assets_html/`：注入到 WebView 的 JS 运行时；
  - `nwjsapi.js`：1,210,511 B 的 browserify bundle，提供全局 `require`；
  - `globals.js`：装配 `process`/`nw`/`Buffer`/`greenworks`，劫持 `Storage`；
  - `node_modules/greenworks/index.js`：假 greenworks 源码（116 行）；
  - `js/plugins/JoiMV.js`、`JoiMZ.js`：JoiPlay 注入的游戏侧插件。

### 2.4 Tyranor 侧环境

- 分支 `analyze-eotdt-steam-check`，基线 `95f6eeecec`（main）。
- `TynMV-0.2` 是设置页显示名，存储值仍是 `"v2"`（`app/src/main/res/values/strings.xml:546`
  `engine_option_rpg_mv_v2` = `TynMV-0.2`；`CHANGELOG.md:127` 说明设置里只是显示名）。
- 会话判定：`RpgMakerActivity.kt:283-291`，`isRpgMvV2 = RPG_MV && version == "v2"`，
  `v2Session = isRpgMvV2 || isRpgMzV2`。
- 兼容层注入顺序：`RpgMakerActivity.kt:348-371`，base → v1 extra → v2 extra；
  `ARCHITECTURE.md:124` 也记录为 `base→v1→v2` 按序、先于 `</head>` 之后的脚本。
- v2 才注册真文件系统桥 `TyranorFs`：`RpgMakerActivity.kt:488-506`；
  `RpgMakerFsBridge.kt:145` 的 `baseDir()` 返回 `contentRoot.absolutePath`。

---

## 3. 游戏侧正版校验的完整证据链

### 3.1 公共事件 145：`----检测----`

`data/CommonEvents.json` 中 id 145 的完整指令（压缩 JSON 的语义展开）：

```
id: 145
name: "----检测----"
trigger: 2          // 并行（parallel）
switchId: 1         // 条件开关：基础
list:
  111  脚本：OrangeGreenworks.isSubscribedApp(2961460)
  0    条件分支开始（true 分支为空）
  411  否则
  101  显示文字："" / 0 / 0 / 2
  401  显示文字：“请使用steam打开游戏，接下来将跳转入标题界面。”
  354  返回标题画面
  0    条件分支结束
  412  条件分支结束
  230  等待 60 帧
```

对应的原始 JSON（节选）：

```json
{
  "id": 145,
  "name": "----检测----",
  "trigger": 2,
  "switchId": 1,
  "list": [
    { "code": 111, "indent": 0, "parameters": [12, "OrangeGreenworks.isSubscribedApp(2961460)"] },
    { "code": 0, "indent": 1, "parameters": [] },
    { "code": 411, "indent": 0, "parameters": [] },
    { "code": 101, "indent": 1, "parameters": ["", 0, 0, 2] },
    { "code": 401, "indent": 1, "parameters": ["请使用steam打开游戏，接下来将跳转入标题界面。"] },
    { "code": 354, "indent": 1, "parameters": [] },
    { "code": 0, "indent": 1, "parameters": [] },
    { "code": 412, "indent": 0, "parameters": [] },
    { "code": 230, "indent": 0, "parameters": [60] },
    { "code": 0, "indent": 0, "parameters": [] }
  ]
}
```

`code 111` 的 `parameters[0] = 12` 表示“脚本”条件；`parameters[1]` 就是
`OrangeGreenworks.isSubscribedApp(2961460)`。

### 3.2 `trigger: 2` / `switchId: 1` 在这个场景里不是关键

公共事件被**直接调用**时，`trigger`/`switchId` 不参与判断。游戏用的是
`code 117`（公共事件指令），它的实现是：

```js
// js/rpg_objects.js:9368-9375
Game_Interpreter.prototype.command117 = function() {
    var commonEvent = $dataCommonEvents[this._params[0]];
    if (commonEvent) {
        var eventId = this.isOnCurrentMap() ? this._eventId : 0;
        this.setupChild(commonEvent.list, eventId);
    }
    return true;
};
```

`setupChild` 直接把公共事件的 `list` 作为子解释器运行，**不检查公共事件自身的
trigger/switch**。所以即使开关 1 是关的，只要某个事件执行了 `117 / 145`，校验
就会运行。公共事件 145 的 `trigger: 2` 更像是作者在编辑器里保留的元数据。

（对比：`Game_Interpreter.prototype.setupReservedCommonEvent` 才是
`reserveCommonEvent` 路径，`js/rpg_objects.js:8816-8825`；本作的这两个校验调用点
用的是 `code 117`，不是那条路径。）

### 3.3 两个直接调用点

| 调用点 | 地图名 | 事件 | 页触发 | 指令索引 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `data/Map001.json` | 测试 | 事件 13 | 0（确定键） | 3 | 该页第 3 条；前面是 `221`（淡入）、两次 `230`（等待 60）；后面接序章战斗/剧情分支 |
| `data/Map057.json` | 教堂大厅 | 事件 7 | 0（确定键） | 0 | 该页第一条就是 `117 / 145`，地图交互即校验 |

`Map001` 事件 13 第 0 页的指令开头：

```
0  code=221  （淡入）
1  code=230  p=60
2  code=230  p=60
3  code=117  p=145        ← 调用公共事件 145
4  code=111  p=0 | 213 | 0
...
```

如果第 3 条里 `isSubscribedApp` 为 false，子解释器执行到 `354` 就切到
`Scene_Title`，父事件后面的序章内容不会再继续。

### 3.4 17 处内联校验 + 1 处公共事件 = 18 处

除了公共事件 145，游戏还把同样的检查**内联复制**到了 9 张剧情地图里。
按 `data/*.json` 的明文统计，`isSubscribedApp` 共出现 **18 次**：

| # | 文件 | 地图名 | 事件 | 页触发 | 指令索引 | 上下文 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | `CommonEvents.json` | — | 145 | 2/1 | — | 公共事件本体；被 Map001、Map057 调用 |
| 2 | `Map062.json` | 房间 | 13 | 3（自动） | 73 | 前面有 `129`（队伍变更）与 `222`（淡出） |
| 3-5 | `Map090.json` | 骑士训练场 | 40 / 43 / 44 | 1（玩家触碰） | 137 | 前面都调用公共事件 339 |
| 6-8 | `Map198.json` | 地下神树B区 | 32 / 36 / 37 | 1（玩家触碰） | 427 | 前面都调用公共事件 247 |
| 9-11 | `Map334.json` | 王宫大廊 | 1 / 24 / 29 | 1（玩家触碰） | 93 | 前面是对白“遵命，小姐。” |
| 12-14 | `Map479.json` | 祭坛 | 6 / 29 / 30 | 1（玩家触碰） | 494 | 前面是等待 60 帧 |
| 15 | `Map490.json` | 茜茜之梦 | 3 | 3（自动） | 0 | 该页第一条 |
| 16 | `Map502.json` | 爱拉之梦 | 34 | 3（自动） | 0 | 该页第一条 |
| 17 | `Map520.json` | 赫卡特之梦 | 2 | 3（自动） | 0 | 该页第一条 |
| 18 | `Map669.json` | 切换用6-5 | 10 | 3（自动） | 232 | 前面是两条 `356` 地图镜头插件指令 |

说明：

- 页触发值：`0` 确定键、`1` 玩家触碰、`2` 事件触碰、`3` 自动、`4` 并行。
- 17 处内联 + 1 处公共事件 = 18 个 `isSubscribedApp` 出现点；
  公共事件 145 又被 Map001、Map057 各调用一次，所以**运行期最多有 19 个门槛**
  （17 处内联 + 2 次公共事件调用）。
- 每处 false 分支的结构都一致：`101/401` 显示同一句提示，`354` 回标题。
- 这些地图覆盖开场、训练场、地下神树、王宫、祭坛、三个“梦”场景和切换地图，
  说明作者把校验分散在章节/场景入口，而不是只做一次开场检查。

### 3.5 `354` 的实际行为

```js
// js/rpg_objects.js:10488-10492
Game_Interpreter.prototype.command354 = function() {
    SceneManager.goto(Scene_Title);
    return true;
};
```

`SceneManager.goto(Scene_Title)` 会把当前场景切到标题场景；消息窗口属于地图场景，
随之销毁。`command101` 会消费后续的 `401` 行并 `setWaitMode('message')`
（`js/rpg_objects.js:9058-9085`），所以提示会等玩家确认后再执行 `354`。`230 / 60`
在 false 分支之后，但此时场景已经切换，解释器不会再继续正常跑完。

### 3.6 其他 OrangeGreenworks 调用不是门槛

- `activateAchievement(...)`：71 处，Steam 成就；非 Steam 环境下是 no-op，不会拦流程。
- `isDLCInstalled(...)`：2 处，DLC 判断；不是开场门槛。
- 纯文本 `请使用steam打开游戏` 共 18 处，正好对应 18 个 `isSubscribedApp` 出现点
  （17 处内联 + 公共事件 145 一处）。

---

## 4. `OrangeGreenworks.js` 的行为分支

文件：`js/plugins/OrangeGreenworks.js`（Hudell，v1.2，353 行）。

### 4.1 默认桩：全部返回 false/0/空

文件开头先定义了一套“浏览器模式”的默认实现：

```js
// js/plugins/OrangeGreenworks.js:103-105
$.isSubscribedApp = function(appId) {
    return false;
};
```

同一段还有 `isSteamRunning() { return false; }`、`getSteamId` 不存在、
`activateAchievement` 空函数、`getNumberOfAchievements() { return 0; }` 等。
这些默认值就是“没有 Steam”时的行为。

### 4.2 唯一入口：`if (Utils.isNwjs())`

```js
// js/plugins/OrangeGreenworks.js:107-126（节选）
if (Utils.isNwjs()) {
    $.initialized = false;
    try {
        $.greenworks = require('./greenworks');
    } catch (e) {
        $.greenworks = false;
        console.log('Greenworks failed to load...');
        console.error(e);
    }
    if (!!$.greenworks) {
        $.initialized = $.greenworks.initAPI();
        if (!$.initialized) {
            console.log('Greenworks failed to initialize.');
            return;
        }
        $.steamId = $.greenworks.getSteamId();
        ...
        $.isSubscribedApp = function(appId) {
            if (!$.isSteamRunning()) { ... return false; }
            return $.greenworks.isSubscribedApp(appId);
        };
    }
}
```

关键点：

1. **只有** `Utils.isNwjs()` 为真，才会尝试 `require('./greenworks')`；
2. `require` 失败只会把 `$.greenworks` 置 false，不会抛到游戏；
3. `initAPI()` 失败会在 IIFE 内 `return`，后续覆盖全部不执行，默认桩保留；
4. 插件最后仍然执行 `OrangeGreenworks = Hudell.OrangeGreenworks;`
   （`js/plugins/OrangeGreenworks.js:352`），所以游戏事件里的全局名存在，
   只是 `isSubscribedApp` 仍是默认的 `false`。

### 4.3 `require('./greenworks')` 指向哪里

`OrangeGreenworks.js` 是通过 `<script src="js/plugins/OrangeGreenworks.js">` 加载的
普通页面脚本，不是 Node 模块。因此这里的 `require('./greenworks')` 在 NW.js 中
相对于**页面根目录**，即游戏根下的 `greenworks.js`，而不是
`js/plugins/greenworks.js`。

游戏根的 `greenworks.js`：

```js
// greenworks.js:6-25
var fs = require('fs');
var greenworks;
if (process.platform == 'darwin') {
  ...
} else if (process.platform == 'win32') {
  if (process.arch == 'x64')
    greenworks = require('./lib/greenworks-win64');
  else if (process.arch == 'ia32')
    greenworks = require('./lib/greenworks-win32');
} else if (process.platform == 'linux') {
  if (process.arch == 'x64')
    greenworks = require('./lib/greenworks-linux64');
  else if (process.arch == 'ia32')
    greenworks = require('./lib/greenworks-linux32');
}
```

然后第 32 行开始直接使用 `greenworks.ugcGetItems = ...`。如果平台不匹配或
`require('./lib/...')` 失败，`greenworks` 仍是 `undefined`，这里会抛
`TypeError`；但前面通常已经在 `require` 阶段抛了 `MODULE_NOT_FOUND`。

本作 `lib/` 只有：

```
greenworks-win32.node   1,053,184 B
greenworks-win64.node   1,420,800 B
```

没有 Linux/macOS 的 `.node`。所以即使 `process.platform` 是 `linux`、`arch` 是
`x64`，也会在 `require('./lib/greenworks-linux64')` 处失败。

### 4.4 失败后的结果

`OrangeGreenworks.js` 的 catch 只包住 `require`：

- `require` 抛错 → `$.greenworks = false` → 跳过整个初始化块 → 默认
  `isSubscribedApp` 返回 false；
- `require` 返回真值但 `initAPI` 抛错 → 不在 catch 内，IIFE 中断，
  `OrangeGreenworks` 全局可能未赋值；本作在 v2 走不到这一步，因为 `require`
  会先失败。（历史口径：打开 `rpg_steam_compat` 后 `require` 已被替身接走，本段前提不再成立，见文首实施状态。）

---

## 5. TynMV-0.2 的运行语义

### 5.1 会话与注入顺序

`TynMV-0.2` = MV `v2`。`RpgMakerActivity` 的注入：

```
sessionConfig
+ effekseerStub（仅 MZ）
+ <script src="/__tyranor__/nwjs_polyfill.js"></script>
+ <script src="/__tyranor__/nwjs_polyfill_v1.js"></script>
+ <script src="/__tyranor__/nwjs_polyfill_v2.js"></script>
+ <script src="/__tyranor__/steam_compat.js"></script>   ← 仅 rpg_steam_compat 打开时
+ 哨兵脚本
```

（历史口径：开关打开时会多一个兼容层外链，顺序即上面的末尾；见文首实施状态与
`ARCHITECTURE.md` 对应段落。）

base 脚本在 `</head>` 前同步执行，v1/v2 依次执行；随后浏览器才解析 `<body>` 里的
`rpg_core.js`、…、`plugins.js`、`main.js`。

### 5.2 基础垫片把 `Utils.isNwjs()` 钉为 false

`engine/src/main/assets/rpgmaker/__nwjs_polyfill.js:11-27`：

```js
function pinIsNwjs() {
    try {
        if (window.Utils && typeof window.Utils.isNwjs === "function" && window.Utils.isNwjs() !== false) {
            var src = "";
            try { src = window.Utils.isNwjs.toString(); } catch (e2) {}
            if (src.indexOf("return false") === -1) window.Utils.isNwjs = function () { return false; };
        }
        if (window.StorageManager && typeof window.StorageManager.isLocalMode === "function") {
            try {
                if (window.StorageManager.isLocalMode() !== false) window.StorageManager.isLocalMode = function () { return false; };
            } catch (e3) {}
        }
    } catch (e) {}
}
pinIsNwjs();
var pinTimer = setInterval(function(){ pinIsNwjs(); ... }, 100);
window.addEventListener("load", function(){ pinIsNwjs(); ... });
```

游戏自身的 `Utils.isNwjs` 本来是：

```js
// js/rpg_core.js:206-208
Utils.isNwjs = function() {
    return typeof require === 'function' && typeof process === 'object';
};
```

在 TynMV v2 里 `require` 和 `process` 都存在（base 垫片会造 `process`，v2 会装
真 `require`），所以**如果没有 pin，它会是 `true`**。pin 的存在把它改成 false。

`StorageManager.isLocalMode` 又直接委托给 `Utils.isNwjs`：

```js
// js/rpg_managers.js:669-671
StorageManager.isLocalMode = function() {
    return Utils.isNwjs();
};
```

所以 pin 同时把存档模式固定在 Web 存档。

仓库文档明确记录了这一语义：

- `SPEC.md:330`：TynMV-0.1 / TynMV-0.2 的 `isLocalMode()` **仍保持 false**，
  存档按游戏隔离；
- `SPEC.md:334`：`nw.App.argv`、`nw.App.quit()`、`chrome.runtime.reload()` 一类
  调用被 `Utils.isNwjs()` 门控，**宿主把它钉为 false 后不可达**。

这不是 TynMV-0.2 的疏漏，而是当前 MV 三条链路共用的存档/环境策略。

### 5.3 pin 与插件加载的时序

有两种可能：

**A. pin 先于 `OrangeGreenworks.js` 执行**
- `Utils.isNwjs()` 返回 false；
- `OrangeGreenworks.js` 的 `if (Utils.isNwjs())` 整段跳过；
- `isSubscribedApp` 保持默认 `false`。

**B. `OrangeGreenworks.js` 抢在 pin 之前执行**
- 此时 `Utils.isNwjs()` 为 true（`require`、`process` 都在）；
- 进入 `require('./greenworks')`；
- v2 的 `require` 在游戏根找到 `greenworks.js`，执行到
  `require('./lib/greenworks-linux64')` 失败；
- catch 后 `$.greenworks = false`；
- `isSubscribedApp` 仍是默认 `false`。

两条路径的最终结果相同：**false**。所以不需要精确知道 100ms 定时器与
3.5 MB `plugins.js` 解析谁先谁后；结论不受影响。

### 5.4 v2 的 `require` 与模块表

v2 只有在 `TyranorFs` 桥存在时才接管 fs/require
（`__nwjs_polyfill_v2.js:694-724`、`RpgMakerActivity.kt:488-506`）。本作是 v2，
桥存在。

`TyranorFs.baseDir()` 返回网页根：

```kotlin
// engine/.../rpgmaker/RpgMakerFsBridge.kt:143-145
/** __dirname 的取值：网页根（游戏 www/ 目录）。 */
@JavascriptInterface
fun baseDir(): String = contentRoot.absolutePath
```

v2 的 `makeRequire(baseDir)`：

```js
// __nwjs_polyfill_v2.js:1250-1279（节选）
function makeRequire(fromDir) {
    var req = function (name) {
        var n = String(name);
        if (n === "fs") return realFs;
        if (nodeModules[n]) return nodeModules[n];
        if (n.charAt(0) === "." || n.charAt(0) === "/" || /^[a-zA-Z]:[\\/]/.test(n)) {
            var abs = resolveModulePath(n, fromDir);
            if (abs) return loadModule(abs);
            var missing = nodeErr("MODULE_NOT_FOUND", ...);
            console.warn("[nw-polyfill-v2] require: " + missing.message);
            throw missing;
        }
        if (baseRequire && baseRequire !== req) {
            try { return baseRequire(n); } catch (e) {}
        }
        return {};
    };
    ...
}
```

`resolveModulePath` 的候选是：

```js
var cands = [abs, abs + ".js", abs + ".json", abs + ".cjs",
    joinPath(abs, "index.js"), joinPath(abs, "index.json")];
```

**没有 `.node` 候选**。所以：

- `require('./greenworks')` 命中 `greenworks.js`（`.js` 候选）；
- `require('./lib/greenworks-linux64')` 找不到（没有 `.node` 候选，实际也没有
  Linux 二进制）；
- 即使显式写 `.node`，`loadModule` 也会把二进制当文本 `new Function(...)` 执行，
  不能加载原生插件。

v2 的内建模块表 `nodeModules`（`__nwjs_polyfill_v2.js:2158-2178`）只有：

```
nw, crypto, zlib, assert, stream, string_decoder, timers, vm,
punycode, constants, assert/strict, timers/promises, process
```

**没有 `greenworks`，也没有 `steamworks`**。整个 `engine/src/main/assets` 里也没有
这两个模块的实现（只有文档提到 JoiPlay 的模块）。

`process.platform` 由 base 垫片设置：

```js
// __nwjs_polyfill.js:30-35
if (typeof window.process === "undefined") window.process = {};
var proc = window.process;
try {
    if (!proc.mainModule) proc.mainModule = { filename: "/game/www/index.html", loaded: true };
    if (!proc.platform) proc.platform = "linux";
    if (!proc.arch) proc.arch = "x64";
    ...
}
```

所以游戏根的 `greenworks.js` 会走 `linux` 分支，去 require 一个不存在的
`greenworks-linux64`。

### 5.5 v2 的 `window.require` 包装

```js
// __nwjs_polyfill_v2.js:1287-1303（节选）
try { window.require = makeRequire(baseDir); } catch (e3) {}
try { if (typeof globalThis !== "undefined") globalThis.require = window.require; } catch (e4) {}
try {
    var wrappedRequire = window.require;
    window.require = function (name) {
        var n = String(name);
        var isPathLike = n.charAt(0) === "." || n.charAt(0) === "/" || /^[a-zA-Z]:[\\/]/.test(n);
        if (!isPathLike && n !== "fs" && KNOWN_BUILTINS.indexOf(n) < 0) {
            console.warn("[nw-polyfill-v2] require: '" + n + "' is not a game module nor a builtin; stubbed as {}");
        }
        return wrappedRequire(n);
    };
    ...
} catch (e5) {}
```

`require('./greenworks')` 是 path-like，不会走“未知裸模块名”警告；它会实际读取
`greenworks.js`。失败时会打：

```
[nw-polyfill-v2] require failed: <path>\greenworks.js :: ...
[nw-polyfill-v2] require: Cannot find module './lib/greenworks-linux64' (from <path>)
```

然后 `OrangeGreenworks.js` 捕获并打 `Greenworks failed to load...`。

### 5.6 为什么不能简单把 `isNwjs` 翻成 true

即使只把 `Utils.isNwjs` 改成 true：

1. `StorageManager.isLocalMode()` 会跟着变 true（它委托 `Utils.isNwjs`）；
2. MV 会从 Web 存档切到本地文件存档（`StorageManager.saveToLocalFile`），
   存档路径、`DataManager.isThisGameFile` 的语义都会变；
3. `SPEC.md:330` 记录的“按游戏隔离存档、只比 `globalId`”的现有行为会被打破；
4. `OrangeGreenworks.js` 仍然会在 `require('./greenworks')` 失败后回到 false；
5. 所以“只翻 isNwjs”既不能过校验，还会引入存档回归。（历史口径：现行实现先用独立门控把存档模式钉成 false、钉不住即 fail-closed，故 1-3 条不再成立，见文首实施状态。）

要过校验，必须再加一个**假 greenworks**（让 `require('./greenworks')` 返回一个
`isSubscribedApp() => true` 的对象）——那就是 JoiPlay 的路线，属于绕过正版校验，
见 §9。（历史口径：后续以默认关闭的 `rpg_steam_compat` 提供了这条路线；本段描述的是
当时的实现选择。）

### 5.7 排除的其他解释

| 假设 | 结论 |
| --- | --- |
| 缺图片/音频导致校验失败 | 否。校验在 `data/`/`js/` 脚本层；false 分支由脚本直接触发，不依赖资源 |
| `OrangeGreenworks` 重复条目导致 | 否。`PluginManager.setup` 按名字去重，同名只加载一次 |
| 插件加载顺序导致 | 不是决定因素。TynMV 没有假 greenworks，换顺序也只会到同一个 `require` 目标 |
| 游戏核心 1.6.1 与 TynMV 覆盖层不匹配 | v2 不覆盖核心；`Utils.isNwjs` 仍是游戏原生实现，由 pin 改写 |
| `process.platform` 改成 win32 就能加载 `.node` | 否。本作只有 Windows `.node`；WebView 不能加载原生插件，v2 也没有 `.node` 解析 |
| 只把 `isNwjs` 翻成 true 就能过 | 否。`require('./greenworks')` 仍失败，而且 `StorageManager.isLocalMode()` 会跟着变 true，改变存档模式 |

---

## 6. JoiPlay 的通过机制

### 6.1 总体架构

JoiPlay 在 Android WebView 里用两层仿真 NW.js：

1. **JS 注入层**：`nwjsapi.js`（browserify bundle，提供全局 `require`）、
   `globals.js`（装配 `process`/`nw`/`Buffer`/`greenworks`/`Storage` 劫持）、
   `webgl.js`；
2. **原生桥层**：`NWJSApi`（`HTMLActivity.java:904`
   `addJavascriptInterface(nVar, "NWJSApi")`），处理 fs/存档/网络等。

它没有真的 NW.js/Node 进程；`require` 是 bundle 里的模块表 + 原生桥兜底。

### 6.2 `JoiMV.js` 把环境改成“NW.js + 移动端”

`assets_html/js/plugins/JoiMV.js:70-85`：

```js
var _storageManager_isLocalMode = StorageManager.isLocalMode;
StorageManager.isLocalMode = function() {
    return true;
};

Utils.isMobileDevice = function() {
    return false;
};

Utils.isAndroidChrome = function() {
    return false;
};

Utils.isNwjs = function() {
    return true;
};
```

注意它把 `StorageManager.isLocalMode` 改成 true，是因为 JoiPlay 的存档走
`NWJSApi.saveFile/getFile`（`globals.js` 劫持 `Storage.prototype`），不是走
MV 的本地文件路径；这和 Tyranor 的 Web 存档模式是两套架构。

### 6.3 `globals.js` 预载 greenworks

`assets_html/globals.js:1-5`：

```js
var process = require('process')
var nw = require('nw')
nw.gui = require('nw.gui')

var greenworks = require('greenworks')
```

顶层 `var greenworks` 在注入脚本的全局作用域里成为 `window.greenworks`；
`require('greenworks')` 命中 bundle 里的假模块。

### 6.4 假 greenworks 模块

`assets_html/node_modules/greenworks/index.js`（也是 `nwjsapi.js` 里
`"greenworks"` 模块的源码）核心：

```js
greenworks.initAPI = function(){ return true; };
greenworks.init = function(){ return true; };
greenworks.isSteamRunning = function(){ return true; };
greenworks.restartAppIfNecessary = function(appId){ return false; };
greenworks.getAppId = function(){ return 45187; };
greenworks.getAppBuildId = function(){ return 45187; };
greenworks.getSteamId = function(){
  return {
    ...
    screenName: "JoiPlay",
    ...
  }
};
greenworks.isSubscribedApp = function(appId){return true;};
greenworks.isAppInstalled = function(appId){return true;};
...
module.exports = greenworks;
```

关键：

- `initAPI` / `isSteamRunning` / `isSubscribedApp` 全部无条件 true；
- `getAppId` 返回 45187（与《神树残响》的 2961460 无关），说明这是通用假模块；
- `isSubscribedApp(appId)` **完全忽略 appId**，任何游戏都返回 true；
- `getSteamId().screenName` 固定 `"JoiPlay"`，所以游戏日志里会打印
  `Steam User: JoiPlay`。

### 6.5 `./greenworks` 别名

`nwjsapi.js` 的 browserify 模块表里除了 `"greenworks"`，还注册了：

```
"./greenworks"
"./greenworks/greenworks"
"./js/libs/greenworks"
```

其中 `"./greenworks"` 模块体是：

```js
var greenworks = require("greenworks")
module.exports = greenworks;
```

所以游戏里的 `require('./greenworks')` 不会去读游戏根目录的 `greenworks.js`，
而是命中别名，拿到假模块。这是 JoiPlay 与 TynMV 的**决定性差异**。

### 6.6 插件顺序

JoiPlay 的响应工厂会改写 `js/plugins.js`，把内置插件插到 `$plugins` 前面：

- `smali/a.smali:5605` 命中 `"plugins.js"`；
- `smali/a.smali:5715` 内置 `"JoiMV"`；
- `smali/a.smali:6023` 查找 `"FOSSIL"`（预加载器例外）；
- `smali/a.smali:6053/6065` 找到 FOSSIL 时 `addAll(1, ...)`，否则 `addAll(0, ...)`；
- `smali/a.smali:6071` 再把 `PluginOverridesMZ` 追加到末尾。

所以 JoiMV 通常排在游戏插件之前执行，`Utils.isNwjs = () => true` 在
`OrangeGreenworks.js` 之前生效。即使顺序反过来，JoiPlay 的全局 `require`/`process`
也会让原生 `Utils.isNwjs()` 返回 true；JoiMV 只是把这一点显式化。

### 6.7 日志证据

游戏根 `log.txt` 是 JoiPlay 的 console 输出（每行带 `JoiPlay-->` 前缀）。
679 行、5 次启动，5 次都出现：

```
Steam User:  JoiPlay from http://127.0.0.1:4263/js/plugins/OrangeGreenworks.js line 129
```

行号：6、148、284、320、369。

同一日志里搜索失败关键词：

- `Greenworks failed`
- `failed to load`
- `Steam isn't running`
- `MODULE_NOT_FOUND`
- `is not a game module`

**均无命中**。这说明 JoiPlay 走的是假模块的成功路径，而不是“真 greenworks
加载失败后仍然放行”。日志里的 URL 也确认游戏加载的是它自己的
`js/plugins/OrangeGreenworks.js`。

---

## 7. 对照：TynMV-0.2 vs JoiPlay vs 桌面 NW.js

| 环节 | 桌面 NW.js + Steam | TynMV-0.2（本作） | JoiPlay |
| --- | --- | --- | --- |
| 页面 `require` | Node `require` | base 垫片；v2 换成 `TyranorFs` 真 fs 的 `makeRequire` | browserify `require` + 模块表 + 原生桥 |
| `Utils.isNwjs()` | true | 被钉为 false（钉之前可能 true） | JoiMV 改成 true |
| `StorageManager.isLocalMode()` | true | false（Web 存档） | true（Storage 劫持到 NWJSApi） |
| `require('./greenworks')` | 根 `greenworks.js` → 对应平台 `.node`（Windows 为 `greenworks-win64`） | 根 `greenworks.js` → Linux 分支/无 `.node` 解析 → 失败 | 命中 `"./greenworks"` 别名 → 假模块 |
| greenworks 来源 | 真 Steamworks 原生模块 | 无 | `nwjsapi.js` 内置假模块 |
| `initAPI()` | 真 Steam 初始化 | 到不了/失败 | 假模块 true |
| `isSubscribedApp(2961460)` | 查真实许可证 | 默认桩 false | 假模块 true |
| 开场公共事件 145 | true 分支 | false 分支：提示 + 回标题 | true 分支 |
| 存档 | 本地文件 | Web 存档（按游戏隔离） | 原生桥 + Storage 劫持 |
| 原生 `.node` | 支持 | 不支持（WebView 无法加载，且 v2 无 `.node` 解析） | 不需要（假模块） |

---

## 8. 复现与验证

### 8.1 不启动游戏的行为复现

工作区脚本 [`tools/reproduce-orangegreenworks.js`](../tools/reproduce-orangegreenworks.js) 用 Node `vm` 加载真实的
`js/plugins/OrangeGreenworks.js`，只替换 `Utils.isNwjs`/`require`（运行：`node tools/reproduce-orangegreenworks.js <游戏根目录>`，
或设置 `EOTDT_GAME_DIR`；商业插件原文不入库，所以路径由参数给出）：

```js
const src = fs.readFileSync("D:/Games/EOTDT/js/plugins/OrangeGreenworks.js", "utf8");

function run(isNwjs, requireImpl) {
  const sandbox = {
    console: { log() {}, error() {}, warn() {} },
    Utils: { isNwjs: () => isNwjs },
    require: requireImpl,
  };
  sandbox.window = sandbox;
  sandbox.global = sandbox;
  vm.createContext(sandbox);
  vm.runInContext(src, sandbox, { filename: "OrangeGreenworks.js" });
  return sandbox.OrangeGreenworks.isSubscribedApp(2961460);
}
```

三种语义的结果：

```
A. TynMV 语义（Utils.isNwjs=false，greenworks 初始化跳过） -> false
B. 假设 isNwjs=true，但 require('./greenworks') 失败 -> false
C. JoiPlay 语义（isNwjs=true + 假 greenworks） -> true
```

这验证了：

- TynMV 的 pin 路径（A）直接 false；
- 即使绕过 pin（B），`require` 失败后仍 false；
- 只有“isNwjs=true + 假 greenworks”（C）才会 true。

脚本不修改游戏文件，只读取插件源码。

### 8.2 静态核对命令（可复跑）

```powershell
# 公共事件 145
$j = Get-Content 'D:\Games\EOTDT\data\CommonEvents.json' -Raw | ConvertFrom-Json
$j | Where-Object { $_.id -eq 145 } | ConvertTo-Json -Depth 6

# 所有 isSubscribedApp 出现点
Get-ChildItem 'D:\Games\EOTDT\data\*.json' | ForEach-Object {
  $t = [IO.File]::ReadAllText($_.FullName)
  $n = ([regex]::Matches($t, 'isSubscribedApp')).Count
  if ($n -gt 0) { "$($_.Name): $n" }
}

# 插件清单里的 OrangeGreenworks
Select-String -Path 'D:\Games\EOTDT\js\plugins.js' -Pattern 'OrangeGreenworks'

# TynMV 的 pin
Select-String -Path 'engine\src\main\assets\rpgmaker\__nwjs_polyfill.js' -Pattern 'pinIsNwjs|isNwjs'
Select-String -Path 'engine\src\main\assets\rpgmaker\__nwjs_polyfill_v2.js' -Pattern 'isNwjs|greenworks|nodeModules'

# JoiPlay 的假模块与别名
Select-String -Path 'D:\code\joiplay\joi-dex-逆向成果\assets_html\nwjsapi.js' -Pattern 'isSubscribedApp|greenworks'
```

### 8.3 真机验证建议（本次未执行）

如果要在 TynMV 上确认走的是 A 还是 B：

1. `adb logcat` 过滤 `RpgMakerActivity`，确认启动日志里的
   `polyfill=[... nwjs_polyfill.js, nwjs_polyfill_v1.js, nwjs_polyfill_v2.js]`；
2. 过滤 `nw-polyfill-v2`：
   - 若看到 `require failed: ...\greenworks.js`，说明走 B（pin 尚未生效，
     实际尝试了 require，失败）；
   - 若完全没有 `greenworks` 相关日志，说明走 A（pin 已生效，整段跳过）；
3. 过滤 `Greenworks failed to load`（`OrangeGreenworks.js` 的 catch 日志）：
   - 出现则说明进了 `if (Utils.isNwjs())` 且 require 失败；
   - 不出现则说明 `Utils.isNwjs()` 为 false 或从未进分支。
4. 无论 A/B，游戏都会在执行公共事件 145 时显示提示并回到标题。

---

## 9. 兼容边界与建议

### 9.1 这不是“引擎兼容 bug”

从游戏视角：

- 它要求 Steam 所有权；
- 它用 `OrangeGreenworks` 读 Steamworks；
- 没有 Steam 就显示提示并回标题。

从 TynMV 视角：

- 它如实提供 WebView 环境；
- 它不伪造 `Utils.isNwjs` 之外的 Steam 身份；
- 它没有 greenworks/steamworks 模块；
- 所以 `isSubscribedApp` 为 false 是**正确**的环境反馈，不是加载失败。

### 9.2 为什么我不把 JoiPlay 的假模块搬过来

要让 TynMV 过这个检查，最小改法是：

1. 让 `Utils.isNwjs()` 为 true；
2. 在 `require` 里注册 `greenworks` / `./greenworks` 假模块；
3. 让 `isSubscribedApp()` 无条件返回 true。

这就是 JoiPlay 的做法，本质是**在引擎层绕过游戏的正版校验**。它会让任何
Steam 游戏都以为当前用户拥有该游戏，而不只是这一款。这个项目不应该把
“伪造 Steam 所有权”作为通用兼容层提交；我也不会实现它（历史口径：后续以默认关闭的 `rpg_steam_compat` 提供了可选实现，见文首实施状态；下面担心的 `isLocalMode` 变 true 已由独立的存档模式门控消解）。

另外，即使不考虑正版边界，第 1 步还会把 `StorageManager.isLocalMode()` 翻成
true，改变 MV 的存档路径与 `DataManager.isThisGameFile` 语义（见 §5.6），
不是一个“只加一行”的安全改动。

### 9.3 可行的替代路径

| 路径 | 说明 | 是否需要伪造校验 |
| --- | --- | --- |
| Winlator / 外置 Windows 环境 + Steam | 在 Windows 环境里跑 Steam 客户端，由真 Steam 完成所有权校验 | 否 |
| Steam Link / Remote Play | 串流已购副本到手机 | 否 |
| 开发者提供的非 Steam / 移动版 | 如果作者发布 DRM-free 或移动版 | 否 |
| 向开发者反馈 | 说明 Android/WebView 环境无法通过 Steam 检查，询问是否提供替代方案 | 否 |
| 保留当前行为 | 看到提示后回标题；不继续 | 否 |

### 9.4 如果只是想让提示消失

提示是游戏数据里的公共事件 145 和 17 处内联事件；改游戏数据（删事件/改条件）
属于修改游戏内容，不是引擎兼容层，也会破坏存档/剧情校验。不建议作为宿主方案。

---

## 10. 结论

1. **根因**：游戏在开场公共事件 145 里调用
   `OrangeGreenworks.isSubscribedApp(2961460)`；false 时显示
   “请使用steam打开游戏…”并 `SceneManager.goto(Scene_Title)`。
2. **TynMV-0.2 为什么 false**：基础 NW.js 垫片把 `Utils.isNwjs()` 钉为 false
   （`SPEC.md:330/334`），`OrangeGreenworks.js` 的 greenworks 初始化整段跳过；
   即使抢在 pin 之前执行，v2 也没有 greenworks 模块，`require('./greenworks')`
   会走到游戏根 `greenworks.js` 的 Linux 分支并失败，catch 后仍是 false。
3. **JoiPlay 为什么 true**：`JoiMV.js` 把 `Utils.isNwjs()` 改成 true，
   `nwjsapi.js` 内置假 greenworks（`isSubscribedApp() => true`）并注册
   `"./greenworks"` 等别名；`log.txt` 里 5 次 `Steam User: JoiPlay` 是直接证据。
4. **性质**：这是 Steam 所有权校验，不是 TynMV 的加载/兼容 bug；TynMV 的行为是
   如实的“无 Steam”反馈。
5. **建议**：不要在引擎里伪造 Steam 所有权；用 Winlator + 真 Steam、Steam Link、
   官方非 Steam/移动版等合法路径。（历史口径：该建议已被默认关闭的 `rpg_steam_compat`
   取代，见文首实施状态。）
6. **本次改动**：没有修改引擎代码；报告与复现脚本只存在于工作区。（历史口径：后续新增了默认关闭的 `rpg_steam_compat` 与兼容层。）（历史口径：后续
   新增了可选的 `__steam_compat.js` 兼容层与开关，默认关闭。）

---

## 附录 A：关键文件与行号索引

| 文件 | 行号 | 内容 |
| --- | --- | --- |
| `D:\Games\EOTDT\data\CommonEvents.json` | 事件 145 | `----检测----`：`isSubscribedApp(2961460)` + 提示 + `354` |
| `D:\Games\EOTDT\data\Map001.json` | 事件 13 第 0 页第 3 条 | `117 / 145` 调用 |
| `D:\Games\EOTDT\data\Map057.json` | 事件 7 第 0 页第 0 条 | `117 / 145` 调用 |
| `D:\Games\EOTDT\js\plugins.js` | 222、255 | 两处 `OrangeGreenworks`，均启用；`PluginManager.setup` 去重 |
| `D:\Games\EOTDT\js\plugins\OrangeGreenworks.js` | 103-107、111-126、128、256-262、352 | 默认桩、`if (Utils.isNwjs())`、`require('./greenworks')`、`initAPI`、全局赋值 |
| `D:\Games\EOTDT\greenworks.js` | 6、8-25、32 | `require('fs')`、平台分支、`lib/*.node` |
| `D:\Games\EOTDT\js\rpg_core.js` | 206-208 | `Utils.isNwjs = typeof require === 'function' && typeof process === 'object'` |
| `D:\Games\EOTDT\js\rpg_managers.js` | 669-671 | `StorageManager.isLocalMode()` 委托 `Utils.isNwjs()` |
| `D:\Games\EOTDT\js\rpg_managers.js` | 2801-2835 | `PluginManager.setup/loadScript`；同名去重、`async=false` |
| `D:\Games\EOTDT\js\rpg_objects.js` | 9368-9375 | `command117` → `setupChild(commonEvent.list)` |
| `D:\Games\EOTDT\js\rpg_objects.js` | 10488-10492 | `command354` → `SceneManager.goto(Scene_Title)` |
| `engine/src/main/assets/rpgmaker/__nwjs_polyfill.js` | 11-27、30-35、300-348 | pin `isNwjs`/`isLocalMode`；`process.platform="linux"`；`require` 桩 |
| `engine/src/main/assets/rpgmaker/__nwjs_polyfill_v2.js` | 1-6、694-724、1211-1303、2158-2182 | v2 真 fs/require、`TyranorFs`、模块表、`process` |
| `engine/src/main/java/com/core/rpgmaker/RpgMakerActivity.kt` | 283-291、348-371、403-410、488-506、1288-1304 | 会话判定、注入顺序、TyranorFs、资产常量 |
| `engine/src/main/java/com/core/rpgmaker/RpgMakerFsBridge.kt` | 143-149 | `baseDir()`/`dataDir()` |
| `SPEC.md` | 330、334 | `isLocalMode` 保持 false；`isNwjs` 钉 false |
| `ARCHITECTURE.md` | 124 | base→v1→v2 注入顺序与哨兵 |
| `CONTEXT.md` | 111-112 | TynMV/TynMZ 术语 |
| `D:\code\joiplay\...\assets_html\js\plugins\JoiMV.js` | 70-85 | `isLocalMode=true`、`isNwjs=true` |
| `D:\code\joiplay\...\assets_html\globals.js` | 1-5 | 预载 `process`/`nw`/`greenworks` |
| `D:\code\joiplay\...\assets_html\nwjsapi.js` | 37109、37158、37230 | 假 greenworks 模块、`isSubscribedApp`、`./greenworks` 别名 |
| `D:\code\joiplay\...\smali\a.smali` | 5605、5715、6023、6053、6065、6071 | `plugins.js` 改写、JoiMV、FOSSIL 例外、插入位置 |
| `D:\Games\EOTDT\log.txt` | 6、148、284、320、369 | `Steam User: JoiPlay` |

---

## 附录 B：18 个 `isSubscribedApp` 出现点

| # | 文件 | 地图名 | 事件 | 页触发 | 指令索引 |
| --- | --- | --- | --- | --- | --- |
| 1 | `CommonEvents.json` | — | 145 | 2/1 | — |
| 2 | `Map062.json` | 房间 | 13 | 3 | 73 |
| 3 | `Map090.json` | 骑士训练场 | 40 | 1 | 137 |
| 4 | `Map090.json` | 骑士训练场 | 43 | 1 | 137 |
| 5 | `Map090.json` | 骑士训练场 | 44 | 1 | 137 |
| 6 | `Map198.json` | 地下神树B区 | 32 | 1 | 427 |
| 7 | `Map198.json` | 地下神树B区 | 36 | 1 | 427 |
| 8 | `Map198.json` | 地下神树B区 | 37 | 1 | 427 |
| 9 | `Map334.json` | 王宫大廊 | 1 | 1 | 93 |
| 10 | `Map334.json` | 王宫大廊 | 24 | 1 | 93 |
| 11 | `Map334.json` | 王宫大廊 | 29 | 1 | 93 |
| 12 | `Map479.json` | 祭坛 | 6 | 1 | 494 |
| 13 | `Map479.json` | 祭坛 | 29 | 1 | 494 |
| 14 | `Map479.json` | 祭坛 | 30 | 1 | 494 |
| 15 | `Map490.json` | 茜茜之梦 | 3 | 3 | 0 |
| 16 | `Map502.json` | 爱拉之梦 | 34 | 3 | 0 |
| 17 | `Map520.json` | 赫卡特之梦 | 2 | 3 | 0 |
| 18 | `Map669.json` | 切换用6-5 | 10 | 3 | 232 |

公共事件 145 的调用点：

- `Map001.json`（测试）事件 13 第 0 页第 3 条；
- `Map057.json`（教堂大厅）事件 7 第 0 页第 0 条。

---

## 附录 C：关键代码/数据摘录

### C.1 公共事件 145

见 §3.1。

### C.2 `OrangeGreenworks.js`

```js
// 103-107
$.isSubscribedApp = function(appId) {
    return false;
};

if (Utils.isNwjs()) {
    $.initialized = false;
    try {
        $.greenworks = require('./greenworks');
    } catch (e) {
        $.greenworks = false;
        console.log('Greenworks failed to load...');
        console.error(e);
    }
    ...
}
```

```js
// 256-262
$.isSubscribedApp = function(appId) {
    if (!$.isSteamRunning()) {
        console.log('Steam isn\'t running');
        return false;
    }
    return $.greenworks.isSubscribedApp(appId);
};
```

```js
// 352
OrangeGreenworks = Hudell.OrangeGreenworks;
Imported.OrangeGreenworks = 1.2;
```

### C.3 TynMV pin

见 §5.2。

### C.4 v2 `resolveModulePath`

```js
var cands = [abs, abs + ".js", abs + ".json", abs + ".cjs",
    joinPath(abs, "index.js"), joinPath(abs, "index.json")];
```

没有 `.node`。

### C.5 JoiPlay 假 greenworks

```js
greenworks.initAPI = function(){ return true; };
greenworks.isSteamRunning = function(){ return true; };
greenworks.isSubscribedApp = function(appId){return true;};
```

### C.6 JoiPlay 别名

```
"greenworks"
"./greenworks"
"./greenworks/greenworks"
"./js/libs/greenworks"
```

`"./greenworks"` 模块体：

```js
var greenworks = require("greenworks")
module.exports = greenworks;
```

---

## 附录 D：术语表

| 术语 | 含义 |
| --- | --- |
| **TynMV** | Tyranor Next 对 RPG Maker MV 的重新实现；`TynMV-0.1`/`TynMV-0.2` 是显示名，存储值分别是 `v1`/`v2` |
| **TynMV-0.2** | 当前的 MV `v2` 会话；注入 base + v1 + v2 NW.js 兼容层，使用游戏自带的 1.6.1 核心 |
| **NW.js 垫片/polyfill** | 在 WebView 里模拟 NW.js/Node 的 `require`、`process`、`nw`、`Buffer`、`fs` 等 |
| **`Utils.isNwjs()`** | MV 判断是否运行在 NW.js 的函数；桌面为 true，TynMV 钉为 false |
| **`StorageManager.isLocalMode()`** | MV 判断是否本地文件存档；委托 `Utils.isNwjs()` |
| **greenworks** | Greenheart Games 的 Steamworks Node 绑定；`initAPI`、`isSubscribedApp` 等 |
| **Steamworks** | Valve 的 Steam 客户端 API |
| **`isSubscribedApp(appId)`** | Steamworks 的“当前用户是否拥有该 App”查询；本作传 2961460 |
| **JoiPlay** | Android 上的 RPG Maker/HTML 游戏运行器；用 NWJSAPI 桥 + JS 注入仿真 NW.js |
| **`TyranorFs`** | Tyranor v2 注册给 WebView 的真文件系统桥（`RpgMakerFsBridge` 的 JS 接口名） |

---

## 附录 E：调查过程

1. 检查仓库状态、分支、未跟踪文件；按要求创建
   `analyze-eotdt-steam-check` 工作树。
2. 列出 `D:\Games\EOTDT`，读取 `package.json`、`steam_appid.txt`、`index.html`、
   `main.js`、`lib/`、`js/plugins`。
3. 解析 `js/plugins.js`：266 个条目、223 启用、43 禁用；定位两处
   `OrangeGreenworks`。
4. 搜索 `isSubscribedApp`、`greenworks`、`Steam`、`正版`、`验证` 等关键词；
   定位公共事件 145 和 17 处内联检查。
5. 解析 `CommonEvents.json` 的 145、`Map001`/`Map057` 的调用、9 张地图的
   内联检查；读取 `command117`/`command354` 的实现。
6. 读取 Tyranor 的 `RpgMakerActivity`、`RpgMakerFsBridge`、
   `__nwjs_polyfill.js`、`__nwjs_polyfill_v1.js`、`__nwjs_polyfill_v2.js`；
   核对 `SPEC.md` 的存档/垫片约束。
7. 读取 JoiPlay 的 `JoiMV.js`、`globals.js`、`nwjsapi.js`、假 greenworks、
   `a.smali` 插件插入逻辑；统计 `log.txt` 的 5 次 `Steam User: JoiPlay`。
8. 写 [`tools/reproduce-orangegreenworks.js`](../tools/reproduce-orangegreenworks.js)，用真实插件源码复现 A/B/C 三种语义。
9. 汇总为本报告。

没有执行的步骤：TynMV 真机运行、logcat 抓取、桌面 Steam 运行、完整游戏
（缺图片/音频）、JoiPlay 重跑。

---

## 附录 F：未验证项与风险

1. **没有 TynMV 真机日志**：本文关于 TynMV 的结论来自静态代码；实际走 A（pin 已生效）
   还是 B（pin 前执行、require 失败）取决于设备时序，但两条路径都得到 false。
2. **`log.txt` 是 JoiPlay 的日志**，不是 TynMV 的；它只能证明 JoiPlay 路径，不能
   反推 TynMV 的实际日志。
3. **游戏缺图片/音频**：无法完整跑完开场；但校验逻辑在 `data/` 与 `js/` 的脚本层，
   不依赖图片/音频内容，不影响根因判断。
4. **没有桌面 Steam 实测**：桌面 NW.js + Steam 的对照来自代码语义，不是本机运行结果。
5. **没有穷尽加密/未拷贝资源**：本文只统计了 `data/*.json` 和 `js/` 明文中的
   `isSubscribedApp`；不排除未拷贝或加密内容里还有其他校验。
6. **JoiPlay 版本差异**：资料是 1.21.000-patreon；其他版本的假模块/别名可能不同，
   但本文引用的源码与日志都来自该版本。
7. **没有修改引擎代码**：因此没有编译、单测、lint 或设备回归结果；这份报告是
   分析文档，不是功能实现。

---

## 附录 G：一句话问答

- **为什么 TynMV-0.2 过不了？**
  游戏问 `OrangeGreenworks.isSubscribedApp(2961460)`，TynMV 的 `Utils.isNwjs()`
  被钉为 false，greenworks 初始化被跳过，默认桩返回 false；即使不跳过，v2 也没有
  greenworks 模块，`require('./greenworks')` 会失败。
- **为什么 JoiPlay 能过？**
  JoiPlay 把 `Utils.isNwjs()` 改成 true，并让 `require('./greenworks')` 命中一个
  `isSubscribedApp() => true` 的假模块；日志里的 `Steam User: JoiPlay` 就是证据。
- **是引擎 bug 吗？**
  不是。这是游戏主动做的 Steam 所有权校验；TynMV 的行为是如实的“无 Steam”。
- **能修吗？**
  可以伪造一个假 greenworks 让它过，但那是绕过正版校验，不应作为宿主兼容层（历史口径：后续以默认关闭的 `rpg_steam_compat` 提供这条可选路径，见文首实施状态）；
  合法路径是 Winlator + 真 Steam、Steam Link、官方非 Steam/移动版。
