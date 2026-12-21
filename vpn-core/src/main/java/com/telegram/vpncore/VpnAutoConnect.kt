package com.telegram.vpncore

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Brings the tunnel up on launch without the user having to open the VPN screen first.
 *
 * Telegram's UI (including remote language packs such as Simplified Chinese) only works once
 * Telegram's servers are reachable, and in a blocked network that needs the VPN. Connecting
 * automatically as soon as the app is opened removes the chicken-and-egg step: the app
 * connects with the saved server (or pulls the bundled default subscription on a fresh
 * install), Telegram goes through the local SOCKS proxy and the language pack can download.
 *
 * The user can still stop it: pressing Disconnect in the VPN screen sets the opt-out flag and
 * later launches leave the tunnel alone until a manual connect clears it again.
 */
object VpnAutoConnect {

    private const val TAG = "VpnAutoConnect"
    private const val PREFS = "vpn_settings"
    private const val KEY_DISABLED = "auto_connect_disabled_by_user"
    private const val FETCH_ATTEMPTS = 3
    private const val FETCH_RETRY_DELAY_MS = 2500L

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mutex = Mutex()
    private val inFlight = AtomicBoolean(false)

    fun isDisabledByUser(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_DISABLED, false)

    /** Called when the user presses Disconnect: later launches must not reconnect by themselves. */
    fun setDisabledByUser(context: Context, disabled: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DISABLED, disabled)
            .apply()
    }

    /**
     * Fire-and-forget auto-connect. Safe to call from the UI thread and repeatedly: it returns
     * immediately, a second call while one is already running is a no-op, and an already
     * connected/connecting tunnel is left alone.
     */
    fun connectOnLaunch(context: Context) {
        val app = context.applicationContext
        if (isDisabledByUser(app)) return
        val manager = VpnProxyManager.getInstance(app)
        if (manager.isRunning() || manager.isConnecting()) return
        if (!inFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                mutex.withLock { connectLocked(app) }
            } catch (e: Exception) {
                Log.w(TAG, "Auto-connect failed: ${e.message}")
            } finally {
                inFlight.set(false)
            }
        }
    }

    /**
     * Auto-connect requested by an explicit user action (e.g. tapping the Chinese language
     * entry): clears a previous Disconnect opt-out and tries again even if a previous attempt
     * is still winding down.
     */
    fun connectNow(context: Context) {
        val app = context.applicationContext
        if (isDisabledByUser(app)) setDisabledByUser(app, false)
        val manager = VpnProxyManager.getInstance(app)
        if (manager.isRunning() || manager.isConnecting()) return
        scope.launch {
            try {
                mutex.withLock { connectLocked(app) }
            } catch (e: Exception) {
                Log.w(TAG, "Manual auto-connect failed: ${e.message}")
            }
        }
    }

    private suspend fun connectLocked(app: Context) {
        val manager = VpnProxyManager.getInstance(app)
        if (manager.isRunning() || manager.isConnecting()) return

        val configRepo = VpnConfigRepository(app)
        val filter = VpnFilterRepository(app)
        var configs = filter.filter(configRepo.getAll())

        if (configs.isEmpty()) {
            val sub = pickSubscription(app)
            if (sub == null) {
                Log.i(TAG, "Auto-connect skipped: no enabled subscription")
                return
            }
            // Keep the default subscription's manifest in sync in the background; the fetch
            // below uses the stored URL so a slow GitHub mirror cannot delay the first connect.
            if (sub.id == VpnSubscriptionRepository.DEFAULT_SUBSCRIPTION_ID) {
                scope.launch { runCatching { DefaultSubscriptionManifest.sync(app) } }
            }
            for (attempt in 0 until FETCH_ATTEMPTS) {
                when (val result = SubscriptionUpdater.refresh(app, sub, syncManifest = false)) {
                    is SubscriptionUpdater.Result.Success -> break
                    is SubscriptionUpdater.Result.Failure -> {
                        Log.w(TAG, "Subscription fetch attempt ${attempt + 1} failed: ${result.message}")
                        if (attempt < FETCH_ATTEMPTS - 1) delay(FETCH_RETRY_DELAY_MS)
                    }
                }
            }
            configs = filter.filter(configRepo.getAll())
            if (configs.isEmpty()) {
                Log.w(TAG, "Auto-connect skipped: no usable server could be loaded")
                return
            }
        }

        // Same preference order the VPN screen uses: pinned -> last active -> first available.
        val pinnedId = configRepo.getPinnedId()
        val activeId = configRepo.getActive()?.id
        val starter = configs.firstOrNull { it.id == pinnedId }
            ?: configs.firstOrNull { it.id == activeId }
            ?: configs.first()

        configRepo.setActive(starter.id)
        configRepo.setVpnRunning(true)
        manager.selectServer(starter)
        Log.i(TAG, "Auto-connecting with \"${starter.displayName}\"")
    }

    private fun pickSubscription(app: Context): VpnSubscription? {
        val repo = VpnSubscriptionRepository(app)
        return repo.getById(VpnSubscriptionRepository.DEFAULT_SUBSCRIPTION_ID)?.takeIf { it.enabled }
            ?: repo.getAll().firstOrNull { it.enabled }
    }
}
