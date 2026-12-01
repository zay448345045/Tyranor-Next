# 构建、授权与发版配置

改动 OAuth、构建参数或发版前，须先阅读本页对应章节。固定工具链、常用验证命令和版本规则见 [根规范的构建章节](../../AGENTS.md#构建)。

## OAuth 配置

`HIKARINAGI_CLIENT_ID` 可由环境、`local.properties` 或 Gradle 属性提供（按此顺序取值）；它配置 OAuth 客户端，不应填写用户 token。

`BANGUMI_CLIENT_ID` / `BANGUMI_CLIENT_SECRET` 同理（Bangumi OAuth 令牌交换必须携带 client_secret，经 BuildConfig 注入、不入库；第三方使用者需在 bgm.tv/dev/app 自行注册，**应用回调地址必须登记为 `tyranornext://oauth/bangumi`**——授权为浏览器一次性网页流程，授权后浏览器跳转该 scheme，由 AppAuth 的 `RedirectUriReceiverActivity`（exported）接收并转发至应用内回调 Activity（exported=false）完成校验；不注册应用的用户可在应用内粘贴个人访问令牌，next.bgm.tv/demo/access-token 生成、无需应用凭据）。

`NEXTMOE_CLIENT_ID` 同理（未萌 NextMoe 为 Public Client + 强制 PKCE S256，不携带 client_secret；NextMoe 禁止自定义 scheme 与 `localhost`，在开发者控制台「用户登录」卡片开启后将回调地址登记为 **`http://127.0.0.1/callback`**，scope 勾选 `openid`、`profile`、`catalog:read`，应用运行期监听 `127.0.0.1:0` 临时环回端口接收回调并换码）。

## 测试安装与应用名

测试安装采用隔离包名 `TYRANOR_APPLICATION_ID=com.tyranor.next.ethornelltest`，避免覆盖正式安装；PowerShell 用 `$env:TYRANOR_APPLICATION_ID = 'com.tyranor.next.ethornelltest'`，操作后恢复。

`TYRANOR_APP_LABEL` 可按同一来源（环境/local.properties/Gradle 属性）注入 launcher 应用名占位符，默认回落 `@string/app_name`（见 `app/build.gradle.kts` 的 `launcherLabel`）。
