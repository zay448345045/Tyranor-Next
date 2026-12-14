# Minori 宿主启动协议

主 App（Tyranor Next）与 Minori 外置宿主（[SIRENA-Core/Tyranor-Next-Minori](https://github.com/SIRENA-Core/Tyranor-Next-Minori)）之间的启动约定，协议版本 `1`。主 App 侧实现见 [MinoriExternalEngineModule](../app/src/main/java/com/tyranor/next/core/engine/external/MinoriExternalEngineModule.kt) 与 [MinoriSettings](../app/src/main/java/com/tyranor/next/core/settings/MinoriSettings.kt)。

目标是新增作品兼容时只改宿主并发版。主 App 不维护作品清单，不判断作品版本、汉化形态、密钥或入口脚本。

## 1. 组件

| 项目 | 值 |
| --- | --- |
| 包名 | `com.tyranor.next.minori` |
| Activity | `com.tyranor.next.minori.MinoriLaunchActivity`（exported） |
| Action | `com.tyranor.next.minori.action.RUN` |
| `versionCode` | 主 App 最低要求 `2`；按本协议接收（标准 extra 与设置 JSON）的首个版本应为 `3` |
| Release | 标签 `v<版本>`，资产名固定 `Tyranor-Next-Minori.apk` |

主 App 用显式组件启动，不回退到隐式 Intent。宿主需要自行取得读取游戏目录的权限（所有文件访问）。

## 2. Intent extras

前缀统一为 `com.tyranor.next.extra.`。

| 名称 | 类型 | 必带 | 语义 |
| --- | --- | --- | --- |
| `PROTOCOL_VERSION` | int | 是 | 当前为 `1` |
| `ENGINE` | String | 是 | 固定 `minori` |
| `GAME_ID` | String | 是 | 主 App 游戏库中的条目标识（路径或 `content://` URI）。只用于日志与诊断，**不得**用来区分存档 |
| `GAME_NAME` | String | 是 | 游戏库显示名，最长 200 字符，可能为空串。只用于展示，不参与识别或密钥计算 |
| `GAME_DIR` | String | 是 | 游戏目录的规范化绝对路径 |
| `SETTINGS_JSON` | String | 是 | 见第 3 节 |
| `LOCALE` | String | 是 | 主 App 界面语言的 BCP 47 标签（如 `zh-CN`、`ja`、`en`；跟随系统时可能是 `zh-Hans-CN` 一类）。用于宿主自身的提示界面，与游戏语言无关 |

主 App **不发送**以下内容，由宿主决定：

- `GAME_KEY`：宿主解析作品身份后派生。已发布版本的公式为 `hex(SHA-256(profile + "\0" + canonicalPath)[0..12])`，沿用它才能读到原有存档。
- `LAUNCH_TARGET`、`PROFILE`：作品身份与入口脚本由宿主从封包数据推断。

### 过渡兼容键

`versionCode=2` 的宿主只读旧前缀，主 App 因此同时发送以下两项：

| 名称 | 取值 |
| --- | --- |
| `com.tyranor.next.minori.extra.GAME_DIR` | 同 `GAME_DIR` |
| `com.tyranor.next.minori.extra.LANGUAGE` | 同 `SETTINGS_JSON.gameLanguage` |

`versionCode` ≥ 3 的宿主应读取标准 extra 与 `SETTINGS_JSON`，忽略旧键。`versionCode=2` 的宿主不读设置 JSON，主 App 里除游戏语言以外的设置对它不生效。主 App 最低版本升到 `3` 后删除这两项。

## 3. `SETTINGS_JSON`

一个 JSON 对象。除 `gameLanguage` 外，**字段缺省表示「保留宿主现值」**：游戏内设置界面改过的值不会被覆盖。只有用户在主 App 里明确设置过的项才出现。

| 字段 | 类型 | 取值 | 主 App 默认 | 宿主应用方式（现有引擎字段） |
| --- | --- | --- | --- | --- |
| `gameLanguage` | string | `auto` / `ja` / `zh-CN` | `auto`，总是下发 | `auto` 检测到汉化数据时用汉化版，否则原版；`ja` 忽略汉化数据；`zh-CN` 缺汉化数据时明确报错 |
| `textSpeed` | int | 0..100，越大越快 | 不下发 | `messageSpeedTBR = 100 - textSpeed` |
| `readTextSpeed` | int | 0..100，越大越快 | 不下发 | `messageSpeedRead = 100 - readTextSpeed` |
| `autoSpeed` | int | 0..100，越大越快 | 不下发 | `messageSpeedAutoPlay = 100 - autoSpeed` |
| `bgmVolume` | int | 0..100 | 不下发 | `volumeBGM = 值`，并令 `muteBGM = 0` |
| `voiceVolume` | int | 0..100 | 不下发 | `volumeVoice = 值`，并令 `muteVoice = 0` |
| `seVolume` | int | 0..100 | 不下发 | `volumeSE = 值`，并令 `muteSE = 0` |
| `stopVoiceOnAdvance` | boolean | | 不下发 | `stopVoiceAtNext` |
| `screenEffects` | boolean | | 不下发 | `screenEffect` |
| `spriteAnimation` | boolean | | 不下发 | `animation` |
| `quickBar` | boolean | | 不下发 | `quickbar.tsv` 的 `enabled` |

示例（用户只改了语言、自动播放速度和快捷栏）：

```json
{"gameLanguage":"ja","autoSpeed":70,"quickBar":false}
```

### 应用时机

宿主在引擎读取设置之前，把出现的字段写入该游戏的 `settings.tsv` / `quickbar.tsv`，缺省字段保持原值（没有历史值时用引擎默认）。游戏运行中用户仍可在游戏内修改；下次启动时主 App 下发的字段再次覆盖。

## 4. 容错与版本演进

- 不认识的 JSON 字段和 extra：忽略，不报错。
- 已知字段类型不对或字符串取值不认识：忽略该字段；`gameLanguage` 按 `auto`。数值超出 0..100 时夹到范围内。
- `SETTINGS_JSON` 缺失、为空或不是合法 JSON 对象：按空对象处理（语言 `auto`），记录日志，继续启动。
- 新增可选字段或 extra 不提升 `PROTOCOL_VERSION`。只有旧宿主无法安全忽略的改动才提升版本号，同时主 App 提高最低 `versionCode`。
- 宿主收到比自己支持的更高的 `PROTOCOL_VERSION`：提示用户更新 Minori 宿主，不猜测执行。

## 5. 目录与失败处理

- 宿主自行规范化 `GAME_DIR`，要求位于可共享存储、不在 `Android/data` 与 `Android/obb` 内，且 `scr.paz` 可读。游戏目录只读。
- 缺密钥、索引损坏、入口不明或指令未实现时，由宿主显示原因并返回，不静默退回。
- 存档、系统进度和缩略图保存在宿主私有目录，主 App 不读写。
