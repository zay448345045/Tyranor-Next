# 第三方模块协议示例

独立 Android APK，用于验收配置参数、文件导入、文件存档和游玩时长。示例独立构建，使用测试目录模拟游戏。模块声明见 `src/main/res/raw/tyranor_runtime.json`。

从仓库根目录构建（使用已配置的 Android SDK 与 JDK 17）：

```sh
ANDROID_HOME=/path/to/sdk ./gradlew -p tools/runtime-module-example assembleDebug --no-daemon
```

安装前确认设备没有使用相同包名的自有应用。APK 位于 `build/outputs/apk/debug/`，包名为 `com.tyranor.runtime.example`。示例只接受 `Download/TyranorRuntimeExample` 的直接子目录，避免外部 Intent 让示例写入任意游戏。

1. 在上述父目录创建 `sample-a`、`sample-b` 两个子目录，各放一个空的 `game.tyranor-example` 文件；示例不会自动创建或删除游戏。
2. 在主 App 的「引擎模块管理」启用示例模块，将该父目录加入扫描根并扫描。
3. 分别打开两个游戏的「引擎设置」，修改原有四类设置，并在「Paths」卡片中为每个游戏选择本地文件和文件夹后保存，检查两游戏配置独立。
4. 启动游戏，检查示例显示的原始配置 JSON。`values.config_file` 和 `values.data_folder` 应分别是所选文件和文件夹的绝对路径，与原有字段处于同一层。文件访问由模块自己申请，主 App 不转授权限；Android 10 及以下使用设备设置授予示例所需存储权限。
5. 点击「写入测试存档」创建 `saves/state.json`，结束示例并在主 App 确认外置游戏退出。
6. 从「存档管理」验证导出、删除、导入、版本创建与恢复；配置 WebDAV 后验证双向同步，比较恢复文件与原文件内容。
7. 从「引擎设置」选择两个文件导入 `assets/`，检查文件名和内容；再用固定目标导入任意单个文件为 `example.ini`，重复导入时分别验证取消保留原文件和确认覆盖。
8. 授予示例 APK 共享存储权限后，在示例界面保持前台，再点「结束」返回 Tyn。游戏根目录应出现 `com.tyranor.runtime.example.tynplaytime`。打开对应游戏的操作抽屉或游玩数据分享，核对累计时长。再次进入和退出同一游戏可核对累计和最近一次。首页时长按小时保留一位小数，单次冒烟测试可在操作抽屉查看分钟读数。

未提供 settings 的模块继续使用旧启动参数。该示例显示协议与读写链路，不能证明第三方真实引擎或商业游戏的兼容性。
