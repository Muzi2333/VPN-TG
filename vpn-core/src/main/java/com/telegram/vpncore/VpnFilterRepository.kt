package com.telegram.vpncore

import android.content.Context
import org.json.JSONArray
import java.util.Locale

/**
 * Keyword whitelist / blacklist applied to the server list on the VPN screen.
 *
 * Nothing is deleted from storage: a server matching the blacklist (or missing from a
 * non-empty whitelist) is only hidden, so editing or clearing the keywords brings it back.
 * The blacklist starts with [DEFAULT_BLACKLIST]; the first read persists that list so the
 * user can edit or delete any entry (including all of them) without it being re-added.
 */
class VpnFilterRepository(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    companion object {
        const val PREFS_FILE = "vpn_filter"
        private const val KEY_WHITELIST = "whitelist"
        private const val KEY_BLACKLIST = "blacklist"
        private const val KEY_DEFAULTS_SEEDED = "defaults_seeded_v1"

        /** Out-of-the-box blacklist keywords; the user may edit or delete any of them. */
        val DEFAULT_BLACKLIST: List<String> = listOf("三网推荐", "避免晚高峰", "AWS", "高速专线")

        /** Splits comma/semicolon/newline separated input into trimmed, de-duplicated keywords. */
        fun splitKeywords(raw: String): List<String> = normalize(
            raw.split(',', '，', '\n', '\r', ';', '；', '、')
        )

        /** Trims, drops blanks and removes case-insensitive duplicates (first one wins). */
        fun normalize(keywords: List<String>): List<String> = keywords
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    init {
        ensureDefaultsSeeded()
    }

    @Synchronized
    private fun ensureDefaultsSeeded() {
        if (prefs.contains(KEY_DEFAULTS_SEEDED)) return
        prefs.edit()
            .putString(KEY_WHITELIST, encode(emptyList()))
            .putString(KEY_BLACKLIST, encode(DEFAULT_BLACKLIST))
            .putBoolean(KEY_DEFAULTS_SEEDED, true)
            .apply()
    }

    fun getWhitelist(): List<String> = read(KEY_WHITELIST)

    fun getBlacklist(): List<String> = read(KEY_BLACKLIST)

    fun setWhitelist(keywords: List<String>) {
        prefs.edit().putString(KEY_WHITELIST, encode(normalize(keywords))).apply()
    }

    fun setBlacklist(keywords: List<String>) {
        prefs.edit().putString(KEY_BLACKLIST, encode(normalize(keywords))).apply()
    }

    /**
     * Keeps the servers allowed by the keywords. A non-empty whitelist requires a match;
     * a blacklist match always hides the server; matching is case-insensitive against
     * [VpnConfig.displayName].
     */
    fun filter(configs: List<VpnConfig>): List<VpnConfig> {
        val whitelist = getWhitelist()
        val blacklist = getBlacklist()
        if (whitelist.isEmpty() && blacklist.isEmpty()) return configs
        return configs.filter { config ->
            val name = config.displayName
            (whitelist.isEmpty() || whitelist.any { name.contains(it, ignoreCase = true) }) &&
                blacklist.none { name.contains(it, ignoreCase = true) }
        }
    }

    private fun read(key: String): List<String> {
        val raw = prefs.getString(key, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optString(i).trim().takeIf { it.isNotEmpty() }
            }
        } catch (e: Exception) {
            splitKeywords(raw)
        }
    }

    private fun encode(keywords: List<String>): String {
        val arr = JSONArray()
        keywords.forEach { arr.put(it) }
        return arr.toString()
    }
}
