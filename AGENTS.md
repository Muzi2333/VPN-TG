# AGENTS.md — 多 AI / Agent 协作规范

> 本文件是 **VPN TG** 仓库中所有 AI 助手、编码 Agent 与自动化脚本的协作契约。
> 任何 Agent 在本仓库动手之前 **必须** 先读完本文件。人类维护者拥有最终裁决权。
>
> 适用范围：Claude Code、Codex、Gemini CLI、Cursor、Copilot、WorkBuddy 及任何读取 `AGENTS.md` 的 Agent。
>
> 本文件本身受 `patches/patch-integrity.json` 保护（登记在 `required_files` 与 `markers` 中），
> 每次上游同步前后由 `scripts/verify-patches.py` 校验。**不要删除或绕过这项保护。**

---

## 1. 项目心智模型（动手前先建立）

VPN TG 是 **Telegram Android 13.4.6（`APP_VERSION_CODE=7421`，上游快照 `229b4045538a512e340ce6881225e896bcb15195`）的分叉**，在其上叠加 VPN / 代理能力（sing-box `libbox` + Xray-core），保留 Telegram 原生 UI 与协议。理解这一点决定了很多规则：

- **本仓库不是 Telegram 全量源码**，而是「补丁层」仓库。分支模型：

  | 分支 | 内容 | 谁可以改 |
  |---|---|---|
  | `upstream-base` | 上游 Telegram 的纯净快照（含 28 个 submodule gitlink，当前 `229b404`） | **仅上游同步流程**，Agent 禁止直接改 |
  | `main` | `upstream-base` + 本项目补丁层（集成主线） | 通过 PR / 受控提交 |
  | `sync/upstream-<版本>` | 同步 workflow 留档分支（与 `main` 同点） | 仅自动化 |
  | `vpn/<版本>` | 升级时手动压平 / 变基后的补丁层留档（如 `vpn/13.4.6` 与 `main` 同点 `b81335e`） | 仅人类维护者在升级时创建 |

- **为什么文件会「丢」**：上游大版本升级时，补丁层可能被**压平为单个提交并 `--force` 推送覆盖 `main`**（13.4.6 即如此）。任何不在新快照提交里的 `main` 提交都会变得不可达（对象还在，但 `main` 上 404）。所以**只在 `main` 上新增文件是不够的**——必须同时登记到 `patches/patch-integrity.json`，否则 `verify-patches.py` 无法在 push 前拦住丢失（`vpn-default-subscription.json` 靠清单幸存，`AGENTS.md` 第一次因未登记而丢失，现已补登记）。

- **补丁层顺序**（改动时须清楚自己在哪一层）：
  1. 构建配置与原生补丁（`:vpn-core`、ARM ABI、Xray 打包、`patches/tgcalls-socks5.patch` + `applyVpnTgNativePatches`、`patches/patch-integrity.json`）
  2. `vpn-core`：sing-box / Xray 封装、订阅解析与更新（含**每订阅**白名单 / 黑名单）、配置仓库、关键词过滤、默认订阅清单同步
  3. Telegram 集成：`ApplicationLoader`、`BuildVars`（`BuildConfig.TG_APP_ID/HASH`）、`VoIPService`、webrtc SOCKS5、`VpnOutgoingKeeper`、通知与更新
  4. VPN 设置界面：`VpnSettingsActivity`（每订阅白 / 黑名单编辑、节点卡片）、`TelegramProxyBridge`、`AboutAppActivity` 及各入口
  5. 品牌、包名、版本号、自更新、中文字符串与文档

- **核心目录职责**：

  | 路径 | 职责 |
  |---|---|
  | `vpn-core/src/main/java/com/telegram/vpncore/` | 全部 VPN 业务逻辑（订阅解析、代理管理、自动连接、过滤），Kotlin |
  | `vpn-core/libs/libbox.aar` | sing-box 预编译 AAR（随仓库提交） |
  | `TMessagesProj/src/main/java/org/telegram/` | Telegram 上游代码 + 本项目集成钩子，Java 为主 |
  | `TMessagesProj/src/main/java/org/telegram/ui/vpn/` | VPN 设置 UI（Kotlin 源码，`TMessagesProj` 因此显式启用 Kotlin 插件） |
  | `TMessagesProj/src/main/res/values*/` | 字符串资源（含内置中文 `values-zh/`） |
  | `TMessagesProj_Modules/` | 第三方模块目录：28 个子模块中的 jlatexmath、webrtc、media（media3）等；**jlatexmath 实际目录为 `TMessagesProj_Modules/jlatexmath/jlatexmath`** |
  | `TMessagesProj_AppStandalone/` | standalone 构建变体（afat / afat32） |
  | `patches/` | 对子模块的幂等补丁（`tgcalls-socks5.patch`）与补丁完整性清单 `patch-integrity.json` |
  | `.github/workflows/` | 上游同步（`upstream-sync.yml`）、构建发布（`build-release.yml`） |
  | `scripts/` | 本地同步脚本（`sync-upstream.sh`）与补丁校验（`verify-patches.py`） |

- **工具链版本**（与上游 13.4.6 对齐，不要随意升级）：

  | 项 | 值 |
  |---|---|
  | Gradle / AGP / Kotlin | 8.13 / 8.13.2 / 2.1.0 |
  | compileSdk / buildTools | 36 / 36.0.0（`TMessagesProj`、`AppStandalone`）；`vpn-core` 为 compileSdk 35 |
  | minSdk / targetSdk | 23 / 36（`AppStandalone`）；`vpn-core` 为 21 / 35 |
  | NDK / CMake | 27.2.12479018 / 3.22.1 |
  | Java / Kotlin JVM target | `TMessagesProj`：17（Kotlin 侧必须钉 `JvmTarget.JVM_17`）；`vpn-core`：1.8；`AppStandalone`：1.8（启用核心库脱糖） |
  | 构建用 JDK | 21 |

- **应用内更新会校验 APK 签名证书**，因此签名 keystore 是项目命脉（见 §7 禁区）。

---

## 2. 协作总则（所有 Agent 必须遵守）

1. **先读后写**：修改任何文件前先读它及周边上下文；不确定就查 `README.md`（注意：README 可能滞后于升级，版本 / 子模块数以本文件与远端代码为准）。
2. **一次只做一件事**：一个任务一个分支一个提交主题，禁止把无关改动打包进同一提交。
3. **最小改动**：只动任务范围内的文件。发现范围外的问题，记录到交接说明里，不要顺手改。
4. **不破坏上游可同步性**：改动尽量避开 §5 的「上游同步冲突热点」；必须改时在提交说明里标注，便于 rebase 时人工确认。
5. **可验证**：每个任务完成后必须跑 §6 的验证清单，未验证不得声称完成。
6. **留痕**：决策、取舍、未解问题写进提交说明或交接记录，让下一个 Agent 无需重新推理。
7. **补丁登记**：新增补丁层文件，或在既有文件里依赖关键代码标记时，必须在**同一次提交**里更新 `patches/patch-integrity.json`（`required_files` / `markers` / `forbidden`），并运行 `python3 scripts/verify-patches.py` 确认 exit 0。没登记的补丁，下一次上游升级就可能被静默丢弃。
8. **不绕过校验**：不得为了让检查通过而删除清单条目、删改 `verify-patches.py` 或跳过 workflow 步骤；确需调整保护项时上报人类维护者。

---

## 3. 角色与职责（泳道分工）

多个 Agent 并行时，**按泳道认领任务**，避免同时改同一文件。每个泳道有明确的「主场文件」与「禁碰文件」。

| 泳道 / 角色 | 主场（可主导修改） | 需协调（改动前知会其他 Agent） | 禁碰 |
|---|---|---|---|
| **A. core-engine**（VPN 内核） | `vpn-core/` 全部 | `TMessagesProj/build.gradle`（依赖 / Kotlin 配置） | Telegram UI 代码 |
| **B. telegram-integration**（上游集成） | `TMessagesProj/src/main/java/org/telegram/messenger/`、`voip/`、`BuildVars.java` | `gradle.properties`、`ApplicationLoader.java`、`LaunchActivity.java`、`SettingsActivity.java` | `vpn-core/`、UI 布局 |
| **C. ui-localization**（界面与文案） | `org/telegram/ui/vpn/`、`values-zh/`、`values/strings.xml`、`VpnUiText` | `AboutAppActivity` 等入口 Activity | `vpn-core/`、构建脚本 |
| **D. build-infra**（构建 / CI / 原生补丁） | `*.gradle`、`gradle.properties`、`settings.gradle`、`patches/`（含 `patch-integrity.json`）、`scripts/`、`.github/workflows/`、`Dockerfile` | 任何与版本号 / 依赖相关的跨泳道改动；清单条目的增删 | 业务源码 |
| **E. docs-release**（文档 / 发布 / 订阅清单） | `README.md`、`AGENTS.md`、`THIRD_PARTY_NOTICES.md`、`vpn-default-subscription.json`、`licenses/` | 涉及行为变更的文档（须与代码 Agent 对齐）；同步改清单里的文档标记 | 源码、构建脚本 |

**认领规则**：任务开始时在交接记录里写明「泳道 + 任务 + 涉及文件」。若两个 Agent 需要改同一文件，由优先级更高者（D 构建 > B 集成 > A 内核 > C UI > E 文档）先改，另一者基于其结果 rebase，禁止同时写。

---

## 4. 任务协议与提交规范

### 4.1 任务生命周期

```
领取 → 认领登记 → 建分支 → 实现 → 本地验证（含 verify-patches） → 提交 → 交接 → 合并
```

- **建分支**：从 `main` 切出，命名 `<泳道代号>/<简短描述>`，例如 `a-core/fix-vless-parse`、`d-build/bump-ndk`。
- **提交信息**：Conventional Commits，`<type>(<scope>): <描述>`。
  - `type`：`feat` / `fix` / `refactor` / `docs` / `build` / `ci` / `chore`
  - `scope`：泳道或模块，如 `vpn-core`、`ui`、`build`、`docs`、`patches`
  - 例：`fix(vpn-core): 修复 hysteria2 链接解析丢失 sni`
- **交接**：提交后在交接记录里写明「改了什么 / 为什么 / 验证结果 / 遗留问题 / 影响哪些泳道」。

### 4.2 提交前必做（防污染）

```bash
# 只暂存任务范围内的文件，禁止 git add -A / git add .
git add <明确的文件路径>

# 确认暂存区没有敏感文件、子模块、构建产物（见 §7）
git diff --cached --name-only

# 补丁层完整性（必跑）
python3 scripts/verify-patches.py

# 提交
git commit -m "<type>(<scope>): <描述>"
```

> `git status` 若显示子模块 `modified`（tgcalls / boost-regex 等），**不要** `git add` 它们——那是本地子模块状态，不属于本次任务。

### 4.3 合并策略

- 用 **rebase 合并**到 `main`：`git fetch origin && git rebase origin/main`，保持补丁层线性，便于上游同步。
- 禁止 `--force` 推送 `main` / `upstream-base`（仅上游同步脚本 `sync-upstream.sh --push` 可 `--force --atomic`）。
- 特性分支可自由 force-push 自己的分支。

---

## 5. 上游同步冲突热点（改动前必看）

上游同步（`scripts/sync-upstream.sh` / `.github/workflows/upstream-sync.yml`）会把 `upstream-base..main` 的补丁 rebase 到新快照。以下文件**每次同步都可能冲突**，改动它们要格外克制，并在提交说明里说明理由：

| 文件 | 必须保留的本项目内容 |
|---|---|
| `gradle.properties` | `APP_PACKAGE=io.github.muzi2333.vpntg`；`APP_VERSION_NAME` / `APP_VERSION_CODE` 取上游新值（当前 13.4.6 / 7421） |
| `TMessagesProj/build.gradle` | `apply plugin: 'kotlin-android'` 与 `kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }`；`implementation project(':vpn-core')`；`TG_APP_ID` / `TG_APP_HASH` / `TELEGRAM_BASE_VERSION` buildConfigField；`applyVpnTgNativePatches`（补丁不适用时必须抛 `GradleException`，**不得静默跳过**）；`ndk { abiFilters 'arm64-v8a', 'armeabi-v7a' }`；`api project(':TMessagesProj_Modules:jlatexmath')` 等模块依赖 |
| `TMessagesProj_AppStandalone/build.gradle` | `packaging.jniLibs`（`useLegacyPackaging` + `keepDebugSymbols '**/libxray.so'`）、`afat` / `afat32` flavor、`versionCode = APP_VERSION_CODE * 10 + abiVersionCode`；**不要**重新加 `applicationIdSuffix` |
| `BuildVars.java` | `APP_ID = BuildConfig.TG_APP_ID` / `TG_APP_HASH`（**禁止**回退为上游硬编码 `APP_ID = 4;`） |
| `ApplicationLoader.java`、`SettingsActivity.java`、`LaunchActivity.java`、`IntroActivity.java`、`LoginActivity.java`、`DataSettingsActivity.java`、`DialogsActivity.java`、`AboutAppActivity.java` | VPN 启动恢复 / 自动连接、设置入口（id 100）、更新提示、仓库链接等钩子（精确标记见清单 `markers`） |
| `TMessagesProj/jni/tgcalls` + `patches/tgcalls-socks5.patch` | SOCKS5 路由补丁：`RawTcpSocket::ConsumeHandshakeByte`、`ReflectorRelayPortFactory`、`relayProxy = *_proxy;`、`_enableP2P && !_proxy`、`(_proxy && server.login != "reflector")` 等标记；上游升级 tgcalls 后 `git apply` 失败会直接构建失败，必须按新 revision 重做 patch |
| `vpn-core/`（`VpnSubscription`、`VpnFilterRepository`、`VpnSubscriptionRepository`） | 每订阅 `whitelist` / `blacklist` 字段与 `VpnFilterRepository.passes` 语义；默认订阅清单同步（`applyRemoteDefault` / `keywordArray`） |
| `vpn-default-subscription.json` | 含 `whitelist` / `blacklist` 字段；GitHub 为唯一真源（本地副本每次同步被覆盖） |

### 5.1 补丁完整性守护（必读）

- **清单**：`patches/patch-integrity.json`
  - `required_files`：文件必须存在（当前含 `AGENTS.md`、`vpn-default-subscription.json`、全部 vpn-core 核心文件、workflows、scripts、`libbox.aar` 等）；
  - `markers`：文件里必须出现的关键字符串（如 `gradle.properties: APP_PACKAGE=...`、`TMessagesProj/build.gradle: JvmTarget.JVM_17 / TG_APP_ID / applyVpnTgNativePatches`、`vpn-default-subscription.json: "whitelist" / "blacklist"`、tgcalls 补丁的 7 个标记、`AGENTS.md: 多 AI / Agent 协作规范`）；
  - `forbidden`：旧 / 坏代码不得残留（如 `BuildVars.java: APP_ID = 4;`、`VpnFilterRepository: PREFS_FILE = "vpn_filter"`）。
- **校验**：`python3 scripts/verify-patches.py [--report FILE]`
  - exit `0` = 通过；`1` = 补丁层缺失（逐项列出 missing file / marker / forbidden）；`2` = 清单或脚本自身错误。
- **自动化**：
  - `.github/workflows/upstream-sync.yml` 每晚 `23 3 * * *`（UTC）先跑基线校验（`Verify current patch layer`），失败即开 issue 并让 job 失败，**不进入同步**；
  - `scripts/sync-upstream.sh --push` 在 rebase 之后、push 之前再跑一次，失败 `exit 4` 且不推送；rebase 冲突 `exit 3` 并写 `sync-conflicts.md`；
  - 同步 workflow 仅在 `SYNC_PAT` 存在（`HAS_PAT`）时才自动触发 `build-release.yml`。
- **绕过风险**：手动「压平 + `--force` 覆盖 `main`」（13.4.6 的做法）**绕过了上述守护**。操作前必须本地跑 `verify-patches.py` 并确认 exit 0；事后立刻在 `main` 上复跑，否则被压掉的文件无人知晓。`AGENTS.md` 第一次丢失正是这个原因（提交在旧基线 `main` 上，晚于 13.4.6 补丁层压平，随后被 `vpn/13.4.6` 覆盖）。
- 新增补丁层文件或关键标记 → 同一次提交里更新清单（泳道 D 主导，泳道 E 配合文档标记）。

**规则**：
- 不要把这些文件当普通文件大改；用最小 diff。
- 上游同步产生冲突时，Agent 不要擅自 `--abort` 或强推，按 README §3 的手动解决流程处理，必要时上报人类维护者。

---

## 6. 验证清单（定义「完成」）

一个任务只有全部通过下列检查才算完成；验证结果必须写进交接记录。

### 6.1 补丁完整性与配置 / 编译验证

```bash
# 0) 补丁层完整性（必跑；改任何补丁层文件 / 升级上游后）
python3 scripts/verify-patches.py

# 1) 配置阶段（快速，检查 settings / 依赖 / 子模块引用）
JAVA_HOME="C:/Users/17604/.jdks/jbr-21.0.13.1" ./gradlew projects --console=plain

# 2) 完整编译（ARM64）
./gradlew :TMessagesProj_AppStandalone:assembleAfatStandalone

# 3) 32 位变体（改动涉及 ABI / 打包时必跑）
./gradlew :TMessagesProj_AppStandalone:assembleAfat32Standalone
```

- 产物：`TMessagesProj_AppStandalone/build/outputs/apk/afat/standalone/app.apk`（versionCode `7421*10+9 = 74219`）与 `.../afat32/standalone/app.apk`（`74217`）。
- **判断标准**：`verify-patches.py` exit 0；Gradle `BUILD SUCCESSFUL`。
- **属于噪声的 warning**（不要为此改代码）：上游 `formatted="false"` 字符串、资源缺省值、AGConnect `--W-`、`vpn-core` / `AppStandalone` 的 Java 8 在 JDK 21 下的 source/target 8 废弃提示。
- **不属于噪声**：`compile*Kotlin (21) vs compile*JavaWithJavac (17)` 的 JVM target 校验失败 → 说明 `TMessagesProj/build.gradle` 里 `JvmTarget.JVM_17` 的 pin 丢了，必须修。
- **不属于噪声**：`applyVpnTgNativePatches` 抛 `native SOCKS5 patch does not apply to this tgcalls version` → tgcalls revision 变了，需要按新 revision 重做 `patches/tgcalls-socks5.patch`。

### 6.2 敏感文件与污染检查

```bash
git diff --cached --name-only   # 确认无 §7 禁区文件、无子模块、无 build/ 产物
```

### 6.3 行为一致性检查（按改动类型）

- 改**订阅解析 / 链接格式** → 确认 `LinkParser` / 各 `*Parser` 的既有格式未回归；白 / 黑名单是**按订阅**的（`VpnSubscription.whitelist/blacklist`），`VpnFilterRepository.passes` 语义不变。
- 改**默认订阅** → 只改 `vpn-default-subscription.json`（main），字段 `name` / `url` / `whitelist` / `blacklist` / `updated_at`，URL 必须 `https://`；白 / 黑名单以 GitHub JSON 为准（每次同步覆盖本地）；不要改内置回退值除非同步改 `DefaultSubscriptionManifest.kt`；`url` 变更会清空旧服务器并重新拉取。
- 改**中文文案** → 确认 `values-zh/` 与 `VpnUiText.kt` 内置表一致（如 `VpnDefaultListsNote`、`VpnFilterWhitelistHint`、`VpnFilterBlacklistHint`、`VpnAutoConnectingForChinese`；中文须在断网时也显示）。
- 改**版本号 / 包名** → 确认与更新资产命名规则一致：`VPN-TG-13.4.6-74219-arm64-standalone.apk` / `VPN-TG-13.4.6-74217-armv7-standalone.apk`（afat=9 / afat32=7）。
- 改**构建脚本 / NDK / CMake** → 确认 `applyVpnTgNativePatches` 与 tgcalls 补丁仍幂等生效；`prepareXray`（xray v26.11.9 的 SHA-256）与 `jniLibs` 打包（`useLegacyPackaging`、`keepDebugSymbols`）未被破坏；`TMessagesProj` 的 Java 17 / Kotlin 17 与 `vpn-core`、`AppStandalone` 的 1.8 各自保持自洽。

---

## 7. 禁区（Hard Rules — 违反即回滚）

1. **绝不提交敏感文件**：`local.properties`、`keystore.properties`、`*.keystore`、`*.keystore.*`、`docs/`、`DEVELOPMENT.md`（均已在 `.gitignore`，但提交前仍须用 `git diff --cached` 复核）。
2. **绝不提交 API 凭据**：`TG_APP_ID` / `TG_APP_HASH` 只进 `local.properties` 或 CI secrets，绝不入库、绝不写进文档 / 日志 / 示例。
3. **绝不改签名 keystore 与签名配置**（除非人类维护者明确要求换签名）：应用内更新校验签名一致性，换签名会导致老用户无法覆盖安装。
4. **绝不修改子模块内容**并当作主仓库改动提交：28 个子模块是从 `upstream-base` 继承的 gitlink，改动它们应到各自仓库 / 走补丁机制（`patches/`）。
5. **绝不 force-push `main` / `upstream-base`**（仅上游同步脚本 / workflow 例外）；**未跑 `verify-patches.py` 前绝不手动压平或强推 `main`**。
6. **绝不直接向 Telegram 上游仓库提 Issue / PR / 评论**（见 README §6）。
7. **绝不使用 `git add -A` / `git add .`** 暂存全部改动（会误伤子模块与本地产物）。
8. **不要「顺手修复」无关警告**：上游固有 warning 不作为改动理由。
9. **绝不删除 / 削弱 `patches/patch-integrity.json` 的保护项**（`AGENTS.md`、`vpn-default-subscription.json`、vpn-core 与 tgcalls 标记等）或跳过 `verify-patches.py` 来「让检查通过」。

---

## 8. 环境注意事项（当前开发机）

> 以下是本机已踩过的坑，Agent 在命令行验证时若遇到，按此处理；Android Studio 自带 JBR 通常不受影响。

- **Git Bash 下直接跑 `gradlew` 会因 `JAVA_HOME` 未设置失败**：需显式指定 JDK 21，例如 `JAVA_HOME="C:/Users/17604/.jdks/jbr-21.0.13.1"`。Android Studio 自带 JBR 是 JDK 25，与 Gradle 8.13 不兼容，命令行别用它。
- **`applyVpnTgNativePatches` 任务的 `git` 子进程在 Git Bash 中可能因 PATH 转换启动失败**：这是命令行环境问题，Android Studio 中 git 正常。
- **命令行触发 `cmake.exe` 可能遇到权限提升（error=740）**：native 配置的最终确认以 Android Studio Sync 为准。
- **子模块必须已初始化**：`git submodule update --init --recursive`；13.4.6 起共 28 个子模块，首次拉取体积很大、本机网络下实测仅 20–40 KiB/s，建议 `git fetch --filter=blob:none` 或只拉需要的 ref（且**不要**把 git 管道接 `tail` 之类隐藏退出码）。
- **jlatexmath 路径已迁移**：`.gitmodules` 里子模块名仍写作 `TMessagesProj/lib/jlatexmath`，但 path 为 `TMessagesProj_Modules/jlatexmath`（Gradle 项目目录 `TMessagesProj_Modules/jlatexmath/jlatexmath`）；git 子模块元数据在 `.git/modules/TMessagesProj/lib/jlatexmath`。若 `git status` 报 `fatal: not a git repository: .../xxx/.git`，说明该子模块的 `.git` 指针悬空（指向不存在的 `.git/modules/...`），需用正确 commit 的 module 目录修复，而不是改代码。
- **本地构建用公开测试签名**（`TMessagesProj/config/release.keystore`）；正式分发才换自己的 keystore（见 README §4「签名与正式分发」）。

---

## 9. Agent 间交接记录格式

每个任务完成后，用以下格式输出交接信息（写入 PR 描述 / 提交说明 / 共享任务系统）：

```markdown
### 交接：<任务名>
- 泳道 / Agent：<A-core / B-integration / ...>
- 分支：<branch-name>
- 改动文件：<逐项列出>
- 改动摘要：<一句话>
- 决策与取舍：<为什么这么做>
- 补丁校验：<verify-patches.py exit 0（files=… markers=… failures=0）/ 未跑及原因>
- 验证结果：<BUILD SUCCESSFUL / 未跑及原因>
- 敏感检查：<git diff --cached 已确认无禁区文件>
- 遗留 / 风险：<未解问题、受影响的其他泳道>
- 需人类确认：<如有>
```

---

## 10. 冲突升级

出现以下情况，Agent **停止自动操作**，按交接格式上报人类维护者，不要自行决定：

- 上游同步 rebase 冲突且涉及 §5 热点文件的语义取舍；
- `verify-patches.py` 失败，但缺失项不是本任务改动造成的（可能是上游压平 / 强推或子模块 revision 变更）；
- 需要修改 `patches/patch-integrity.json` 的保护项或 `verify-patches.py` 本身的判定逻辑；
- 两个泳道对同一文件有互斥修改且无法按优先级 auto-merge；
- 任何涉及签名、凭据、版本号、包名、发布的操作；
- 验证失败但原因超出本任务范围（如环境 / 子模块 / 上游变更）。

---

_本规范随项目演进更新。修改本文件本身属于泳道 E（docs-release），需人类维护者确认；改动标题行`多 AI / Agent 协作规范`会使清单 marker 失效，须同步更新 `patches/patch-integrity.json`。_
