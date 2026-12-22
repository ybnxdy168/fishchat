# FishChat— DSH 插件

不依赖 QQ / NapCat 的手机私聊通道。插件在 DSH 进程里启动一个本地 WebSocket 服务，安卓 App 用「地址 + token」配对后，把消息送进当前 DSH 会话，并把会话回复推回手机。

## 功能

- 默认监听 `127.0.0.1:8765`，地址、端口、名字、历史条数可在 DSH「设置 → FishChat」里修改。
- 每个插件实例自动生成随机 token（显示 / 复制 / 重置），App 认证失败会被直接断开。
- 收到手机文字 → `agent.followup(...)` 送进当前会话；会话里的助手消息逐条推回手机。
- 助手消息里的 Markdown 图片链接（例如 `![猫咪探头](http://127.0.0.1:59882/x-nekowhale-stickers/...gif)`）会由插件下载（≤2MB，image/*），转成带图片数据的助手图片消息；说明文字写入 `caption`。旧历史里的这类消息会在启动/同步时迁移并回补，手机不再显示 URL。
- 收到手机图片/表情包（base64，PNG/JPEG/WebP/GIF，≤2MB）→ `attachments.admitPromptContent` 生成图片块 → 作为用户消息送进会话。
- 最近 500 条消息写入 `messages.jsonl`；断线重连用 `sync` 按序号补齐。历史保留最近 20 张图片的完整数据，更早的图片变成 `[图片]` 占位。
- 在线 / 正在生成状态；多台电脑各自一个实例、各自名字与 token，互不干扰。
- 可选内置 TLS（`tls: true`）：用 openssl 自动生成自签证书并提供 `wss://`，适合 SakuraFrp 这类拦截明文 HTTP/WS 的 TCP 隧道；App 需勾选「允许自签证书」。
- 手动更新：配置 `apkPath` 后，通过带 token 的 `GET /fishchat/update/info` 和 `/fishchat/update/app.apk` 提供版本信息和 APK；版本号自动读取 APK 同目录的 `output-metadata.json`。
- 扫码配对：设置页通过 `/fishchat/qr.svg` 显示 `fishchat://pair?...` 二维码，内含名字、手机访问地址、token 和自签 TLS 标记；`pairAddress` 指定手机实际访问的地址（樱花节点域名或 Tailscale/LAN 地址）。
- 电脑端设置页展示配对地址、二维码、token、当前会话、连接数、TLS 状态、App 更新包状态和运行日志。

## 文件

- `index.js` — 服务端、会话桥、设置接口
- `client.js` — DSH 设置页（React 模块）
- `vendor/ws/` — 随包携带的 `ws` 8.22.0（MIT，`vendor/ws/LICENSE`）
- `vendor/qrcode.cjs` — 随包携带的 `qrcode-generator` 1.4.4（MIT，文件头保留版权声明）
- `test/protocol.test.mjs` — 协议回归测试

## 配置

`cordis.patch.yml` 给出初始值：

```yaml
- insert:
    - id: fishchat
      name: '@local/fishchat'
      config:
        name: 我的电脑
        host: 127.0.0.1
        port: 8765
        maxHistory: 500
        tls: false
        apkPath: ''
        pairAddress: ''
```

设置页保存的修改会落到 `$DSH_HOME/fishchat/state.json`，优先于这里的初始值。token 也在同一文件里；没有配置 token 时首次启动随机生成。数据目录可以用配置项 `dataDir` 指定；开启 TLS 后证书在数据目录的 `tls-cert.pem` / `tls-key.pem`。生成证书需要 `openssl`（Windows 上会自动查找 Git 自带的路径，找不到时回退为明文 `ws://` 并记录错误）。

## 绑定哪个会话？

- `sessionId` 留空：自动跟随最近有人在电脑上发言的根会话；手机发消息时送进当前会话。
- 填了 `sessionId`：固定送到该会话，找不到时尝试用宿主 `sessionController` 唤醒。
- 会话里的用户消息（`source.kind = user`）和助手消息会同步给手机；插件注入（如 runtime-context）和 QQ 来源的消息不会混进来。

## 测试

```powershell
node test/protocol.test.mjs
```

测试覆盖：拒绝无 token/错 token、认证、发送、助手短句连发、手机短句连发保序、图片转 DSH 图片块并 sync、助手 Markdown 图片转图片消息（含 caption）、旧历史图片迁移并在 sync 时刷新、更新信息/APK 下载鉴权、配对二维码路由与 URL、历史补发、断线补齐、重启后历史和 token 保留、双实例隔离、自动/固定当前会话、TLS 自签 wss、设置接口改端口、重置 token。

## 安装

在 DSH 里以本地 bundle 安装这个目录（需要当前 profile 有 `plugin_manager`）。安装后服务随 DSH 启动，设置页出现在「设置 → FishChat」。
