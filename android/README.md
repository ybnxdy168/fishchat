# FishChat Android App

Kotlin + Jetpack Compose 的手机端。多联系人、WebSocket 自动重连、本地历史缓存、未读标记、分条推送、浅色/深色跟随系统。支持 `ws://` 和 `wss://`；联系人有「允许自签证书」选项，用于连接插件生成的 TLS 自签证书（例如 SakuraFrp 的 TCP 隧道）。

- **系统通知**：`FishChatService` 以前台服务保持连接，收到新消息用 `NotificationHelper` 发通知；Android 13+ 需要通知权限。消息渠道是 `fishchat_messages_v2`（HIGH，顶部弹窗）；联系人页在通知权限/渠道重要性不够时会显示提示条，可一键打开系统通知设置。正在看的当前聊天不重复发系统通知。
- **图片 / 表情包**：输入框左侧 `+` 打开系统图片选择器，`ImageUtils` 压缩/转码后通过 WebSocket 的 `image` 消息发送；聊天里用 `ImageDecoder` + `AnimatedImageDrawable` 显示（GIF 循环播放；Android 8 回退 BitmapFactory 静态图）。
- **返回键**：`ChatScreen` 用 `BackHandler` 把系统返回键接回联系人列表。
- **手动更新**：联系人列表右上角「更新」→ `UpdateClient` 用当前 contact 的 token 查询电脑端 `/fishchat/update/info`，下载 `/fishchat/update/app.apk`，校验大小和 SHA-256 后通过 `FileProvider` 打开系统安装界面。Android 8+ 第一次需要允许「安装未知应用」。
- 当前版本 `versionCode 8` / `versionName 1.7.0`；以后发版要同时加 `versionCode` 并保持同一签名密钥。
- 发图片和「从相册选二维码」都走系统照片选择器（`PickVisualMedia`），App 没有申请读取整个相册的权限，只拿到选中那张图的读取授权。
- 助手发来的 Markdown 表情包/图片 URL 由电脑端插件下载并转成图片消息；App 直接显示图片，图片下方的 `caption` 显示原说明文字；GIF 循环播放动画（Android 9+）。
- 点开聊天时用 `scrollToItem` 直接落到最新消息，之后的新消息才用 `animateScrollToItem`；聊天列表在输入框获得焦点或软键盘弹出后也会自动滚到最新消息，避免键盘盖住最新一条。
- 更新安装后系统会发 `MY_PACKAGE_REPLACED`，`UpdateRestartReceiver` 会尝试自动重启前台服务；即使系统拦截后台启动，打开 App 也会自动重连，联系人/token/历史都保留。
- **扫码连接**：联系人页右上角「扫码」可选择「相机扫码」或「从相册选二维码图片」。相册路径用系统照片选择器选单张图，再由 ZXing 的 `MultiFormatReader` 解码；也注册了 `fishchat://pair` 深链，系统相机扫码可直接打开 App。二维码内容由 `PairingQr` 解析，联系人按名称复用/更新。

## 构建

要求：JDK 17+、Android SDK Platform 35、Build-Tools 35.0.0（工程里固定了 `buildToolsVersion = "35.0.0"`）。扫码使用 `com.journeyapps:zxing-android-embedded:4.3.0`，需要相机权限。

```powershell
# local.properties 里的 sdk.dir 要指向本机 Android SDK
.\gradlew assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

如果 Windows 上 Gradle 因用户目录下的缓存/原生库权限报错，可以给 Gradle 一个有写权限的缓存目录，例如：

```powershell
$env:GRADLE_USER_HOME="$PWD\.gradle-user"
# 然后用本机的 gradle.bat 或 gradlew 构建
```

## 代码结构

- `MainActivity.kt` — 入口、通知权限、点击通知打开对应聊天、深浅主题、页面切换
- `Models.kt` — 联系人、消息（文字/图片）、连接状态
- `Storage.kt` — SharedPreferences 本地缓存
- `ChatSession.kt` — 单个电脑的 WebSocket 连接、认证、发送（文字/图片）、sync、自动重连、未读、通知回调
- `ChatManager.kt` — 多联系人会话管理、网络恢复重连、通知取消
- `NotificationHelper.kt` — 消息通知渠道和前台服务通知
- `FishChatService.kt` — 后台保持连接的前台服务
- `ImageUtils.kt` — 选图读取、EXIF 方向校正、压缩转码（≤2MB）
- `Screens.kt` — 联系人列表、聊天界面、添加/编辑对话框、图片气泡、手动更新对话框
- `UpdateClient.kt` — 更新信息查询、APK 下载与 SHA-256 校验
- `UpdateRestartReceiver.kt` — 安装更新后自动重启后台连接服务
- `PairingQr.kt` — 解析 `fishchat://pair` 配对二维码
- `QrImageDecoder.kt` — 从系统照片选择器选中的图片里解码二维码
- `Theme.kt` — 跟随系统的浅色/深色配色

## 地址和 token

在 DSH 的「设置 → FishChat」里查看配对地址和 token。地址可以填 `100.x.x.x:8765`、`ws://...` 或 `wss://...`，App 会自动补 `ws://` 和结尾的 `/`。如果电脑端开启了 TLS 自签证书，地址用 `wss://` 并在联系人里勾选「允许自签证书」。

协议细节见仓库根目录的《FishChat-使用说明.md》和 `plugins/fishchat/README.md`。

## 签名

签名密码**不写进仓库**。`android/app/build.gradle.kts` 从环境变量或 `android/local.properties`（已被 `.gitignore` 忽略）读取：

| 配置 | 环境变量 | local.properties |
| --- | --- | --- |
| 签名文件 | `FISHCHAT_STORE_FILE` | `fishchat.storeFile` |
| 签名库密码 | `FISHCHAT_STORE_PASSWORD` | `fishchat.storePassword` |
| 别名 | `FISHCHAT_KEY_ALIAS` | `fishchat.keyAlias` |
| 密钥密码 | `FISHCHAT_KEY_PASSWORD` | `fishchat.keyPassword` |

示例见 `android/local.properties.example`。`fishchat-signing.jks` 绝不能进 Git、不能外传。
换密钥会改变签名，已安装的旧版无法覆盖升级；要保证后续版本签名一致，必须一直用同一个 jks 和密码。
