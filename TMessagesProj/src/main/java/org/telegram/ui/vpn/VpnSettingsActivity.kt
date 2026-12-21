package org.telegram.ui.vpn

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.*
import com.telegram.vpncore.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.messenger.R
import org.telegram.ui.Components.EditTextBoldCursor

class VpnSettingsActivity : BaseFragment() {

    private lateinit var manager: VpnProxyManager
    private lateinit var repository: VpnConfigRepository
    private lateinit var subscriptionRepository: VpnSubscriptionRepository
    private lateinit var filterRepository: VpnFilterRepository
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private var subscriptionsContainer: LinearLayout? = null
    private var whitelistContainer: LinearLayout? = null
    private var blacklistContainer: LinearLayout? = null
    /** Mirrors the Auto-select switch; the repository holds the stored value. */
    private var autoSelectEnabled = true
    /**
     * True only while this screen is on top. Auto-select keeps working in the background
     * (measurements arrive, the tunnel moves to the fastest server) but its feedback belongs
     * to this screen — a toast fired from here would otherwise land on top of a chat.
     */
    private var screenVisible = false
    private var pendingMeasureAfterConnect = false
    // configId -> latency in ms as measured by the core itself (-1 = no answer).
    // Seeded from the manager, which restores the last run from disk, so the numbers are
    // already on screen before a fresh measurement finishes.
    private var latency: Map<String, Int> = emptyMap()

    private lateinit var linkInput: EditText
    private lateinit var statusView: TextView
    private lateinit var statusSubView: TextView
    private lateinit var configInfoView: TextView
    private lateinit var statusDot: View
    private lateinit var statusCard: LinearLayout
    private lateinit var autoReconnectRow: LinearLayout
    private lateinit var autoReconnectSwitch: Switch
    private lateinit var autoReconnectIcon: View
    private lateinit var connectBtn: TextView
    private lateinit var disconnectBtn: TextView
    private lateinit var errorCard: LinearLayout
    private lateinit var errorText: TextView
    private var configsContainer: LinearLayout? = null
    private var btnRow: LinearLayout? = null

    private val configs = mutableListOf<VpnConfig>()

    private val PREFS_NAME = "vpn_settings"
    private val KEY_AUTO_RECONNECT = "auto_reconnect"

    private lateinit var autoSelectSwitch: Switch

    // Colors
    private val COLOR_GREEN = 0xFF4CAF50.toInt()
    private val COLOR_GREEN_BG = 0x1A4CAF50.toInt()
    private val COLOR_ORANGE = 0xFFFF9800.toInt()
    private val COLOR_ORANGE_BG = 0x1AFF9800.toInt()
    private val COLOR_RED = 0xFFF44336.toInt()
    private val COLOR_RED_BG = 0x1AF44336.toInt()
    private val COLOR_GRAY = 0xFF9E9E9E.toInt()
    private val COLOR_GRAY_BG = 0x1A9E9E9E.toInt()
    private val COLOR_ACCENT = 0xFF6C5CE7.toInt()
    private val COLOR_ACCENT_BG = 0x1A6C5CE7.toInt()

    override fun createView(context: Context): View {
        manager = VpnProxyManager.getInstance(context)
        repository = VpnConfigRepository(context)
        subscriptionRepository = VpnSubscriptionRepository(context)
        filterRepository = VpnFilterRepository(context)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedAutoReconnect = prefs.getBoolean(KEY_AUTO_RECONNECT, true)
        manager.autoReconnect = savedAutoReconnect
        autoSelectEnabled = repository.isAutoSelect()

        latency = manager.latency.value
        scope.launch {
            manager.latency.collect { updated ->
                latency = updated
                rebuildConfigsList()
                applyAutoSelect(context)
            }
        }
        // Re-measure when the tunnel is up; skip while paused or connecting.
        if (manager.isRunning()) {
            manager.measureLatencyAsync()
        }

        actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back)
        actionBar.setTitle(LocaleController.getString(R.string.VpnSettings))
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val dp = { v: Int -> AndroidUtilities.dp(v.toFloat()) }

        val scroll = ScrollView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            isVerticalScrollBarEnabled = false
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }

        // ════════════════════ STATUS CARD ════════════════════
        statusCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundRect(dp(16), Theme.getColor(Theme.key_windowBackgroundGray))
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = marginParams(bottom = dp(12))
        }

        val statusRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        statusDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                marginEnd = dp(12)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_GRAY)
            }
        }
        statusRow.addView(statusDot)

        statusView = TextView(context).apply {
            text = LocaleController.getString(R.string.VpnNotConnected)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
        }
        statusRow.addView(statusView)
        statusCard.addView(statusRow)

        statusSubView = TextView(context).apply {
            visibility = View.GONE
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            textSize = 13f
            setPadding(dp(22), dp(4), 0, 0)
        }
        statusCard.addView(statusSubView)

        root.addView(statusCard)

        // ════════════════════ ERROR CARD ════════════════════
        errorCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundRect(dp(12), COLOR_RED_BG)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = marginParams(bottom = dp(12))
            visibility = View.GONE
        }

        val errorIcon = TextView(context).apply {
            text = "!"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(COLOR_RED)
            gravity = Gravity.CENTER
            val size = dp(24)
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(12) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), COLOR_RED)
            }
        }
        errorCard.addView(errorIcon)

        errorText = TextView(context).apply {
            setTextColor(COLOR_RED)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        errorCard.addView(errorText)

        val dismissBtn = TextView(context).apply {
            text = LocaleController.getString(R.string.VpnOk)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(COLOR_RED)
            setPadding(dp(12), dp(4), dp(4), dp(4))
            setOnClickListener { errorCard.visibility = View.GONE }
        }
        errorCard.addView(dismissBtn)

        root.addView(errorCard)

        // ════════════════════ AUTO-RECONNECT ════════════════════
        autoReconnectRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundRect(dp(16), if (savedAutoReconnect) COLOR_GREEN_BG else Theme.getColor(Theme.key_windowBackgroundGray))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = marginParams(bottom = dp(12))
        }

        autoReconnectIcon = View(context).apply {
            val size = dp(8)
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(14) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (savedAutoReconnect) COLOR_GREEN else COLOR_GRAY)
            }
        }
        autoReconnectRow.addView(autoReconnectIcon)

        val arTextBlock = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val arTitle = TextView(context).apply {
            text = LocaleController.getString(R.string.VpnAutoReconnect)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            textSize = 15f
        }
        arTextBlock.addView(arTitle)

        val arSub = TextView(context).apply {
            text = LocaleController.getString(R.string.VpnAutoReconnectSub)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            textSize = 12f
        }
        arTextBlock.addView(arSub)
        autoReconnectRow.addView(arTextBlock)

        autoReconnectSwitch = Switch(context).apply {
            isChecked = savedAutoReconnect
            setOnCheckedChangeListener { _, isChecked ->
                manager.autoReconnect = isChecked
                prefs.edit().putBoolean(KEY_AUTO_RECONNECT, isChecked).apply()
                animateAutoReconnect(isChecked)
            }
        }
        autoReconnectRow.addView(autoReconnectSwitch)
        root.addView(autoReconnectRow)

        // ════════════════════ AUTO-SELECT ROW ════════════════════
        val autoSelectRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundRect(dp(16), if (autoSelectEnabled) COLOR_GREEN_BG else Theme.getColor(Theme.key_windowBackgroundGray))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = marginParams(bottom = dp(12))
        }

        val autoSelectDot = View(context).apply {
            val size = dp(8)
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(14) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (autoSelectEnabled) COLOR_GREEN else COLOR_GRAY)
            }
        }
        autoSelectRow.addView(autoSelectDot)

        val asTextBlock = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val asTitle = TextView(context).apply {
            text = LocaleController.getString(R.string.VpnAutoSelect)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            textSize = 15f
        }
        asTextBlock.addView(asTitle)
        val asSub = TextView(context).apply {
            text = LocaleController.getString(R.string.VpnAutoSelectSub)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            textSize = 12f
        }
        asTextBlock.addView(asSub)
        autoSelectRow.addView(asTextBlock)

        autoSelectSwitch = Switch(context).apply {
            isChecked = autoSelectEnabled
            setOnCheckedChangeListener { _, isChecked ->
                autoSelectEnabled = isChecked
                repository.setAutoSelect(isChecked)
                val dotColor = if (isChecked) COLOR_GREEN else COLOR_GRAY
                val bgColor = if (isChecked) COLOR_GREEN_BG else Theme.getColor(Theme.key_windowBackgroundGray)
                (autoSelectDot.background as? GradientDrawable)?.setColor(dotColor)
                autoSelectRow.background = makeRoundRect(dp(16), bgColor)
                if (isChecked) applyAutoSelect(context)
            }
        }
        autoSelectRow.addView(autoSelectSwitch)
        root.addView(autoSelectRow)

        // ════════════════════ SECTION: SUBSCRIPTIONS ════════════════════
        root.addView(sectionLabel(context, LocaleController.getString(R.string.VpnSubscriptions)))

        subscriptionsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(subscriptionsContainer)
        rebuildSubscriptionsList(context)

        // Add subscription button
        val addSubBtn = makeButton(context, LocaleController.getString(R.string.VpnAddSubscription), COLOR_ACCENT_BG, COLOR_ACCENT, dp(12))
        addSubBtn.setOnClickListener { showAddSubscriptionDialog(context) }
        addSubBtn.layoutParams = marginParams(bottom = dp(16))
        root.addView(addSubBtn)

        // ════════════════════ SECTION: ADD CONFIG ════════════════════
        root.addView(sectionLabel(context, LocaleController.getString(R.string.VpnAddConfiguration)))

        linkInput = EditText(context).apply {
            hint = "vless://  vmess://  ss://  trojan://"
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText))
            background = makeRoundRect(dp(12), Theme.getColor(Theme.key_windowBackgroundGray))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = false
            layoutParams = marginParams(bottom = dp(8))
        }
        root.addView(linkInput)

        // Config preview
        configInfoView = TextView(context).apply {
            visibility = View.GONE
            setTextColor(COLOR_ACCENT)
            textSize = 12f
            background = makeRoundRect(dp(8), COLOR_ACCENT_BG)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = marginParams(bottom = dp(8))
        }
        root.addView(configInfoView)

        // Buttons
        btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = marginParams(bottom = dp(16))
        }

        val pasteBtn = makeButton(context, LocaleController.getString(R.string.VpnPaste), Theme.getColor(Theme.key_windowBackgroundGray),
            Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), dp(12))
        pasteBtn.setOnClickListener { pasteFromClipboard() }
        (pasteBtn.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        btnRow!!.addView(pasteBtn)

        connectBtn = makeButton(context, LocaleController.getString(R.string.VpnConnect), COLOR_ACCENT, Color.WHITE, dp(12))
        connectBtn.setOnClickListener { onConnectClicked() }
        (connectBtn.layoutParams as LinearLayout.LayoutParams).weight = 1f
        (connectBtn.layoutParams as LinearLayout.LayoutParams).width = 0
        btnRow!!.addView(connectBtn)

        disconnectBtn = makeButton(context, LocaleController.getString(R.string.VpnDisconnect), COLOR_RED_BG, COLOR_RED, dp(12)).apply {
            visibility = View.GONE
        }
        disconnectBtn.setOnClickListener { repository.setVpnRunning(false); manager.stopProxy(); clearProxy() }
        (disconnectBtn.layoutParams as LinearLayout.LayoutParams).weight = 1f
        (disconnectBtn.layoutParams as LinearLayout.LayoutParams).width = 0
        btnRow!!.addView(disconnectBtn)

        root.addView(btnRow)

        // ════════════════════ SECTION: KEYWORD FILTER ════════════════════
        root.addView(sectionLabel(context, LocaleController.getString(R.string.VpnKeywordFilter)))

        whitelistContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(whitelistContainer)

        blacklistContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(blacklistContainer)
        rebuildFilterUi(context)

        // ════════════════════ SECTION: SAVED CONFIGS ════════════════════
        root.addView(sectionLabel(context, LocaleController.getString(R.string.VpnSavedConfigurations)))

        configsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(configsContainer)

        scroll.addView(root)
        fragmentView = scroll

        linkInput.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val t = s?.toString()?.trim() ?: ""
                if (t.length > 20) previewParse(t) else configInfoView.visibility = View.GONE
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        // collect (not collectLatest) — чтобы не пропускать состояния при быстром переключении
        scope.launch {
            manager.state.collect { state ->
                updateUi(state)
                rebuildConfigsList()
                if (pendingMeasureAfterConnect && state is VpnProxyManager.ProxyState.Connected) {
                    pendingMeasureAfterConnect = false
                    manager.measureLatencyAsync()
                }
            }
        }

        // A refresh can finish while this screen is open (manual, or the automatic one on
        // foreground); reload from storage so the lists never show servers that are gone.
        scope.launch {
            SubscriptionUpdater.lastRefresh.drop(1).collect {
                reloadConfigs()
                rebuildSubscriptionsList(context)
            }
        }

        reloadConfigs()

        return scroll
    }

    // ─────────────────────────── Actions ─────────────────────────

    private fun onConnectClicked() {
        val text = linkInput.text.toString().trim()
        if (text.isBlank()) return
        // A subscription URL (or an "add to app" deep link for one) is not a server link.
        val asSubscription = SubscriptionImport.unwrap(text)
        if (asSubscription is SubscriptionImport.Result.Subscription ||
            asSubscription is SubscriptionImport.Result.Rejected
        ) {
            context?.let { offerSubscription(it, asSubscription) }
            return
        }
        manager.parseLink(text)
            .onSuccess { config ->
                // Same as picking a saved server: an explicit choice is held by auto-select.
                pinManualChoice(config.id)
                repository.save(config)
                manager.invalidateCachedConfig()
                repository.setActive(config.id)
                repository.setVpnRunning(true)
                manager.selectServer(config)
                reloadConfigs()
                errorCard.visibility = View.GONE
            }
            .onFailure { e ->
                showError(LocaleController.formatString(R.string.VpnInvalidLink, e.message ?: "").toString())
            }
    }

    private fun pasteFromClipboard() {
        val cb = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cb?.primaryClip?.getItemAt(0)?.text?.toString()
        if (text.isNullOrBlank()) {
            showError(LocaleController.getString(R.string.VpnClipboardEmpty))
            return
        }
        linkInput.setText(text)
        val ctx = context ?: return
        val asSubscription = SubscriptionImport.unwrap(text)
        if (asSubscription !is SubscriptionImport.Result.NotSubscription) offerSubscription(ctx, asSubscription)
    }

    /** Asks before adding a pasted subscription URL; a rejected link just explains why. */
    private fun offerSubscription(context: Context, result: SubscriptionImport.Result) {
        when (result) {
            is SubscriptionImport.Result.Rejected -> showError(result.message)
            is SubscriptionImport.Result.NotSubscription -> {}
            is SubscriptionImport.Result.Subscription -> {
                val label = result.name.ifBlank { android.net.Uri.parse(result.url).host ?: "subscription" }
                AlertDialog.Builder(context)
                    .setTitle(LocaleController.getString(R.string.VpnAddSubscriptionQuestion))
                    .setMessage(LocaleController.formatString(R.string.VpnLooksLikeSubscription, label).toString())
                    .setPositiveButton(LocaleController.getString(R.string.VpnAdd)) { _, _ ->
                        linkInput.setText("")
                        addSubscription(context, result.name, result.url)
                    }
                    .setNegativeButton(LocaleController.getString(R.string.VpnCancel), null)
                    .show()
            }
        }
    }

    private fun addSubscription(context: Context, name: String, url: String) {
        val sub = VpnSubscription(name = name.ifBlank { VpnSubscription.DEFAULT_NAME }, url = url)
        subscriptionRepository.save(sub)
        rebuildSubscriptionsList(context)
        fetchSubscription(context, sub)
    }

    private fun previewParse(text: String) {
        manager.parseLink(text)
            .onSuccess { config ->
                configInfoView.text = buildInfo(config)
                configInfoView.visibility = View.VISIBLE
            }
            .onFailure {
                if (SubscriptionImport.unwrap(text) is SubscriptionImport.Result.Subscription) {
                    configInfoView.text = LocaleController.getString(R.string.VpnSubscriptionLinkHint)
                    configInfoView.visibility = View.VISIBLE
                } else {
                    configInfoView.visibility = View.GONE
                }
            }
    }

    // ─────────────────────────── UI State ─────────────────────────

    private fun updateUi(state: VpnProxyManager.ProxyState) {
        if (fragmentView == null) return
        when (state) {
            is VpnProxyManager.ProxyState.Idle -> {
                statusView.text = LocaleController.getString(R.string.VpnNotConnected)
                statusSubView.visibility = View.GONE
                animateStatusDot(COLOR_GRAY)
                animateStatusCard(COLOR_GRAY_BG)
                connectBtn.visibility = View.VISIBLE
                disconnectBtn.visibility = View.GONE
                connectBtn.isEnabled = true
                connectBtn.alpha = 1f
            }
            is VpnProxyManager.ProxyState.Connecting -> {
                statusView.text = LocaleController.getString(R.string.VpnConnecting)
                statusSubView.visibility = View.GONE
                animateStatusDot(COLOR_ORANGE)
                animateStatusCard(COLOR_ORANGE_BG)
                connectBtn.visibility = View.VISIBLE
                disconnectBtn.visibility = View.GONE
                connectBtn.isEnabled = false
                connectBtn.alpha = 0.5f
                errorCard.visibility = View.GONE
            }
            is VpnProxyManager.ProxyState.Connected -> {
                statusView.text = LocaleController.getString(R.string.VpnConnected)
                statusSubView.text = state.config.displayName +
                    if (manager.autoReconnect) LocaleController.getString(R.string.VpnConnectedSuffix) else ""
                statusSubView.visibility = View.VISIBLE
                animateStatusDot(COLOR_GREEN)
                animateStatusCard(COLOR_GREEN_BG)
                connectBtn.visibility = View.GONE
                disconnectBtn.visibility = View.VISIBLE
                injectProxy()
                errorCard.visibility = View.GONE
            }
            is VpnProxyManager.ProxyState.Paused -> {
                statusView.text = LocaleController.getString(R.string.VpnPaused)
                statusSubView.text = state.config.displayName + LocaleController.getString(R.string.VpnPausedSuffix)
                statusSubView.visibility = View.VISIBLE
                animateStatusDot(COLOR_GRAY)
                animateStatusCard(COLOR_GRAY_BG)
                connectBtn.visibility = View.GONE
                disconnectBtn.visibility = View.VISIBLE
                errorCard.visibility = View.GONE
            }
            is VpnProxyManager.ProxyState.Error -> {
                statusView.text = LocaleController.getString(R.string.VpnConnectionFailed)
                statusSubView.visibility = View.GONE
                animateStatusDot(COLOR_RED)
                animateStatusCard(COLOR_RED_BG)
                connectBtn.visibility = View.VISIBLE
                disconnectBtn.visibility = View.GONE
                connectBtn.isEnabled = true
                connectBtn.alpha = 1f
                showError(state.message)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        screenVisible = true
    }

    override fun onPause() {
        super.onPause()
        screenVisible = false
    }

    /** Screen feedback: shown only while the VPN screen is actually in front of the user. */
    private fun toast(text: String, length: Int = Toast.LENGTH_SHORT) {
        if (!screenVisible) return
        val activity = parentActivity ?: return
        Toast.makeText(activity, text, length).show()
    }

    private fun showError(msg: String) {
        errorText.text = msg
        if (errorCard.visibility == View.GONE) {
            errorCard.visibility = View.VISIBLE
            errorCard.alpha = 0f
            errorCard.translationY = -AndroidUtilities.dp(8f).toFloat()
            errorCard.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(250)
                .start()
        }
    }

    // ─────────────────────────── Animations ─────────────────────────

    private fun animateStatusDot(toColor: Int) {
        val bg = statusDot.background as? GradientDrawable ?: return
        val from = statusDot.tag as? Int ?: COLOR_GRAY
        ValueAnimator.ofObject(ArgbEvaluator(), from, toColor).apply {
            duration = 350
            addUpdateListener { bg.setColor(it.animatedValue as Int) }
            start()
        }
        statusDot.tag = toColor

        // Pulse animation for connecting
        if (toColor == COLOR_ORANGE) {
            statusDot.animate().scaleX(1.3f).scaleY(1.3f).setDuration(400)
                .setInterpolator(OvershootInterpolator())
                .withEndAction {
                    statusDot.animate().scaleX(1f).scaleY(1f).setDuration(300).start()
                }.start()
        }
    }

    private fun animateStatusCard(toColor: Int) {
        val bg = statusCard.background as? GradientDrawable ?: return
        val from = statusCard.tag as? Int ?: Theme.getColor(Theme.key_windowBackgroundGray)
        ValueAnimator.ofObject(ArgbEvaluator(), from, toColor).apply {
            duration = 350
            addUpdateListener { bg.setColor(it.animatedValue as Int) }
            start()
        }
        statusCard.tag = toColor
    }

    private fun animateAutoReconnect(enabled: Boolean) {
        val toColor = if (enabled) COLOR_GREEN_BG else Theme.getColor(Theme.key_windowBackgroundGray)
        val fromColor = autoReconnectRow.tag as? Int ?: Theme.getColor(Theme.key_windowBackgroundGray)
        val bg = autoReconnectRow.background as? GradientDrawable ?: return

        ValueAnimator.ofObject(ArgbEvaluator(), fromColor, toColor).apply {
            duration = 300
            addUpdateListener { bg.setColor(it.animatedValue as Int) }
            start()
        }
        autoReconnectRow.tag = toColor

        val dotBg = autoReconnectIcon.background as? GradientDrawable ?: return
        val dotFrom = autoReconnectIcon.tag as? Int ?: COLOR_GRAY
        val dotTo = if (enabled) COLOR_GREEN else COLOR_GRAY
        ValueAnimator.ofObject(ArgbEvaluator(), dotFrom, dotTo).apply {
            duration = 300
            addUpdateListener { dotBg.setColor(it.animatedValue as Int) }
            start()
        }
        autoReconnectIcon.tag = dotTo

        if (enabled) {
            autoReconnectIcon.animate().scaleX(1.5f).scaleY(1.5f).setDuration(200)
                .withEndAction {
                    autoReconnectIcon.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
                }.start()
        }
    }

    // ─────────────────────────── Config List ─────────────────────────

    private fun rebuildConfigsList() {
        val container = configsContainer ?: return
        val ctx = context ?: return
        container.removeAllViews()
        val dp = { v: Int -> AndroidUtilities.dp(v.toFloat()) }
        val activeId = manager.getCurrentConfig()?.id

        if (configs.isEmpty()) {
            val empty = TextView(ctx).apply {
                // Distinguish "nothing saved" from "everything is hidden by the filter".
                text = LocaleController.getString(
                    if (repository.getAll().isEmpty()) R.string.VpnNoSavedConfigurations
                    else R.string.VpnNoConfigsMatchFilter
                )
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, dp(24), 0, dp(24))
            }
            container.addView(empty)
            return
        }

        val pinnedId = repository.getPinnedId()
        configs.forEach { config ->
            val isActive = config.id == activeId

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundRect(dp(12),
                    if (isActive) COLOR_GREEN_BG else Theme.getColor(Theme.key_windowBackgroundGray))
                setPadding(dp(14), dp(12), dp(10), dp(12))
                layoutParams = marginParams(bottom = dp(8))
            }

            // Protocol badge
            val badge = TextView(ctx).apply {
                // "SHADOWSOCKS" alone would take a third of the row.
                text = config.protocolLabel.uppercase().let { if (it == "SHADOWSOCKS") "SS" else it }
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (isActive) COLOR_GREEN else COLOR_ACCENT)
                background = makeRoundRect(dp(6),
                    if (isActive) 0x334CAF50 else COLOR_ACCENT_BG)
                setPadding(dp(8), dp(3), dp(8), dp(3))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(12) }
            }
            card.addView(badge)

            // Info
            val info = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val name = TextView(ctx).apply {
                text = config.displayName
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
                textSize = 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            info.addView(name)

            val detail = TextView(ctx).apply {
                text = "${config.address}:${config.port}"
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            info.addView(detail)
            card.addView(info)

            // Latency badge. Kept as its own box rather than appended to the address line so
            // it stays readable and does not get truncated with a long host name. A server
            // with no result at all gets no badge — showing "0ms" would read as the fastest
            // server on the list when in fact it is the one that could not be measured.
            val delay = latency[config.id]
            val measured = SingBoxLatency.isMeasured(delay)
            if (measured || SingBoxLatency.isFailed(delay)) {
                val color = when {
                    !measured -> COLOR_RED
                    delay!! < 800 -> COLOR_GREEN
                    delay < 1500 -> COLOR_ORANGE
                    else -> COLOR_RED
                }
                card.addView(TextView(ctx).apply {
                    text = if (measured) "${delay}ms" else "✕"
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(color)
                    background = makeRoundRect(dp(6), (color and 0x00FFFFFF) or 0x33000000)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(8) }
                })
            }

            if (isActive) {
                val activeLabel = TextView(ctx).apply {
                    text = LocaleController.getString(R.string.VpnActive)
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(COLOR_GREEN)
                    setPadding(dp(8), 0, dp(8), 0)
                }
                card.addView(activeLabel)
            } else {
                val useBtn = TextView(ctx).apply {
                    text = LocaleController.getString(R.string.VpnUse)
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(COLOR_ACCENT)
                    setPadding(dp(8), dp(6), dp(6), dp(6))
                    setOnClickListener {
                        // A one-off switch: auto-select may move on after the next measurement.
                        // Use the pin button to keep a server.
                        repository.setActive(config.id)
                        repository.setVpnRunning(true)
                        manager.selectServer(config)
                        reloadConfigs()
                    }
                }
                card.addView(useBtn)
            }

            // Pin: auto-select keeps this server for as long as it answers. Tap again to unpin.
            val isPinned = config.id == pinnedId
            card.addView(TextView(ctx).apply {
                text = "\uD83D\uDCCC"
                textSize = 14f
                alpha = if (isPinned) 1f else 0.25f
                if (isPinned) background = makeRoundRect(dp(8), COLOR_ACCENT_BG)
                setPadding(dp(6), dp(4), dp(6), dp(4))
                contentDescription = LocaleController.getString(if (isPinned) R.string.VpnUnpin else R.string.VpnPin)
                setOnClickListener {
                    if (isPinned) {
                        repository.setPinnedId(null)
                        rebuildConfigsList()
                        applyAutoSelect(ctx)
                    } else {
                        repository.setPinnedId(config.id)
                        repository.setActive(config.id)
                        repository.setVpnRunning(true)
                        manager.selectServer(config)
                        reloadConfigs()
                    }
                }
            })

            val delBtn = TextView(ctx).apply {
                text = "\u2715"
                textSize = 16f
                setTextColor(COLOR_RED)
                setPadding(dp(8), dp(4), dp(2), dp(4))
                setOnClickListener {
                    val wasActive = manager.getCurrentConfig()?.id == config.id
                    if (wasActive) {
                        repository.setVpnRunning(false)
                        manager.stopProxy()
                        clearProxy()
                    }
                    manager.invalidateCachedConfig()
                    repository.delete(config.id)
                    reloadConfigs()
                }
            }
            card.addView(delBtn)

            container.addView(card)
        }
    }

    // ─────────────────────────── Helpers ─────────────────────────

    private fun buildInfo(c: VpnConfig): String {
        val parts = mutableListOf<String>()
        parts.add(c.protocolLabel.uppercase())
        parts.add("${c.address}:${c.port}")
        if (c.security != SecurityType.NONE) parts.add("TLS: ${c.security.name}")
        if (c.sni.isNotBlank()) parts.add("SNI: ${c.sni}")
        if (c.flow.isNotBlank()) parts.add("Flow: ${c.flow}")
        return parts.joinToString(" \u00B7 ")
    }

    private fun sectionLabel(context: Context, text: String): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = marginParams(bottom = AndroidUtilities.dp(8f), top = AndroidUtilities.dp(4f))
        }
    }

    private fun makeButton(context: Context, label: String, bgColor: Int, textColor: Int, radius: Int): TextView {
        return TextView(context).apply {
            text = label
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            gravity = Gravity.CENTER
            background = makeRoundRect(radius, bgColor)
            setPadding(
                AndroidUtilities.dp(20f), AndroidUtilities.dp(12f),
                AndroidUtilities.dp(20f), AndroidUtilities.dp(12f)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun makeRoundRect(radius: Int, color: Int): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = radius.toFloat()
            setColor(color)
        }
    }

    private fun marginParams(
        bottom: Int = 0, top: Int = 0, start: Int = 0, end: Int = 0
    ): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = bottom
            topMargin = top
            marginStart = start
            marginEnd = end
        }
    }

    private fun injectProxy() {
        val (user, pass) = manager.getSocksCredentials()
        TelegramProxyBridge.enableProxy(VpnProxyManager.LOCAL_HOST, VpnProxyManager.LOCAL_PORT, user, pass)
    }

    private fun clearProxy() = TelegramProxyBridge.disableProxy()

    /** Reloads the saved servers through the keyword whitelist/blacklist. */
    private fun reloadConfigs() {
        configs.clear()
        configs.addAll(filterRepository.filter(repository.getAll()))
        rebuildConfigsList()
    }

    // ══════════════════════ KEYWORD FILTER ══════════════════════

    private fun rebuildFilterUi(context: Context) {
        val white = whitelistContainer ?: return
        val black = blacklistContainer ?: return
        rebuildKeywordCard(
            context, white,
            title = LocaleController.getString(R.string.VpnWhitelist),
            subtitle = LocaleController.getString(R.string.VpnWhitelistSub),
            emptyText = LocaleController.getString(R.string.VpnFilterEmptyWhitelist),
            addLabel = LocaleController.getString(R.string.VpnFilterAddWhitelist),
            keywords = filterRepository.getWhitelist(),
            isWhitelist = true
        )
        rebuildKeywordCard(
            context, black,
            title = LocaleController.getString(R.string.VpnBlacklist),
            subtitle = LocaleController.getString(R.string.VpnBlacklistSub),
            emptyText = LocaleController.getString(R.string.VpnFilterEmptyBlacklist),
            addLabel = LocaleController.getString(R.string.VpnFilterAddBlacklist),
            keywords = filterRepository.getBlacklist(),
            isWhitelist = false
        )
    }

    private fun rebuildKeywordCard(
        context: Context,
        container: LinearLayout,
        title: String,
        subtitle: String,
        emptyText: String,
        addLabel: String,
        keywords: List<String>,
        isWhitelist: Boolean
    ) {
        val dp = { v: Int -> AndroidUtilities.dp(v.toFloat()) }
        container.removeAllViews()

        val accent = if (isWhitelist) COLOR_ACCENT else COLOR_RED
        val chipBg = if (isWhitelist) COLOR_ACCENT_BG else COLOR_RED_BG

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundRect(dp(16), Theme.getColor(Theme.key_windowBackgroundGray))
            setPadding(dp(16), dp(14), dp(16), dp(12))
            layoutParams = marginParams(bottom = dp(10))
        }

        card.addView(TextView(context).apply {
            text = title
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(context).apply {
            text = subtitle
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            textSize = 12f
            setPadding(0, dp(2), 0, dp(8))
        })

        if (keywords.isEmpty()) {
            card.addView(TextView(context).apply {
                text = emptyText
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                textSize = 12f
                setPadding(0, dp(2), 0, dp(4))
            })
        } else {
            for (keyword in keywords) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = makeRoundRect(dp(8), chipBg)
                    setPadding(dp(10), dp(6), dp(4), dp(6))
                    layoutParams = marginParams(bottom = dp(6))
                }
                row.addView(TextView(context).apply {
                    text = keyword
                    setTextColor(accent)
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { showKeywordDialog(context, isWhitelist, keyword) }
                })
                row.addView(TextView(context).apply {
                    text = "\u270E"
                    textSize = 14f
                    setTextColor(accent)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    contentDescription = LocaleController.getString(R.string.VpnFilterEdit)
                    setOnClickListener { showKeywordDialog(context, isWhitelist, keyword) }
                })
                row.addView(TextView(context).apply {
                    text = "\u2715"
                    textSize = 14f
                    setTextColor(COLOR_RED)
                    setPadding(dp(8), dp(2), dp(6), dp(2))
                    contentDescription = LocaleController.getString(R.string.VpnFilterDelete)
                    setOnClickListener {
                        val current = if (isWhitelist) filterRepository.getWhitelist() else filterRepository.getBlacklist()
                        saveKeywords(isWhitelist, current.filter { it != keyword })
                    }
                })
                card.addView(row)
            }
        }

        card.addView(TextView(context).apply {
            text = addLabel
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(COLOR_ACCENT)
            setPadding(0, dp(6), 0, dp(2))
            setOnClickListener { showKeywordDialog(context, isWhitelist, null) }
        })

        container.addView(card)
    }

    private fun showKeywordDialog(context: Context, isWhitelist: Boolean, existing: String?) {
        val dp = { v: Int -> AndroidUtilities.dp(v.toFloat()) }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val input = EditTextBoldCursor(context).apply {
            hint = LocaleController.getString(R.string.VpnFilterKeywordHint)
            textSize = 16f
            setSingleLine(true)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4))
            setCursorWidth(1.5f)
            setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                Theme.getColor(Theme.key_text_RedRegular)
            )
            background = null
            setPadding(0, dp(8), 0, dp(8))
            if (existing != null) {
                setText(existing)
                setSelection(existing.length)
            }
        }
        layout.addView(input)

        val titleRes = when {
            isWhitelist && existing == null -> R.string.VpnFilterAddWhitelistTitle
            isWhitelist -> R.string.VpnFilterEditWhitelistTitle
            existing == null -> R.string.VpnFilterAddBlacklistTitle
            else -> R.string.VpnFilterEditBlacklistTitle
        }

        val builder = AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(titleRes))
            .setView(layout)
            .setPositiveButton(LocaleController.getString(R.string.VpnFilterSave)) { _, _ ->
                val parsed = VpnFilterRepository.splitKeywords(input.text.toString())
                val current = if (isWhitelist) filterRepository.getWhitelist() else filterRepository.getBlacklist()
                if (existing == null) {
                    if (parsed.isNotEmpty()) {
                        saveKeywords(isWhitelist, VpnFilterRepository.normalize(current + parsed))
                    }
                } else {
                    // Clearing the field while editing removes the keyword. New keywords take
                    // the old one's place so the list keeps its order.
                    val updated = current.flatMap { if (it == existing) parsed else listOf(it) }
                    saveKeywords(isWhitelist, VpnFilterRepository.normalize(updated))
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.VpnCancel), null)
        if (existing != null) {
            builder.setNeutralButton(LocaleController.getString(R.string.VpnFilterDelete)) { _, _ ->
                val current = if (isWhitelist) filterRepository.getWhitelist() else filterRepository.getBlacklist()
                saveKeywords(isWhitelist, current.filter { it != existing })
            }
        }
        builder.show()
    }

    private fun saveKeywords(isWhitelist: Boolean, keywords: List<String>) {
        if (isWhitelist) filterRepository.setWhitelist(keywords) else filterRepository.setBlacklist(keywords)
        val ctx = context ?: return
        rebuildFilterUi(ctx)
        reloadConfigs()
        // If the active server was just hidden and auto-select is on, move to a visible one.
        if (autoSelectEnabled) applyAutoSelect(ctx)
    }

    // ══════════════════════ SUBSCRIPTIONS ══════════════════════════

    /** Renames a subscription or points it at a different URL (not used for the bundled default). */
    private fun showEditSubscriptionDialog(context: Context, sub: VpnSubscription) {
        val dp = { v: Int -> AndroidUtilities.dp(v.toFloat()) }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        fun field(hintText: String) = EditTextBoldCursor(context).apply {
            hint = hintText
            textSize = 16f
            setSingleLine(true)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4))
            setCursorWidth(1.5f)
            setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                Theme.getColor(Theme.key_text_RedRegular)
            )
            background = null
            setPadding(0, dp(8), 0, dp(8))
        }
        val nameInput = field(LocaleController.getString(R.string.VpnSubscriptionNameLabel)).apply {
            setText(sub.name)
        }
        val urlInput = field(LocaleController.getString(R.string.VpnSubscriptionUrlLabel)).apply {
            setText(sub.url)
            setSelection(text.length)
        }
        layout.addView(nameInput)
        layout.addView(urlInput)

        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.VpnEditSubscriptionTitle))
            .setView(layout)
            .setPositiveButton(LocaleController.getString(R.string.VpnFilterSave)) { _, _ ->
                val typedName = nameInput.text.toString().trim()
                val url = urlInput.text.toString().trim()
                if (url.isNotEmpty()) {
                    when (val target = SubscriptionImport.unwrap(url)) {
                        is SubscriptionImport.Result.Subscription ->
                            updateSubscription(context, sub, typedName.ifBlank { sub.name }, target.url)
                        is SubscriptionImport.Result.Rejected -> toast(target.message, Toast.LENGTH_LONG)
                        is SubscriptionImport.Result.NotSubscription ->
                            toast(LocaleController.getString(R.string.VpnEnterHttpsSubscriptionUrl), Toast.LENGTH_LONG)
                    }
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.VpnCancel), null)
            .show()
    }

    private fun updateSubscription(context: Context, original: VpnSubscription, name: String, url: String) {
        val current = subscriptionRepository.getById(original.id) ?: original
        val newName = name.trim().ifBlank { current.name.ifBlank { VpnSubscription.DEFAULT_NAME } }
        if (url == current.url) {
            subscriptionRepository.save(current.copy(name = newName))
            rebuildSubscriptionsList(context)
            return
        }
        // A new URL means the old servers no longer belong to it: drop them, stop the
        // tunnel if it ran one of them, and fetch the new list right away.
        val activeId = manager.getCurrentConfig()?.id
        if (activeId != null && activeId in current.configIds) {
            repository.setVpnRunning(false)
            manager.stopProxy()
            clearProxy()
        }
        current.configIds.forEach { repository.delete(it) }
        val pinnedId = repository.getPinnedId()
        if (pinnedId != null && pinnedId in current.configIds) repository.setPinnedId(null)
        manager.invalidateCachedConfig()
        val updated = current.copy(
            name = newName,
            url = url,
            lastUpdated = 0L,
            configIds = emptyList(),
            hasUsage = false,
            uploadBytes = 0L,
            downloadBytes = 0L,
            totalBytes = 0L,
            expireAt = 0L,
            updateIntervalHours = 0,
            webPageUrl = "",
            supportUrl = ""
        )
        subscriptionRepository.save(updated)
        reloadConfigs()
        rebuildSubscriptionsList(context)
        fetchSubscription(context, updated)
    }

    private fun showAddSubscriptionDialog(context: Context) {
        val dp = { v: Int -> AndroidUtilities.dp(v.toFloat()) }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        // Telegram's own field style so the dialog follows the app theme (day and night).
        fun field(hintText: String) = EditTextBoldCursor(context).apply {
            hint = hintText
            textSize = 16f
            setSingleLine(true)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4))
            setCursorWidth(1.5f)
            setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                Theme.getColor(Theme.key_text_RedRegular)
            )
            background = null
            setPadding(0, dp(8), 0, dp(8))
        }
        val nameInput = field(LocaleController.getString(R.string.VpnSubscriptionNameLabel))
        val urlInput = field(LocaleController.getString(R.string.VpnSubscriptionUrlLabel))
        layout.addView(nameInput)
        layout.addView(urlInput)

        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.VpnAddSubscriptionTitle))
            .setView(layout)
            .setPositiveButton(LocaleController.getString(R.string.VpnAdd)) { _, _ ->
                val typedName = nameInput.text.toString().trim()
                val url = urlInput.text.toString().trim()
                if (url.isNotEmpty()) {
                    when (val target = SubscriptionImport.unwrap(url)) {
                        is SubscriptionImport.Result.Subscription ->
                            addSubscription(context, typedName.ifBlank { target.name }, target.url)
                        is SubscriptionImport.Result.Rejected -> toast(target.message, Toast.LENGTH_LONG)
                        is SubscriptionImport.Result.NotSubscription ->
                            toast(LocaleController.getString(R.string.VpnEnterHttpsSubscriptionUrl), Toast.LENGTH_LONG)
                    }
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.VpnCancel), null)
            .show()
    }

    private fun fetchSubscription(context: Context, sub: VpnSubscription) {
        scope.launch {
            when (val result = SubscriptionUpdater.refresh(context, sub)) {
                is SubscriptionUpdater.Result.Failure ->
                    toast(LocaleController.formatString(R.string.VpnFailedToFetch, result.message).toString(), Toast.LENGTH_LONG)
                is SubscriptionUpdater.Result.Success -> {
                    // The updater already persisted everything and reloaded the core; the
                    // lastRefresh collector rebuilds the lists, this only reports the outcome.
                    val skippedNote = if (result.skipped.isEmpty()) "" else
                        LocaleController.formatString(R.string.VpnServersSkippedNote, result.skipped.size, ParseResult.describe(result.skipped)).toString()
                    if (!result.changed) {
                        toast(LocaleController.formatString(R.string.VpnServersUpToDate, skippedNote).toString())
                        return@launch
                    }
                    // Reload here too: the collector may not have run yet, and auto-select
                    // picks its starter from [configs].
                    reloadConfigs()
                    toast(LocaleController.formatString(R.string.VpnLoadedServers, result.fetched.size, skippedNote).toString(), Toast.LENGTH_LONG)
                    beginAutoSelect(context, result.fetched.map { it.id }.toSet())
                }
            }
        }
    }

    /**
     * Asks the core to measure every server over its real protocol; results arrive in [latency].
     *
     * Measuring is independent of the Auto-select switch — the numbers are shown either way,
     * they just stop steering the connection when the switch is off.
     */
    private fun measureLatency(context: Context) {
        if (!manager.isRunning()) {
            toast(LocaleController.getString(R.string.VpnConnectFirst))
            return
        }
        toast(LocaleController.getString(R.string.VpnMeasuringServers))
        manager.measureLatencyAsync()
    }

    /**
     * After a subscription refresh: get a tunnel up, then measure.
     *
     * Connecting deliberately does not wait for measurements — the first server that comes up
     * carries traffic straight away, and [applyAutoSelect] moves to the fastest one once real
     * numbers arrive. Waiting for the whole list first is what used to leave the user sitting
     * on a spinner for twenty seconds.
     */
    private fun beginAutoSelect(context: Context, fetchedIds: Set<String>) {
        if (manager.isRunning()) {
            toast(LocaleController.getString(R.string.VpnMeasuringServers))
            manager.measureLatencyAsync()
            return
        }
        if (!autoSelectEnabled) return

        val starter = repository.getActive()?.takeIf { it.id in fetchedIds }
            ?: configs.firstOrNull { it.id in fetchedIds }
            ?: return
        repository.setActive(starter.id)
        repository.setVpnRunning(true)
        pendingMeasureAfterConnect = true
        toast(LocaleController.getString(R.string.VpnConnectingThenMeasuring))
        manager.selectServer(starter)
    }

    /**
     * Pins a server added by pasting its link, as if its pin button had been tapped.
     *
     * Auto-select holds this one instead of chasing the fastest (see [applyAutoSelect]).
     * With the switch off there is nothing to hold back, so no pin is recorded.
     */
    private fun pinManualChoice(id: String) {
        if (autoSelectEnabled) repository.setPinnedId(id)
    }

    /**
     * Auto-select, applied to every batch of measurements.
     *
     * A pinned server (the pin button on its card) keeps the tunnel as long as it answers.
     * When it stops answering, the fastest server stands in and the pin stays: the tunnel
     * goes back once the pinned one answers again. Without a pin the fastest server that
     * actually produced a measurement takes over. Servers with no result are never candidates: the
     * core reports 0 for "no result", and treating that as a duration would hand the tunnel
     * to the one server that could not be reached at all.
     */
    private fun applyAutoSelect(context: Context) {
        if (!autoSelectEnabled || !manager.isRunning()) return

        val pinnedId = repository.getPinnedId()
        val pinned = pinnedId?.let { id -> configs.firstOrNull { it.id == id } }
        if (pinnedId != null && pinned == null) repository.setPinnedId(null)
        if (pinned != null && !SingBoxLatency.isFailed(latency[pinned.id])) {
            // Back to the pinned server once it answers again after a fallback.
            if (manager.getCurrentConfig()?.id != pinned.id) switchTo(pinned)
            return
        }
        // No pin, or the pinned server is down: the pin stays, the fastest one stands in.

        val fastest = configs
            .filter { SingBoxLatency.isMeasured(latency[it.id]) }
            .minByOrNull { latency[it.id] ?: Int.MAX_VALUE } ?: return
        if (manager.getCurrentConfig()?.id == fastest.id) return
        switchTo(fastest)
    }

    private fun switchTo(config: VpnConfig) {
        repository.setActive(config.id)
        repository.setVpnRunning(true)
        manager.selectServer(config)
        val ms = latency[config.id]?.takeIf { SingBoxLatency.isMeasured(it) }
        toast(LocaleController.formatString(R.string.VpnSwitchedTo, config.displayName, ms?.let { " (${it}ms)" } ?: "").toString())
    }

    private fun rebuildSubscriptionsList(context: Context) {
        val container = subscriptionsContainer ?: return
        val dp = { v: Int -> AndroidUtilities.dp(v.toFloat()) }
        container.removeAllViews()

        // The bundled default subscription is always present and listed first.
        val subs = subscriptionRepository.getAll().sortedByDescending {
            it.id == VpnSubscriptionRepository.DEFAULT_SUBSCRIPTION_ID
        }
        if (subs.isEmpty()) {
            val empty = TextView(context).apply {
                text = LocaleController.getString(R.string.VpnNoSubscriptions)
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                textSize = 13f
                setPadding(dp(4), 0, 0, dp(8))
            }
            container.addView(empty)
            return
        }

        for (sub in subs) {
            val isDefault = sub.id == VpnSubscriptionRepository.DEFAULT_SUBSCRIPTION_ID
            val enabled = sub.enabled
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundRect(dp(12), Theme.getColor(Theme.key_windowBackgroundGray))
                setPadding(dp(14), dp(10), dp(10), dp(10))
                layoutParams = marginParams(bottom = dp(8))
                alpha = if (enabled) 1f else 0.6f
            }

            val textBlock = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val nameView = TextView(context).apply {
                text = if (isDefault)
                    sub.name + "  ·  " + LocaleController.getString(R.string.VpnDefaultSubscription)
                else sub.name
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            }
            textBlock.addView(nameView)
            val urlView = TextView(context).apply {
                text = sub.url.take(40) + if (sub.url.length > 40) "…" else ""
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                textSize = 11f
            }
            textBlock.addView(urlView)
            if (!enabled) {
                // Default subscription switched off by the user: listed, but no servers in use.
                textBlock.addView(TextView(context).apply {
                    text = LocaleController.getString(R.string.VpnSubscriptionDisabled)
                    setTextColor(COLOR_RED)
                    textSize = 11f
                })
            } else {
                if (sub.lastUpdated > 0L) {
                    val dateView = TextView(context).apply {
                        val ago = (System.currentTimeMillis() - sub.lastUpdated) / 60000
                        text = LocaleController.formatString(R.string.VpnSubscriptionServersUpdated, sub.configIds.size, ago).toString()
                        setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                        textSize = 11f
                    }
                    textBlock.addView(dateView)
                }
                sub.quotaText()?.let { quota ->
                    textBlock.addView(TextView(context).apply {
                        text = quota
                        setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                        textSize = 11f
                    })
                }
                // Panel-provided pages, https only (the parser drops anything else).
                for ((label, link) in listOf(LocaleController.getString(R.string.VpnAccountPage) to sub.webPageUrl, LocaleController.getString(R.string.VpnSupport) to sub.supportUrl)) {
                    if (!link.startsWith("https://", ignoreCase = true)) continue
                    textBlock.addView(TextView(context).apply {
                        text = label
                        setTextColor(COLOR_ACCENT)
                        textSize = 11f
                        setOnClickListener {
                            try {
                                context.startActivity(
                                    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link))
                                )
                            } catch (_: Exception) {
                                toast(LocaleController.getString(R.string.VpnNoAppCanOpenLink))
                            }
                        }
                    })
                }
            }
            row.addView(textBlock)

            if (enabled) {
                // Refresh button
                val refreshBtn = TextView(context).apply {
                    text = "↻"
                    textSize = 20f
                    setTextColor(COLOR_ACCENT)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    setOnClickListener { fetchSubscription(context, sub) }
                }
                row.addView(refreshBtn)

                // Ping & connect button
                val pingBtn = TextView(context).apply {
                    text = "⚡"
                    textSize = 18f
                    setTextColor(COLOR_GREEN)
                    setPadding(dp(4), dp(4), dp(8), dp(4))
                    setOnClickListener {
                        val subConfigs = sub.configIds.mapNotNull { id ->
                            repository.getAll().firstOrNull { it.id == id }
                        }
                        if (subConfigs.isEmpty()) {
                            toast(LocaleController.getString(R.string.VpnUpdateSubscriptionFirst))
                        } else {
                            measureLatency(context)
                        }
                    }
                }
                row.addView(pingBtn)
            }

            if (isDefault) {
                // The bundled default cannot be deleted or edited locally — its name/URL follow
                // the repository manifest — but it can be switched off and back on.
                val toggleBtn = TextView(context).apply {
                    text = LocaleController.getString(
                        if (enabled) R.string.VpnDisableSubscription else R.string.VpnEnableSubscription
                    )
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (enabled) COLOR_RED else COLOR_GREEN)
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    setOnClickListener { setDefaultSubscriptionEnabled(context, !enabled) }
                }
                row.addView(toggleBtn)
            } else {
                // Edit button (rename / change URL)
                val editBtn = TextView(context).apply {
                    text = "\u270E"
                    textSize = 13f
                    setTextColor(COLOR_ACCENT)
                    setPadding(dp(8), dp(4), dp(2), dp(4))
                    contentDescription = LocaleController.getString(R.string.VpnFilterEdit)
                    setOnClickListener { showEditSubscriptionDialog(context, sub) }
                }
                row.addView(editBtn)

                // Delete button
                val delBtn = TextView(context).apply {
                    text = "✕"
                    textSize = 14f
                    setTextColor(COLOR_RED)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    setOnClickListener {
                        sub.configIds.forEach { repository.delete(it) }
                        subscriptionRepository.delete(sub.id)
                        reloadConfigs()
                        rebuildSubscriptionsList(context)
                    }
                }
                row.addView(delBtn)
            }

            container.addView(row)
        }
    }

    /**
     * Turns the bundled default subscription off (servers dropped, no refresh, no use) or back
     * on (kept in the list and refreshed immediately). It can never be deleted.
     */
    private fun setDefaultSubscriptionEnabled(context: Context, enabled: Boolean) {
        val current = subscriptionRepository.getById(VpnSubscriptionRepository.DEFAULT_SUBSCRIPTION_ID) ?: return
        if (current.enabled == enabled) return
        if (!enabled) {
            val activeId = manager.getCurrentConfig()?.id
            if (activeId != null && activeId in current.configIds) {
                repository.setVpnRunning(false)
                manager.stopProxy()
                clearProxy()
            }
            current.configIds.forEach { repository.delete(it) }
            val pinnedId = repository.getPinnedId()
            if (pinnedId != null && pinnedId in current.configIds) repository.setPinnedId(null)
            manager.invalidateCachedConfig()
            subscriptionRepository.save(
                current.copy(
                    enabled = false,
                    lastUpdated = 0L,
                    configIds = emptyList(),
                    hasUsage = false,
                    uploadBytes = 0L,
                    downloadBytes = 0L,
                    totalBytes = 0L,
                    expireAt = 0L,
                    updateIntervalHours = 0,
                    webPageUrl = "",
                    supportUrl = ""
                )
            )
            reloadConfigs()
            rebuildSubscriptionsList(context)
        } else {
            val updated = current.copy(enabled = true)
            subscriptionRepository.save(updated)
            rebuildSubscriptionsList(context)
            fetchSubscription(context, updated)
        }
    }

    override fun onFragmentDestroy() {
        super.onFragmentDestroy()
        scope.cancel()
    }
}
