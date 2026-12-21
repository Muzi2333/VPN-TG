package com.telegram.vpncore

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores VPN subscriptions in EncryptedSharedPreferences — the subscription URL
 * commonly embeds a per-user panel token, so it's treated like the config secrets.
 *
 * The bundled default subscription is special: it always exists, cannot be deleted, and can
 * be switched off (enabled = false) so it is neither refreshed nor shown as a usable source.
 * Its name/URL are kept fresh from the fork's public manifest (see [DefaultSubscriptionManifest]),
 * with the values compiled into the APK as the last-resort fallback.
 */
class VpnSubscriptionRepository(context: Context) {

    // Held past construction (lazy prefs + migration) — keep the application context, not
    // whatever (possibly Activity) context the caller handed us.
    private val context: Context = context.applicationContext

    companion object {
        private const val PREFS_FILE = "vpn_subscriptions"
        private const val KEY_SUBS = "subscriptions"
        private const val KEY_DEFAULT_NAME_CACHE = "default_subscription_name_cache"
        private const val KEY_DEFAULT_URL_CACHE = "default_subscription_url_cache"
        private const val KEY_DEFAULT_SYNCED_AT = "default_subscription_synced_at"

        /** Always present in the list; cannot be deleted, only disabled (enabled = false). */
        const val DEFAULT_SUBSCRIPTION_ID = "default-peiqian-jichang"
        /** Compiled-in fallback, used until a manifest has been fetched and whenever it fails. */
        const val DEFAULT_SUBSCRIPTION_NAME = "赔钱机场"
        const val DEFAULT_SUBSCRIPTION_URL = "https://dasho.pqjc.site/api/v1/pq/cdc9b46f88518bb07d25b2847db94d80"
        /** Compiled-in fallback for a fresh install; the GitHub manifest overwrites it on sync. */
        val DEFAULT_SUBSCRIPTION_WHITELIST: List<String> = emptyList()
        val DEFAULT_SUBSCRIPTION_BLACKLIST: List<String> = listOf("三网推荐", "避免晚高峰", "AWS", "高速专线")

        private val lock = Any()
    }

    private val prefs by lazy {
        val legacyJson = takeLegacyPlainJsonIfAny()
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val encrypted = EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        if (legacyJson != null) {
            encrypted.edit().putString(KEY_SUBS, legacyJson).apply()
        }
        encrypted
    }

    init {
        ensureDefaultSubscription()
    }

    private fun loadArrayLocked(): JSONArray {
        val raw = prefs.getString(KEY_SUBS, "[]") ?: "[]"
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun saveArrayLocked(arr: JSONArray) {
        prefs.edit().putString(KEY_SUBS, arr.toString()).apply()
    }

    private fun cachedDefaultName(): String =
        prefs.getString(KEY_DEFAULT_NAME_CACHE, null)?.trim()?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_SUBSCRIPTION_NAME

    private fun cachedDefaultUrl(): String =
        prefs.getString(KEY_DEFAULT_URL_CACHE, null)?.trim()
            ?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: DEFAULT_SUBSCRIPTION_URL

    /**
     * Makes sure the default subscription is in the list. A fresh install gets the built-in
     * values; an existing install that deleted the old seeded entry gets it back, and the
     * last manifest values (or the built-in fallback if none was fetched yet) are used.
     * Existing entries — including a user's disabled state — are never overwritten here.
     */
    private fun ensureDefaultSubscription() {
        synchronized(lock) {
            val arr = loadArrayLocked()
            var found = false
            var changed = false
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("id") == DEFAULT_SUBSCRIPTION_ID) {
                    found = true
                    if (o.optString("name").trim().isEmpty()) {
                        o.put("name", cachedDefaultName())
                        changed = true
                    }
                    if (o.optString("url").trim().isEmpty()) {
                        o.put("url", cachedDefaultUrl())
                        changed = true
                    }
                    // Subscriptions saved by older versions had no keyword lists at all.
                    // Seed them once so the built-in fallback works before the first
                    // successful manifest sync (and when GitHub is unreachable).
                    if (!o.has("whitelist")) {
                        o.put("whitelist", JSONArray(DEFAULT_SUBSCRIPTION_WHITELIST))
                        changed = true
                    }
                    if (!o.has("blacklist")) {
                        o.put("blacklist", JSONArray(DEFAULT_SUBSCRIPTION_BLACKLIST))
                        changed = true
                    }
                    break
                }
            }
            if (!found) {
                arr.put(serialize(VpnSubscription(
                    id = DEFAULT_SUBSCRIPTION_ID,
                    name = cachedDefaultName(),
                    url = cachedDefaultUrl(),
                    whitelist = DEFAULT_SUBSCRIPTION_WHITELIST,
                    blacklist = DEFAULT_SUBSCRIPTION_BLACKLIST
                )))
                changed = true
            }
            if (changed) saveArrayLocked(arr)
        }
    }

    /**
     * Applies the name/url/whitelist/blacklist fetched from the repository's public manifest to
     * the default subscription. Lists are null when the manifest did not carry that field, in
     * which case the stored list is kept; when present they replace the local copy (GitHub is
     * the source of truth for the default subscription). Returns true when the stored default
     * entry changed.
     *
     * A changed URL invalidates every server previously fetched from the old URL: those
     * configs are dropped and the entry is marked stale (lastUpdated = 0) so the next
     * refresh refetches it. A name-only change keeps the servers and their stats.
     */
    fun applyRemoteDefault(
        name: String,
        url: String,
        whitelist: List<String>? = null,
        blacklist: List<String>? = null
    ): Boolean {
        val newName = name.trim()
        val newUrl = url.trim()
        if (newName.isEmpty() || !newUrl.startsWith("https://", ignoreCase = true)) return false
        synchronized(lock) {
            ensureDefaultSubscription()
            val arr = loadArrayLocked()
            var index = -1
            for (i in 0 until arr.length()) {
                if (arr.optJSONObject(i)?.optString("id") == DEFAULT_SUBSCRIPTION_ID) {
                    index = i
                    break
                }
            }
            if (index < 0) return false
            val old = deserialize(arr.getJSONObject(index))
            val urlChanged = old.url != newUrl
            val nameChanged = old.name != newName
            val newWhite = VpnFilterRepository.normalize(whitelist ?: old.whitelist)
            val newBlack = VpnFilterRepository.normalize(blacklist ?: old.blacklist)
            val listsChanged = newWhite != old.whitelist || newBlack != old.blacklist
            prefs.edit()
                .putString(KEY_DEFAULT_NAME_CACHE, newName)
                .putString(KEY_DEFAULT_URL_CACHE, newUrl)
                .putLong(KEY_DEFAULT_SYNCED_AT, System.currentTimeMillis())
                .apply()
            if (!urlChanged && !nameChanged && !listsChanged) return false

            if (urlChanged) {
                val configRepo = VpnConfigRepository(context)
                val activeBefore = configRepo.getActive()?.id
                val pinnedBefore = configRepo.getPinnedId()
                old.configIds.forEach { configRepo.delete(it) }
                if (activeBefore != null && activeBefore in old.configIds) {
                    configRepo.clearActive()
                    configRepo.setVpnRunning(false)
                }
                if (pinnedBefore != null && pinnedBefore in old.configIds) {
                    configRepo.setPinnedId(null)
                }
            }
            val updated = if (urlChanged) {
                old.copy(
                    name = newName,
                    url = newUrl,
                    lastUpdated = 0L,
                    configIds = emptyList(),
                    hasUsage = false,
                    uploadBytes = 0L,
                    downloadBytes = 0L,
                    totalBytes = 0L,
                    expireAt = 0L,
                    updateIntervalHours = 0,
                    webPageUrl = "",
                    supportUrl = "",
                    whitelist = newWhite,
                    blacklist = newBlack
                )
            } else {
                old.copy(name = newName, whitelist = newWhite, blacklist = newBlack)
            }
            arr.put(index, serialize(updated))
            saveArrayLocked(arr)
            return true
        }
    }

    /**
     * Before this repo switched to EncryptedSharedPreferences, subscriptions were stored in a
     * plain SharedPreferences file with the same name — same underlying XML file, since
     * EncryptedSharedPreferences.create() just wraps getSharedPreferences(PREFS_FILE, ...) too.
     * If we opened that file with EncryptedSharedPreferences straight away, it would try to
     * decrypt the old plaintext JSON and fail. So: read the raw plaintext value first via a
     * plain SharedPreferences handle (still works, the file is plain XML at this point), then
     * clear the file so EncryptedSharedPreferences.create() starts from an empty/consistent
     * state and the plaintext copy doesn't linger on disk. Returns null if there's nothing to
     * migrate (fresh install, or migration already ran).
     */
    private fun takeLegacyPlainJsonIfAny(): String? {
        val plain = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val legacyJson = plain.getString(KEY_SUBS, null)
        if (legacyJson.isNullOrBlank() || legacyJson == "[]") return null
        // Clear synchronously (commit, not apply) — EncryptedSharedPreferences.create() below
        // must see an empty file, not a pending-write race with the plaintext value still there.
        plain.edit().clear().commit()
        return legacyJson
    }

    fun getAll(): List<VpnSubscription> {
        val arr = loadArrayLocked()
        return try {
            (0 until arr.length()).map { deserialize(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(sub: VpnSubscription) {
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { it.id == sub.id }
        if (idx >= 0) list[idx] = sub else list.add(sub)
        persist(list)
    }

    /** The bundled default subscription cannot be deleted; use [save] with enabled = false. */
    fun delete(id: String) {
        if (id == DEFAULT_SUBSCRIPTION_ID) return
        persist(getAll().filter { it.id != id })
    }

    fun getById(id: String): VpnSubscription? = getAll().firstOrNull { it.id == id }

    private fun persist(list: List<VpnSubscription>) {
        val arr = JSONArray()
        list.forEach { arr.put(serialize(it)) }
        prefs.edit().putString(KEY_SUBS, arr.toString()).apply()
    }

    private fun serialize(s: VpnSubscription): JSONObject = JSONObject().apply {
        put("id", s.id)
        put("name", s.name)
        put("url", s.url)
        put("enabled", s.enabled)
        put("lastUpdated", s.lastUpdated)
        put("configIds", JSONArray(s.configIds))
        put("hasUsage", s.hasUsage)
        put("uploadBytes", s.uploadBytes)
        put("downloadBytes", s.downloadBytes)
        put("totalBytes", s.totalBytes)
        put("expireAt", s.expireAt)
        put("updateIntervalHours", s.updateIntervalHours)
        put("webPageUrl", s.webPageUrl)
        put("supportUrl", s.supportUrl)
        put("whitelist", JSONArray(s.whitelist))
        put("blacklist", JSONArray(s.blacklist))
    }

    private fun deserialize(j: JSONObject): VpnSubscription {
        val idsArr = j.optJSONArray("configIds") ?: JSONArray()
        val ids = (0 until idsArr.length()).map { idsArr.getString(it) }
        return VpnSubscription(
            id = j.optString("id", java.util.UUID.randomUUID().toString()),
            name = j.optString("name", ""),
            url = j.optString("url", ""),
            enabled = j.optBoolean("enabled", true),
            lastUpdated = j.optLong("lastUpdated", 0L),
            configIds = ids,
            hasUsage = j.optBoolean("hasUsage", false),
            uploadBytes = j.optLong("uploadBytes", 0L),
            downloadBytes = j.optLong("downloadBytes", 0L),
            totalBytes = j.optLong("totalBytes", 0L),
            expireAt = j.optLong("expireAt", 0L),
            updateIntervalHours = j.optInt("updateIntervalHours", 0),
            webPageUrl = j.optString("webPageUrl", ""),
            supportUrl = j.optString("supportUrl", ""),
            whitelist = keywordList(j, "whitelist"),
            blacklist = keywordList(j, "blacklist")
        )
    }

    private fun keywordList(j: JSONObject, key: String): List<String> {
        val arr = j.optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optString(i).trim().takeIf { it.isNotEmpty() }
        }
    }
}
