# VPN TG

**VPN TG** 是基于 [Telegram Android](https://github.com/TelegramMessenger/Telegram-Android) 官方源码的第三方分叉，内置 VPN / 代理（sing-box `libbox` + Xray-core），并保留 Telegram 原生界面与协议。

- 仓库：<https://github.com/Muzi2333/VPN-TG>
- 包名 / applicationId：`io.github.muzi2333.vpntg`
- 应用名：`VPN TG`
- 上游基线：Telegram Android **13.1.1**（`APP_VERSION_CODE=7237`，上游提交 `3de37c8cfb039452be7398909461da6288babf15`）
- 许可证：GPL v3（见 [LICENSE](LICENSE) 与 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)）

> 非官方客户端，与 Telegram FZ-LLC、SagerNet、Project X 均无隶属或背书关系。"Telegram" 名称与纸飞机 logo 的权利归 Telegram 所有；上游 Telegram 项目建议第三方应用不要使用其名称与标准 logo，本项目按作者要求沿用上游图标，公开分发前请自行评估商标风险。

---

## 1. 功能

### 内置 VPN / 代理
- **sing-box**（`vpn-core/libs/libbox.aar`，v1.14.4）作为本地 SOCKS5 代理运行，Telegram 的流量通过 `TelegramProxyBridge` 切到本地代理。
- **Xray-core**（v26.11.9，作为 `libxray.so` 独立可执行进程，构建时按 SHA-256 校验下载）负责 Xray 协议出站。
- 支持的订阅格式：sing-box JSON、Xray JSON（单配置 / 数组）、SIP008 / Outline（含 `ssconf://`）、Clash / Mihomo YAML、Base64 链接列表、纯文本链接、HTML 面板页面。
- 支持的链接：`vless://`、`vmess://`、`ss://`、`trojan://`、`hysteria` / `hysteria2` / `hy2`、`tuic`、`anytls`、`wireguard` / `wg`、`socks` / `socks5`、`socks4` 等（以解析器实际支持为准）。
- 自动选择最快服务器、延迟测量、固定（Pin）服务器、自动重连、后台保活（`VpnOutgoingKeeper`）。
- **关键词过滤**：白名单 / 黑名单（默认黑名单词：`三网推荐`、`避免晚高峰`、`AWS`、`高速专线`，可编辑删除），只影响服务器显示与自动选择候选。
- **打开即自动连接**（`VpnAutoConnect`）：启动时若没有已连接的隧道，自动使用已保存的服务器（全新安装则先拉取默认订阅）建立代理，无需先进 VPN 设置页；在 VPN 设置页点「断开」会记住用户的显式断开，下次启动不再自动连接，手动连接后恢复自动。
- **中文界面不依赖联网**：Telegram 的中文来自远程语言包（需连上 Telegram 才能下载），所以 VPN 设置页、介绍页的中文入口使用 APK 内置的 `values-zh` 文案（`VpnUiText`），网络不通时也是中文；VPN 自动连上后，中文系统设备会自动下载并切换语言包，非中文设备点「继续使用简体中文」后会在连接成功时自动切换。

### 默认订阅（不可删除，可关闭）
- 应用内置一条默认订阅（名称 / URL 见 `VpnSubscriptionRepository.DEFAULT_SUBSCRIPTION_*`），**始终存在于订阅列表中，不能删除、不能在本地改写**。
- 用户可以**关闭**它（不使用）：关闭后它的服务器会从列表移除、停止自动刷新，也不参与连接与自动选择；可随时重新启用。
- 默认订阅的名称和 URL 会**自动从本仓库拉取**：`vpn-default-subscription.json`（main 分支）。
  - 依次尝试 `raw.githubusercontent.com` → `cdn.jsdelivr.net` → `fastly.jsdelivr.net`。
  - 拉取失败或内容非法时，继续使用**本地上次成功缓存**，再不行回退到 **APK 内置值**，保证 GitHub 不可达时依然有默认订阅。
  - 启动时（`SubscriptionUpdater.refreshStaleAsync`）以及刷新默认订阅时都会同步清单。
- 要更换默认订阅的名称或 URL：直接修改 main 分支的 `vpn-default-subscription.json` 并提交，App 下次同步即可生效（URL 变更会清空旧服务器并自动重新拉取），**无需发版**。
- 该 JSON 中的订阅 URL 含面板 token，按仓库公开的设定一并公开。

### 应用内更新
- 更新检查与下载（`GithubUpdaterController`、`UpdateCheckJobService`、`UpdateDownloadService`、`AboutAppActivity`）指向本仓库的 GitHub Releases：`https://github.com/Muzi2333/VPN-TG/releases`。
- 资产命名规则（必须匹配，否则 App 不会识别）：
  - `VPN-TG-<APP_VERSION_NAME>-<APP_VERSION_CODE*10+9>-arm64-standalone.apk`
  - `VPN-TG-<APP_VERSION_NAME>-<APP_VERSION_CODE*10+7>-armv7-standalone.apk`
  - 例：Telegram 13.1.1 / 7237 → `VPN-TG-13.1.1-72379-arm64-standalone.apk`、`VPN-TG-13.1.1-72377-armv7-standalone.apk`。
- 下载后会校验 APK 签名证书与已安装应用一致，防止被中间人替换。
- 版本号完全跟随上游：`versionName = APP_VERSION_NAME`，`versionCode = APP_VERSION_CODE * 10 + abiVersionCode`（afat=9，afat32=7），不再维护独立版本号。

## 2. 仓库结构：叠在上游之上的补丁层

本仓库不是把 Telegram 全量历史搬过来，而是：

| 分支 / 引用 | 内容 |
|---|---|
| `upstream-base` | 上游 Telegram Android 的**纯净快照**提交（当前为 13.1.1 / 7237，含 19 个 submodule gitlink） |
| `main` | `upstream-base` + 一系列**补丁层提交**（VPN 核心、Telegram 集成、VPN UI、关键词过滤 / 默认订阅、品牌与自更新、文档与自动化） |
| `sync/upstream-<版本>` | 上游同步 workflow 生成并推送的同步分支（与 `main` 指向相同提交，便于留档） |

补丁层大致顺序：
1. 构建配置与原生补丁（`:vpn-core` 模块、ARM ABI、Xray 打包、`patches/tgcalls-socks5.patch`）。
2. `vpn-core`：sing-box / Xray 封装、订阅解析与更新、配置仓库、关键词过滤、默认订阅清单同步。
3. Telegram 集成：`ApplicationLoader`、`BuildVars`、`VoIPService` / webrtc SOCKS5、`VpnOutgoingKeeper`、通知与更新相关。
4. VPN 设置界面：`VpnSettingsActivity`、`TelegramProxyBridge`、`AboutAppActivity` 及各入口。
5. 品牌、包名、版本号、自更新、中文字符串与文档。

`main` 与 `upstream-base` 之间没有上游真实历史（只有快照提交），这样仓库体积小、同步时不需要拉取 Telegram 全部历史。

## 3. 上游同步自动化

### GitHub Actions：`.github/workflows/upstream-sync.yml`
- 每天定时（也可手动 `workflow_dispatch`，可选 dry-run）检查 `TelegramMessenger/Telegram-Android` 默认分支 `master` 的 `APP_VERSION_NAME` / `APP_VERSION_CODE`。
- 若上游版本更新：
  1. 下载上游该提交的源码归档，生成新的纯净快照提交（恢复全部 gitlink）。
  2. 把 `upstream-base..main` 的补丁层提交 `git rebase --onto` 到新快照上。
  3. **无冲突**：自动以 `--force --atomic` 推送更新 `upstream-base`、`main` 以及 `sync/upstream-<版本>`；若配置了 `SYNC_PAT` secret，会继续触发 `build-release.yml` 构建发布。
  4. **有冲突**：不推送任何内容，创建（或评论）一个 Issue，列出冲突文件、rebase 日志末尾与本地解决命令。

所需配置（GitHub 仓库 Settings → Secrets and variables → Actions）：
- `TG_APP_ID` / `TG_APP_HASH`：Telegram API 凭据（<https://my.telegram.org>），本地构建写入 `local.properties`，CI 通过 secrets 注入，不入库。
- 正式分发时再加签名相关 4 个 secret：`RELEASE_KEYSTORE_BASE64`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`（见下文「签名与正式分发」；不配则使用公开测试签名）。
- `SYNC_PAT`（可选）：细粒度 PAT（Contents: Read and write、Issues: Read and write、Actions: Read and write），用于让自动同步的推送能够触发后续构建，以及自动开 Issue。不配置时使用默认 `GITHUB_TOKEN`：仍能推送 `main` 和开 Issue，但由它触发的推送不会自动唤起 build workflow，需要手动运行构建。

> 注意：GitHub 默认的 `GITHUB_TOKEN` 不能推送修改 `.github/workflows/**` 的提交；如果上游同步导致 workflow 文件变动，请配置 `SYNC_PAT`。本仓库的 `.github/workflows` 由维护者维护，一般不会被上游改动。

### 本地脚本：`scripts/sync-upstream.sh`
```bash
# 只做快照 + rebase，不推送；有冲突时打印报告并中止（不破坏当前 main）
bash scripts/sync-upstream.sh

# 无冲突时直接推送 upstream-base / main / sync 分支
bash scripts/sync-upstream.sh --push

# 有冲突时停在 rebase 中间，方便手动解决：git add ... && git rebase --continue
bash scripts/sync-upstream.sh --leave-conflicts

# 指定上游仓库 / 主分支 / 基线分支
bash scripts/sync-upstream.sh --upstream TelegramMessenger/Telegram-Android --branch main --base upstream-base
```
依赖：`git`、`curl`、`python3`、`bash`。公开仓库只读 API 可匿名；推送需要 `GH_TOKEN` / `GITHUB_TOKEN` 或本机 git 凭据。手动解决冲突并完成 rebase 后，按冲突报告末尾给出的 `git push --force --atomic origin ...` 命令推送新的 upstream-base、main 与 sync 分支。

### 手动解决同步冲突的常见位置
- `gradle.properties`：保留上游新的 `APP_VERSION_NAME` / `APP_VERSION_CODE`，保留本项目的 `APP_PACKAGE=io.github.muzi2333.vpntg`。
- `TMessagesProj/build.gradle`：保留 `:vpn-core` 依赖、Kotlin 配置、`TG_APP_ID/TG_APP_HASH/TELEGRAM_BASE_VERSION` 和 `applyVpnTgNativePatches`。
- `TMessagesProj/src/main/java/org/telegram/messenger/ApplicationLoader.java`、`SettingsActivity.java`、`LaunchActivity.java` 等：保留 VPN 启动恢复、设置入口（id 100）等钩子。
- `TMessagesProj_AppStandalone/build.gradle`：保留 `packaging`（`useLegacyPackaging` + `keepDebugSymbols`）、`afat32` flavor、版本号派生方式，不重新加 `applicationIdSuffix`。

## 4. 构建

### 环境
- JDK 21（Android Studio 自带 JBR 21 即可）
- Android SDK Platform 36、Build-Tools 36.0.0、NDK `27.2.12479018`、CMake `3.22.1`
- Git + 已初始化 submodule

### 准备
```bash
git clone git@github.com:Muzi2333/VPN-TG.git
cd VPN-TG

# 初始化全部子模块（体积较大）
git submodule update --init --recursive
```

在仓库根目录创建 `local.properties`（**已被 .gitignore 忽略，绝不提交**）：
```properties
sdk.dir=C\:\\Users\\<你>\\AppData\\Local\\Android\\Sdk
APP_ID=<你的 Telegram API ID>
APP_HASH=<你的 Telegram API Hash>
```
`APP_ID` / `APP_HASH` 在构建时注入为 `BuildConfig.TG_APP_ID` / `TG_APP_HASH`。

### 命令行构建（Windows 用 `gradlew.bat`）
```bash
# ARM64
./gradlew :TMessagesProj_AppStandalone:assembleAfatStandalone

# ARMv7（32 位）
./gradlew :TMessagesProj_AppStandalone:assembleAfat32Standalone
```
产物：`TMessagesProj_AppStandalone/build/outputs/apk/afat/standalone/app.apk` 与 `.../afat32/standalone/app.apk`。

说明：
- 构建前 Gradle 任务 `applyVpnTgNativePatches` 会对 `TMessagesProj/jni/tgcalls` 幂等应用 `patches/tgcalls-socks5.patch`（需要子模块的 `.git`，正常 `submodule update` 后即有）。
- `vpn-core` 的 `prepareXray` 任务会从 Xray-core 官方 Release 下载 v26.11.9 并按 SHA-256 校验，缓存在 `~/.gradle/vpntg-xray/`；不随仓库提交。
- 默认使用上游仓库自带的公开测试签名 keystore（`TMessagesProj/config/release.keystore`，别名 `androidkey`、密码 `android`），仅适合本地测试。正式分发请换成自己的 keystore，详见下一节。

### 签名与正式分发（换成自己的 keystore）

应用内更新会校验「下载的 APK 签名证书」与「已安装应用的签名证书」完全一致，否则拒绝安装。所以**第一次对外发布就必须用你自己的 keystore，并且以后所有版本（本地构建和 CI 发布）都用同一份 keystore**。

1. 生成自己的 keystore（放在仓库目录之外，例如 `C://Users//<你>//keys//vpntg-release.keystore`）：
   ```bash
   keytool -genkeypair -v -keystore vpntg-release.keystore -alias vpntg \
     -keyalg RSA -keysize 2048 -validity 36500
   ```
   按提示设置密码与证书信息。**请把 keystore 文件和密码多处备份**——丢失后无法给已安装用户推送可覆盖安装的更新。
2. 本地构建：在仓库根目录创建 `keystore.properties`（已被 `.gitignore` 忽略）：
   ```properties
   VPNTG_KEYSTORE_FILE=C:/Users/<你>/keys/vpntg-release.keystore
   VPNTG_KEYSTORE_PASSWORD=<store 密码>
   VPNTG_KEY_ALIAS=vpntg
   VPNTG_KEY_PASSWORD=<key 密码，通常与 store 密码相同>
   ```
   （也可以用环境变量 `ORG_GRADLE_PROJECT_VPNTG_KEYSTORE_FILE` 等，或写进 `~/.gradle/gradle.properties`。不配置这些时回退到公开测试 keystore。）
3. CI 发布：把 keystore 转成 Base64 存进 secret：
   ```bash
   base64 -w0 vpntg-release.keystore > vpntg-release.keystore.b64
   ```
   在 GitHub 仓库 Settings → Secrets and variables → Actions 新建：
   - `RELEASE_KEYSTORE_BASE64`：`vpntg-release.keystore.b64` 的全部内容（一行）
   - `RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`
   workflow 的 `Configure release signing` 步骤会解码到 runner 临时目录并通过 `ORG_GRADLE_PROJECT_*` 交给 Gradle；未配置该 secret 时会打警告并用测试签名构建。
4. 换签名后需要卸载之前用测试签名安装的旧版，再装新签名的版本。

### GitHub Actions 自动发布：`.github/workflows/build-release.yml`
- 触发：推送 `v*` 标签，或手动 `workflow_dispatch`。
- 流程：拉取 submodule → 安装 SDK/NDK/CMake → 构建 `afat` 与 `afat32` 两个 standalone 变体 → 重命名为更新器约定的资产名 → 创建/更新 GitHub Release（`v<APP_VERSION_NAME>`）并上传两个 APK。
- 需要 secrets：`TG_APP_ID`、`TG_APP_HASH`；正式发布还需签名 4 件套（`RELEASE_KEYSTORE_BASE64`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`）。
- 若推送的 tag 名不是 `v<APP_VERSION_NAME>`，Release 仍以 workflow 计算出的 `v<APP_VERSION_NAME>` 为 tag。

## 5. 默认订阅清单维护

文件：`vpn-default-subscription.json`
```json
{
  "name": "赔钱机场",
  "url": "https://dasho.pqjc.site/api/v1/pq/cdc9b46f88518bb07d25b2847db94d80",
  "updated_at": "2026-12-21",
  "note": "..."
}
```
- 修改后在 `main` 分支提交即可；App 在启动 / 刷新默认订阅时拉取并更新本地名称与 URL。
- 只接受 `https://` 开头的 URL；字段非法时 App 会忽略该清单并保留旧值 / 内置值。
- 若更换仓库用户名或分支，需要同步修改 `DefaultSubscriptionManifest.kt` 中的 `RAW_URL` / 镜像地址以及 `GithubUpdaterController.java` 中的仓库路径（当前为 `Muzi2333/VPN-TG`，分支 `main`）。

## 6. 与 Tejar 的关系

本项目是从作者此前的 Tejar 分叉整理而来的**独立新仓库**：功能、思路与部分代码移植自 Tejar，但品牌为 VPN TG、包名为 `io.github.muzi2333.vpntg`、图标使用原版 Telegram 图标、自更新指向 `Muzi2333/VPN-TG`，与 Tejar 原仓库及其上游仓库互不关联；本项目不会向上游 Telegram 仓库提交任何 Issue / PR / 评论。

## 7. 许可与第三方组件

- 整体以 **GNU GPL v3** 发布（见 [LICENSE](LICENSE)）。
- 上游 Telegram Android 代码为 GPL v2 or later（`licenses/GPL-2.0-Telegram-upstream.txt`）。
- sing-box `libbox.aar`：GPL v3 or later（含不得冒用 "sing-box" 名称的附加条件）。
- Xray-core：MPL 2.0（`licenses/MPL-2.0.txt`），以未修改的官方二进制独立进程运行。
- SnakeYAML / Kotlin coroutines / AndroidX：Apache 2.0（`licenses/Apache-2.0.txt`）。
- 完整清单见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
