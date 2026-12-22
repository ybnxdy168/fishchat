# FishChat

不依赖 QQ / NapCat 的手机私聊通道。

- **电脑端**：DeepSeek Harness（DSH）插件，在 DSH 进程里起一个本地 WebSocket 服务；
- **手机端**：安卓 App（Kotlin + Jetpack Compose），聊天界面 + 多联系人；
- 手机发出的消息送进 DSH 会话，会话里的回复推回手机；
- 支持多台电脑（电脑 A / 电脑 B），互不干扰；
- 可以走 Tailscale 组网，也可以走内网穿透（如 SakuraFrp 的 TCP 隧道 + 插件内置自签 TLS）。

## 仓库结构

```
.
├── plugin/           # DSH 插件（@local/fishchat）
│   ├── index.js      # 服务端、会话桥、设置接口
│   ├── client.js     # DSH 设置页
│   ├── vendor/       # ws、qrcode
│   └── test/         # 协议回归测试
├── android/          # 安卓 App 源码
└── docs/
    │   ├── 使用说明.md   # 安装、配对、网络、App 使用
    │   └── 需求文档.md   # 最初的需求与验收标准
```

## 快速开始

1. **电脑端装插件**：把 `plugin/` 作为本地 bundle 装进 DSH（需要 profile 里有 `plugin_manager`），安装后服务随 DSH 启动，设置页在「设置 → FishChat」。
2. **手机端装 App**：用 Android Studio 打开 `android/` 编译 `assembleDebug`，或者下载 Release 里的 APK 安装。
3. **配对**：DSH 设置 →「FishChat」里看配对地址、二维码、token；手机 App 里添加联系人并填进去。
4. **网络**：
   - 同一局域网：直接填 `ws://<电脑局域网 IP>:8765`；
   - Tailscale：手机和电脑登录同一 tailnet，填 `ws://<100.x 地址>:8765`；
   - SakuraFrp 等 TCP 隧道：插件开启 TLS（自签证书），App 填 `wss://<隧道域名>:<端口>` 并允许自签证书。
   详细步骤见 [docs/使用说明.md](docs/使用说明.md)。

## 安全

- 每个插件实例自动生成随机 token；App 必须带 token 才能连；
- token、TLS 密钥、本地状态（`state.json`）**不会**进仓库，只在运行机器上生成；
- 默认只监听 `127.0.0.1`，要对外时手动改监听地址。

## 许可

MIT。第三方组件许可见 `plugin/vendor/` 内各文件。
