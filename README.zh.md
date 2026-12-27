<div align="center">

[English](README.md) · [فارسی](README.fa.md) · [中文](README.zh.md) · [Русский](README.ru.md)

<img src="docs/veloce.svg" width="120" alt="Veloce 标志" />

# Veloce

**快速、现代的 Android VPN 客户端，内置 Hiddify (x-ray, sing-box)、Aether (WARP)、Psiphon 和 Tor 内核。**

[![最新版本](https://img.shields.io/github/v/release/frank-vpl/Veloce?style=for-the-badge&label=Latest%20release&color=6d5df6)](https://github.com/frank-vpl/Veloce/releases/latest)
[![下载量](https://img.shields.io/github/downloads/frank-vpl/Veloce/total?style=for-the-badge&label=Downloads&color=00b894)](https://github.com/frank-vpl/Veloce/releases)
[![Android](https://img.shields.io/badge/Android-6.0%2B-3ddc84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/frank-vpl/Veloce/releases/latest)
[![许可证](https://img.shields.io/badge/License-GPL--3.0-blue?style=for-the-badge)](LICENSE)

[![星标](https://img.shields.io/github/stars/frank-vpl/Veloce?style=flat-square)](https://github.com/frank-vpl/Veloce/stargazers)
[![复刻](https://img.shields.io/github/forks/frank-vpl/Veloce?style=flat-square)](https://github.com/frank-vpl/Veloce/forks)
[![议题](https://img.shields.io/github/issues/frank-vpl/Veloce?style=flat-square)](https://github.com/frank-vpl/Veloce/issues)
[![最后提交](https://img.shields.io/github/last-commit/frank-vpl/Veloce?style=flat-square)](https://github.com/frank-vpl/Veloce/commits)

[下载](https://github.com/frank-vpl/Veloce/releases/latest) · [入门指南](docs/Getting-Started.md) · [文档](docs/README.md) · [更新日志](CHANGELOG.md) · [讨论区](https://github.com/frank-vpl/Veloce/discussions) · [Veloce 桌面版](https://github.com/frank-vpl/Veloce-Desktop)

</div>

---

## 亮点

| 亮点 | 说明 |
| --- | --- |
| **4 个内置内核** | Hiddify (x-ray, sing-box) v6.2.1 · Aether (WARP) v2.5.0 · Psiphon v2.0.44 · Tor 0.4.9.18 —— 无需单独安装内核 |
| **通用链式连接** | 任意配置都可位于其他已保存配置之后或之前，包括 Aether、Psiphon 和 Tor 配置 |
| **真实延迟测试** | 通过代理测量真实延迟，最多同时并行测试 32 台服务器 |
| **智能路由** | 区域路由，内置 geoip/geosite 规则集，支持自定义规则和按应用代理 |
| **7 种语言** | 界面完整本地化，波斯语和阿拉伯语支持从右到左布局 |

## 截图

<div align="center">

<img src="docs/screenshots/home-dark.jpg" width="24%" alt="Veloce 主页，深色主题" />
<img src="docs/screenshots/servers.jpg" width="24%" alt="Veloce 服务器" />
<img src="docs/screenshots/routing.jpg" width="24%" alt="Veloce 路由" />
<img src="docs/screenshots/gps-spoofing.jpg" width="24%" alt="Veloce GPS 模拟定位指南" />

<img src="docs/screenshots/home-light-teal.jpg" width="24%" alt="Veloce 主页，浅色主题，青色" />
<img src="docs/screenshots/home-light-blue.jpg" width="24%" alt="Veloce 主页，浅色主题，蓝色" />
<img src="docs/screenshots/home-light-pink.jpg" width="24%" alt="Veloce 主页，浅色主题，粉色" />
<img src="docs/screenshots/home-dark-pink.jpg" width="24%" alt="Veloce 主页，深色主题，粉色" />

</div>

## 介绍

Veloce 是一款原生 Android VPN 客户端，使用 Kotlin 和 Jetpack Compose
构建。[Hiddify (x-ray, sing-box)](https://github.com/hiddify/hiddify-core)
v6.2.1 内核直接内置在应用中，并附带用于 Cloudflare WARP 配置的
[Aether](https://github.com/CluvexStudio/Aether) 内核 v2.5.0、Psiphon
内核 v2.0.44 和用于 Tor 配置的 Tor 内核 0.4.9.18。无需单独安装任何
内核；安装 APK 即可连接。

它可以导入订阅和分享链接，通过代理测量真实延迟，并以智能路由引导
流量，包括与 Hiddify (x-ray, sing-box) 相同的区域路由（伊朗、中国、
俄罗斯、阿富汗、印度尼西亚、土耳其、巴西和其他），内置 geoip 和
geosite 规则集。

在找桌面版？请看适用于 Windows、Linux 和 macOS 的
[Veloce Desktop](https://github.com/frank-vpl/Veloce-Desktop)。

## 功能

### 连接与内核

- **内置 Hiddify (x-ray, sing-box) 内核 v6.2.1 和 Aether 内核 v2.5.0** — 两个内核都以原生库形式包含在 APK 中，构建时下载并校验 SHA-256
- **Aether WARP 配置** — 添加服务器 → Aether：无需服务器或配置文件即可通过 Cloudflare WARP 连接；内置 [Aether](https://github.com/CluvexStudio/Aether) 内核 v2.5.0（AGPL-3.0）会注册免费身份并扫描网关（MASQUE / WireGuard / Gool / Gool classic / MASQUE-in-MASQUE），可随时通过服务器行上的铅笔图标编辑。32 位 x86 无上游 Aether 二进制文件，因此不支持
- **WireGuard、OpenConnect、OpenVPN、IKEv2、SSTP、MASQUE 和 Tailscale 配置** — 添加服务器 → VPN：完整表单（WireGuard 密钥/地址/允许的 IP/保活；服务器、类型/传输、用户名/密码、认证组、标识、预共享密钥、CA/客户端证书、OpenVPN TLS 密钥；SSTP 主机头/标识/认证方法/MPPE；自定义 MASQUE CONNECT-IP 的 HTTP 版本、路径和隧道地址——你自己的 MASQUE 服务器，与 Aether WARP 分开；Tailscale 认证密钥、控制 URL、主机名、出口节点和路由选项，节点身份保存在设备上），作为端点在 Hiddify (x-ray, sing-box) 核心内运行，支持所有 ABI，可通过服务器行上的铅笔图标编辑，并可在编辑界面确认后删除；`.ovpn`（没有保存凭据的 `auth-user-pass` 配置会在连接时询问用户名和密码）、strongSwan `.sswan`、Apple `.mobileconfig` 和 AnyConnect XML 配置文件可从文件/文本选项卡导入
- 🌀 **Psiphon 与代理链** — 免费 Psiphon 单独使用，或将任意服务器（VLESS、VMess、Trojan、Shadowsocks、Hysteria2、TUIC、WireGuard 等）、Tor 或 Aether 串联在 Psiphon 之前/之后（明确的 **Psiphon 之后接 Tor** / **Tor 之后接 Psiphon** 方向），保存为 Psiphon 配置（连接时从不询问）；出口国家可从本地化下拉框中选择
- 🧅 **Tor 配置与链** — 添加服务器 → Tor：免费 Tor 单独使用（捆绑 Tor 0.4.9.18 二进制；32 位 x86 不支持），或串联为 Tor → 服务器、服务器 → Tor、Tor 之后接 Psiphon、Psiphon 之后接 Tor、Tor 之后接 Aether、Aether (WARP) 之后接 Tor，保存为 Tor 配置；可选出口国家和网桥行——通过捆绑的 lyrebird 支持 obfs4、WebTunnel 和 Snowflake 网桥。网桥是可选的——如果你的网络过滤 Tor，Tor 表单可以自动获取网桥（网桥类型 obfs4/WebTunnel/Snowflake/meek-azure/vanilla 加 IPv6 复选框，与 bridges.torproject.org/options 一致；如果 BridgeDB 要求验证码，Veloce 不会绕过它，而是改用 Tor 的公开默认网桥，或请你在浏览器中完成验证码后粘贴），也可以从 Tor 项目的 Telegram 机器人 [@GetBridgesBot](https://t.me/GetBridgesBot)（或 Tor 表单中的 **在 Telegram 打开 @GetBridgesBot** 按钮）获取免费网桥行，并粘贴到 Tor 配置中
- 🔗 **通用链式连接 (1.0.61，1.0.62 补全)** — 每个配置都可在自己的添加/编辑表单中携带一个可选的第二跳，**默认为单独使用**：此配置位于任何其他已保存配置之后/之前（所有协议和端点，以及 Aether、Psiphon 和 Tor 配置——自带链式连接的伙伴也会列出，并在此链中作为单独一跳运行，其已保存的链不会被更改），包括通过 `--upstream` 将 Aether 作为服务器/Tor 之后的出口，以及 Tor 与 Psiphon 表单中明确的 **Tor 之后接 Psiphon** / **Psiphon 之后接 Tor** / **Tor 之后接 Aether** 方向；被阻止的组合会在表单中说明（[docs/Chaining.md](docs/Chaining.md)）
- **VPN / 代理服务模式** — 设置 → 服务模式：VPN（默认，Android VpnService 隧道）或代理（无隧道；本地 SOCKS5/HTTP 混合入站监听你的自定义端口，其他应用手动指向它），选择和端口会被记住，重启后保留
- **不断开切换服务器** — 连接时更换服务器，自动重新连接；即使已连接，也可以在任意页面导入新服务器

### 服务器与导入

- **订阅和分享链接** — 通过 URL 或粘贴的链接导入配置
- **本地订阅** — 没有 URL 的命名分组：通过**服务器 → 来源 → 新建订阅 → 本地**创建（或选**外部链接**添加订阅 URL，会打开预选 URL 类型的添加服务器窗口），然后逐个或以列表形式向其中添加配置（粘贴、文件、QR、手动、Aether、VPN、Psiphon、Tor）；每次本地导入都会询问配置属于哪个本地订阅；打开**服务器**时会定位到所选配置所属的订阅（可随时切换标签），重名的服务器会按原名显示，不添加任何编号
- **一个文件选项卡搞定一切** — WireGuard/AmneziaWG `.conf`、OpenVPN `.ovpn`、`.txt`、`.json`、Clash `.yaml`/`.yml`、Base64、分享链接、SIP008 和 VPN 配置文件都会按内容自动识别。**Clash YAML 导入**：粘贴或打开 Clash/Clash.Meta 配置，其 `proxies` 条目会自动转换（常见代理类型及其 TLS/传输选项）；Clash 专属规则、代理组和提供者不会导入——请改用 Veloce 路由规则和订阅；需要精确保留选项时请用原生 sing-box JSON
- ✏️ **所有协议均可手动添加和铅笔编辑** — WireGuard、OpenConnect、OpenVPN、IKEv2、SSTP、MASQUE、Tailscale、AmneziaWG、WARP、Tunnel 端点和所有代理协议（SSH、Juicity、Mieru、ShadowQUIC、Sudoku、TrustTunnel、DNSTT、MasterDNS、Soar、GooseRelay、Call、Bond、MASQUE (WARP)、旧版 WireGuard 和 Xray）逐字段填写，支持 Xray 传输（XHTTP、XDRIVE、mKCP、raw）、FinalMask、RMUX 多路复用和 VLESS Encryption；每个服务器（包括 VLESS）都可原地编辑，并可在其编辑界面确认后删除
- **真实延迟测试** — 默认与 Hiddify 相同的统一延迟：请求通过每个服务器在同一连接上运行两次，只报告第二次（设置中可切换 Cold 模式及 URL/TCP/ICMP 测试）（WireGuard、OpenConnect、OpenVPN、IKEv2、SSTP、MASQUE、Tailscale 和 Tor 配置在任何模式下都没有 Ping/测试；Psiphon 始终使用 URL 测试）；批量测试按所选数量同时并行测试服务器（Settings → Real Delay → “Servers tested at once”，1–32，默认 32；每个完成的测试会立即把位置让给队列中的下一台服务器），快速服务器不会被慢速服务器拖住，结果一到就显示；主页会在电源按钮下显示已连接配置的延迟，点按即可重新测试该配置

### 路由与隐私

- **智能路由** — 区域路由（伊朗、中国、俄罗斯、阿富汗、印度尼西亚、土耳其、巴西、其他），直连/代理模式，内置规则集
- **自定义路由规则** — 路由 → 自定义路由规则：按域名后缀/关键词、IP/CIDR、端口或范围、Android 包名和进程名（如支持）自定规则，分别路由到代理、直连或阻止，可排序（第一个匹配生效）并启用/禁用，在区域路由之前应用
- **按应用代理** — 选择哪些应用通过隧道（路由 → 应用选择：全部应用、排除所选应用，或仅所选应用）
- **按应用代理剪贴板导出/导入** — 路由 → 应用选择：**导出到剪贴板**会复制当前模式和应用选择，**从剪贴板导入**则将其恢复，可用于备份或把同一列表移到另一台手机。格式与 v2rayNG 兼容，因此在 v2rayNG（或其他 V2Ray 客户端）中复制的列表可导入 Veloce，反之亦然。见 [docs/Per-App-Proxy.md](docs/Per-App-Proxy.md)
- **LAN / Wi-Fi 共享** — 路由 → LAN 共享：将代理共享给其他设备，可选混合 SOCKS5+HTTP、仅 SOCKS5 或仅 HTTP，自定义端口，绑定所有接口或仅 LAN 地址，可选用户名/密码认证，显示 LAN IP 并提供二维码配置其他设备；用共享开关启停（连接时运行）
- **GPS 位置模拟（Android）** — 设置 › GPS 位置模拟，默认关闭。提供七种语言的设置指南并检查模拟位置权限；连接 VPN 后使用近似出口坐标模拟 GPS、网络及受支持的 Android/Google 融合位置，断开或关闭后恢复。模拟位置可被检测，并非硬件 GPS 模拟。[设置和限制](docs/GPS-Spoofing.md)
- **安全存储** — 配置保存在加密保险库中

### 使用体验

- **主页出口位置** — 连接时，所选服务器卡片显示出口旗帜和城市/国家，通过隧道从 ipwho.is 查询，失败时回退到 freeipapi.com；找到后会在整个连接期间保持不变——切换标签页或应用不会重新查询，断开连接或切换服务器时会清除
- 🌗 **深色 / 浅色主题** — 设置 → 外观，全应用生效（连接时也可切换，无需断开）并记住选择，两种主题下强调色对比度都清晰可读
- **7 种语言** — 界面完整本地化，波斯语和阿拉伯语支持从右到左布局
- **现代 Material 3 界面** — 简洁、快速、以深色为主

## 协议

| 类别 | 支持 |
| --- | --- |
| 代理 | VLESS · VMess · Trojan · Shadowsocks · Hysteria · Hysteria2 · TUIC · ShadowTLS · AnyTLS · Snell · SSH · Naive · SOCKS · HTTP · Juicity · Mieru · ShadowQUIC · Sudoku · TrustTunnel · DNSTT · MasterDNS · Soar · GooseRelay · Call · Bond · MASQUE (WARP) · WireGuard (legacy) · Xray |
| VPN 端点 | WireGuard · Tailscale · OpenConnect · OpenVPN · IKEv2 · SSTP · MASQUE · AmneziaWG · WARP · Tunnel |
| Psiphon | Psiphon (free, exit-country select, proxy chaining) |
| Tor | Tor（免费、捆绑 Tor Core 0.4.9.18、出口国家选择、网桥、代理链） |
| 传输 | TCP · WebSocket · HTTPUpgrade · gRPC (custom path) · QUIC · Xray transports: XHTTP · XDRIVE · mKCP · raw · FinalMask · RMUX multiplex · Shadowsocks obfs plugin |
| 安全 | TLS · REALITY · uTLS 指纹 |

## 下载

从 [GitHub Releases](https://github.com/frank-vpl/Veloce/releases/latest)
获取最新签名 APK。Veloce 需要 Android 6.0（API 23）或更高版本。请选择
适合你设备的版本：

| 版本 | 适用对象 |
| --- | --- |
| **arm64-v8a** | 大多数手机——从这里开始 |
| **armeabi-v7a** | 较旧的 32 位 ARM 设备 |
| **x86_64** | 模拟器和 Chromebook |
| **x86** | 旧款 32 位 x86 设备（无 Aether、Psiphon 和 Tor） |
| **universal** | 一个 APK 包含所有架构 |

> 安装前，请用每个版本随附的 SHA-256 校验和验证下载文件。

## 入门指南

1. **下载并安装**适合你设备的 APK，来自
   [最新版本](https://github.com/frank-vpl/Veloce/releases/latest)
   （大多数手机选 arm64-v8a）。
2. **添加服务器** — 导入订阅 URL、分享链接、文件或二维码，手动添加
   配置，或创建无需自有服务器的免费 Aether (WARP)、Psiphon 或 Tor
   配置。
3. **选择并连接** — 运行真实延迟测试找到最快的服务器，选中它并点按
   电源按钮。连接后，主页会显示出口旗帜和城市/国家。

详情见完整的[入门指南](docs/Getting-Started.md)和[文档](docs/README.md)。

## 从源码构建

要求：JDK 17、Android SDK platform 37。

```bash
export ANDROID_HOME=/path/to/android-sdk
bash build.sh
```

该脚本会将 Hiddify (x-ray, sing-box) 内核库下载到
`app/libs/hiddify-core.aar`，并将 Aether 内核二进制文件下载到
`app/src/main/jniLibs/<abi>/libaether.so`（校验 SHA-256，arm64-v8a /
armeabi-v7a / x86_64），运行 Kotlin 测试，并构建 APK。

构建、测试、签名和发布在 GitHub Actions CI 中完成；见
`.github/workflows/android.yml`。

## 技术栈

| 层 | 技术 |
| --- | --- |
| 界面 | Kotlin · Jetpack Compose · Material 3 |
| 内核 | Hiddify (x-ray, sing-box) Core v6.2.1（代理，含 Xray 传输）· Aether Core v2.5.0（Cloudflare WARP）· Psiphon Core v2.0.44 · Tor Core v0.4.9.18 |
| 网络 | OkHttp · coroutines |
| 构建 | Gradle · GitHub Actions |

## 开发者

**Hossein Pira** — Telegram [@h3dev](https://t.me/h3dev) · GitHub [@frank-vpl](https://github.com/frank-vpl) · h3dev.pira@gmail.com

欢迎在[讨论区](https://github.com/frank-vpl/Veloce/discussions)提问和
分享想法，缺陷可作为[议题](https://github.com/frank-vpl/Veloce/issues)
报告。

## 许可证

Veloce 是采用
[GNU General Public License v3.0](LICENSE) 的自由软件。隧道引擎为
[Hiddify (x-ray, sing-box) core](https://github.com/hiddify/hiddify-core)；
每个第三方组件及其许可证文本都列在
[licenses/README.md](licenses/README.md) 中。每个版本的变更见
[CHANGELOG.md](CHANGELOG.md)。
