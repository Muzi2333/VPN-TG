package org.telegram.ui.vpn


import android.content.Context
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import java.util.Locale

/**
 * Text resolver for the VPN screens (settings, intro/language entries).
 *
 * Telegram compiles its interface strings into binary localization assets and strips the
 * matching Android string resources from release builds (`shrinkResources`), so reading
 * custom strings with [Context.getString] throws [android.content.res.Resources.NotFoundException]
 * at runtime (seen on the intro screen). The VPN vocabulary is therefore kept here as plain
 * Kotlin tables keyed by the generated `R.string` constants: always available, independent of
 * any language pack, network state or the tunnel, and safe to call before login.
 */
object VpnUiText {

    private const val PREFS = "vpn_settings"
    const val KEY_PREFER_CHINESE = "prefer_chinese"

    /** Simplified Chinese labels for every VPN string. */
    private val ZH: Map<Int, String> = mapOf(
        R.string.VpnAccountPage to "账户页面",
        R.string.VpnActive to "使用中",
        R.string.VpnAdd to "添加",
        R.string.VpnAddConfiguration to "添加配置",
        R.string.VpnAddSubscription to "＋ 添加订阅",
        R.string.VpnAddSubscriptionQuestion to "添加订阅？",
        R.string.VpnAddSubscriptionTitle to "添加订阅",
        R.string.VpnAutoConnectingForChinese to "正在自动连接 VPN，连接后将自动切换为中文",
        R.string.VpnAutoReconnect to "自动重连",
        R.string.VpnAutoReconnectSub to "网络变化时重启 VPN",
        R.string.VpnAutoSelect to "自动选择",
        R.string.VpnAutoSelectSub to "先快速连接，再切换到最快的服务器",
        R.string.VpnBlacklist to "黑名单",
        R.string.VpnBlacklistSub to "隐藏名称包含以下任一关键词的服务器",
        R.string.VpnCancel to "取消",
        R.string.VpnClipboardEmpty to "剪贴板为空",
        R.string.VpnConnect to "连接",
        R.string.VpnConnectFirst to "请先连接 — 服务器通过隧道测量",
        R.string.VpnConnected to "已连接",
        R.string.VpnConnectedSuffix to " · 自动重连",
        R.string.VpnConnecting to "连接中...",
        R.string.VpnConnectingThenMeasuring to "正在连接，随后测量服务器…",
        R.string.VpnConnectionFailed to "连接失败",
        R.string.VpnDefaultSubscription to "默认",
        R.string.VpnDisableSubscription to "关闭",
        R.string.VpnDisconnect to "断开",
        R.string.VpnEditSubscriptionTitle to "编辑订阅",
        R.string.VpnEnableSubscription to "启用",
        R.string.VpnEnterHttpsSubscriptionUrl to "请输入 https:// 订阅地址",
        R.string.VpnFailedToFetch to "获取失败：%1\$s",
        R.string.VpnFilterAddBlacklist to "＋ 添加黑名单关键词",
        R.string.VpnFilterAddBlacklistTitle to "添加黑名单关键词",
        R.string.VpnFilterAddWhitelist to "＋ 添加白名单关键词",
        R.string.VpnFilterAddWhitelistTitle to "添加白名单关键词",
        R.string.VpnFilterDelete to "删除",
        R.string.VpnFilterEdit to "编辑",
        R.string.VpnFilterEditBlacklistTitle to "编辑黑名单关键词",
        R.string.VpnFilterEditWhitelistTitle to "编辑白名单关键词",
        R.string.VpnFilterEmptyBlacklist to "（空，不隐藏任何服务器）",
        R.string.VpnFilterEmptyWhitelist to "（未设置，显示全部服务器）",
        R.string.VpnFilterKeywordHint to "输入关键词（多个用逗号分隔）",
        R.string.VpnFilterBlacklistHint to "黑名单关键词（多个用逗号分隔）",
        R.string.VpnFilterWhitelistHint to "白名单关键词（多个用逗号分隔）",
        R.string.VpnDefaultListsNote to "默认订阅的名称和地址由 GitHub 清单决定；黑白名单同步后以 GitHub 为准",
        R.string.VpnFilterSave to "保存",
        R.string.VpnInvalidLink to "无效链接：%1\$s",
        R.string.VpnKeywordFilter to "关键词过滤",
        R.string.VpnLoadedServers to "已加载 %1\$d 个服务器%2\$s",
        R.string.VpnLooksLikeSubscription to "“%1\$s”看起来是订阅链接，而不是服务器。要把它添加为订阅吗？",
        R.string.VpnMeasuringServers to "正在测量服务器…",
        R.string.VpnNoAppCanOpenLink to "没有应用可以打开此链接",
        R.string.VpnNoConfigsMatchFilter to "没有符合关键词过滤的服务器",
        R.string.VpnNoSavedConfigurations to "暂无已保存的配置",
        R.string.VpnNoSubscriptions to "暂无订阅",
        R.string.VpnNotConnected to "未连接",
        R.string.VpnOk to "好",
        R.string.VpnPaste to "粘贴",
        R.string.VpnPaused to "已暂停",
        R.string.VpnPausedSuffix to " · 应用在后台",
        R.string.VpnPin to "固定",
        R.string.VpnSavedConfigurations to "已保存的配置",
        R.string.VpnServersSkippedNote to "（已跳过 %1\$d 个：%2\$s）",
        R.string.VpnServersUpToDate to "服务器已是最新%1\$s",
        R.string.VpnSettings to "VPN 代理",
        R.string.VpnSubscriptionDisabled to "已关闭 · 不使用",
        R.string.VpnSubscriptionLinkHint to "订阅链接 — 点击“连接”将其添加为订阅",
        R.string.VpnSubscriptionNameLabel to "名称（例如：我的订阅）",
        R.string.VpnSubscriptionServersUpdated to "%1\$d 台服务器 · 于 %2\$d 分钟前更新",
        R.string.VpnSubscriptionUrlLabel to "订阅地址",
        R.string.VpnSubscriptions to "订阅",
        R.string.VpnSupport to "支持",
        R.string.VpnSwitchToChinese to "继续使用简体中文",
        R.string.VpnSwitchedTo to "已切换到 %1\$s%2\$s",
        R.string.VpnUnpin to "取消固定",
        R.string.VpnUpdateSubscriptionFirst to "请先更新订阅",
        R.string.VpnUse to "使用",
        R.string.VpnWhitelist to "白名单",
        R.string.VpnWhitelistSub to "只显示名称包含以下任一关键词的服务器，留空显示全部",
    )

    /** Default labels (English UI). */
    private val EN: Map<Int, String> = mapOf(
        R.string.VpnAccountPage to "Account page",
        R.string.VpnActive to "ACTIVE",
        R.string.VpnAdd to "Add",
        R.string.VpnAddConfiguration to "Add Configuration",
        R.string.VpnAddSubscription to "+ Add Subscription",
        R.string.VpnAddSubscriptionQuestion to "Add subscription?",
        R.string.VpnAddSubscriptionTitle to "Add Subscription",
        R.string.VpnAutoConnectingForChinese to "正在自动连接 VPN，连接后将自动切换为中文",
        R.string.VpnAutoReconnect to "Auto-reconnect",
        R.string.VpnAutoReconnectSub to "Restart VPN on network change",
        R.string.VpnAutoSelect to "Auto-select",
        R.string.VpnAutoSelectSub to "Connect fast, then move to the fastest server",
        R.string.VpnBlacklist to "Blacklist",
        R.string.VpnBlacklistSub to "Hide servers whose name contains one of these keywords.",
        R.string.VpnCancel to "Cancel",
        R.string.VpnClipboardEmpty to "Clipboard is empty",
        R.string.VpnConnect to "Connect",
        R.string.VpnConnectFirst to "Connect first — servers are measured through the tunnel",
        R.string.VpnConnected to "Connected",
        R.string.VpnConnectedSuffix to " · Auto-reconnect",
        R.string.VpnConnecting to "Connecting...",
        R.string.VpnConnectingThenMeasuring to "Connecting, then measuring servers…",
        R.string.VpnConnectionFailed to "Connection failed",
        R.string.VpnDefaultSubscription to "Default",
        R.string.VpnDisableSubscription to "Disable",
        R.string.VpnDisconnect to "Disconnect",
        R.string.VpnEditSubscriptionTitle to "Edit subscription",
        R.string.VpnEnableSubscription to "Enable",
        R.string.VpnEnterHttpsSubscriptionUrl to "Enter an https:// subscription URL",
        R.string.VpnFailedToFetch to "Failed to fetch: %1\$s",
        R.string.VpnFilterAddBlacklist to "+ Add blacklist keyword",
        R.string.VpnFilterAddBlacklistTitle to "Add blacklist keyword",
        R.string.VpnFilterAddWhitelist to "+ Add whitelist keyword",
        R.string.VpnFilterAddWhitelistTitle to "Add whitelist keyword",
        R.string.VpnFilterDelete to "Delete",
        R.string.VpnFilterEdit to "Edit",
        R.string.VpnFilterEditBlacklistTitle to "Edit blacklist keyword",
        R.string.VpnFilterEditWhitelistTitle to "Edit whitelist keyword",
        R.string.VpnFilterEmptyBlacklist to "(none — nothing is hidden)",
        R.string.VpnFilterEmptyWhitelist to "(none — all servers are shown)",
        R.string.VpnFilterKeywordHint to "Keyword (separate multiple with commas)",
        R.string.VpnFilterBlacklistHint to "Blacklist keywords (comma-separated)",
        R.string.VpnFilterWhitelistHint to "Whitelist keywords (comma-separated)",
        R.string.VpnDefaultListsNote to "The default subscription's name and URL come from the GitHub manifest; its whitelist/blacklist is overwritten on sync.",
        R.string.VpnFilterSave to "Save",
        R.string.VpnInvalidLink to "Invalid link: %1\$s",
        R.string.VpnKeywordFilter to "Keyword filter",
        R.string.VpnLoadedServers to "Loaded %1\$d servers%2\$s",
        R.string.VpnLooksLikeSubscription to "\"%1\$s\" looks like a subscription link, not a server. Add it as a subscription?",
        R.string.VpnMeasuringServers to "Measuring servers…",
        R.string.VpnNoAppCanOpenLink to "No app can open this link",
        R.string.VpnNoConfigsMatchFilter to "No servers match the keyword filter",
        R.string.VpnNoSavedConfigurations to "No saved configurations",
        R.string.VpnNoSubscriptions to "No subscriptions yet",
        R.string.VpnNotConnected to "Not connected",
        R.string.VpnOk to "OK",
        R.string.VpnPaste to "Paste",
        R.string.VpnPaused to "Paused",
        R.string.VpnPausedSuffix to " · app in background",
        R.string.VpnPin to "Pin",
        R.string.VpnSavedConfigurations to "Saved Configurations",
        R.string.VpnServersSkippedNote to " (skipped %1\$d: %2\$s)",
        R.string.VpnServersUpToDate to "Servers are up to date%1\$s",
        R.string.VpnSettings to "VPN Proxy",
        R.string.VpnSubscriptionDisabled to "Disabled — not in use",
        R.string.VpnSubscriptionLinkHint to "Subscription link — press Connect to add it as a subscription",
        R.string.VpnSubscriptionNameLabel to "Name (e.g. My Sub)",
        R.string.VpnSubscriptionServersUpdated to "%1\$d servers · updated %2\$dm ago",
        R.string.VpnSubscriptionUrlLabel to "Subscription URL",
        R.string.VpnSubscriptions to "Subscriptions",
        R.string.VpnSupport to "Support",
        R.string.VpnSwitchToChinese to "继续使用简体中文",
        R.string.VpnSwitchedTo to "Switched to %1\$s%2\$s",
        R.string.VpnUnpin to "Unpin",
        R.string.VpnUpdateSubscriptionFirst to "Update subscription first",
        R.string.VpnUse to "USE",
        R.string.VpnWhitelist to "Whitelist",
        R.string.VpnWhitelistSub to "Show only servers whose name contains one of these keywords. Empty shows all.",
    )

    /** Whether the VPN screens should be shown in Simplified Chinese. */
    @JvmStatic
    fun preferChinese(context: Context): Boolean {
        val app = context.applicationContext
        if (app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_PREFER_CHINESE, false)
        ) {
            return true
        }
        val controller = LocaleController.getInstance()
        val current = controller.currentLocaleInfo
        if (current != null && current.shortName != null && current.shortName.startsWith("zh")) {
            return true
        }
        val system = controller.systemDefaultLocale
        return system != null && "zh".equals(system.language, ignoreCase = true)
    }

    /** Remembers an explicit Chinese choice made before a language pack is available. */
    @JvmStatic
    fun setPreferChinese(context: Context, value: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PREFER_CHINESE, value)
            .apply()
    }

    @JvmStatic
    fun get(context: Context, res: Int): String {
        val table = if (preferChinese(context)) ZH else EN
        table[res]?.let { return it }
        // Not a VPN label: fall back to Telegram's own localization, then to Android resources
        // guarded so a stripped resource can never crash the app.
        val localized = try {
            LocaleController.getString(res)
        } catch (t: Throwable) {
            null
        }
        if (localized != null && !localized.startsWith("LOC_ERR")) {
            return localized
        }
        return try {
            context.getString(res)
        } catch (t: Throwable) {
            ""
        }
    }

    @JvmStatic
    fun format(context: Context, res: Int, vararg args: Any): String {
        val template = get(context, res)
        return try {
            String.format(Locale.getDefault(), template, *args)
        } catch (t: Throwable) {
            template
        }
    }
}
