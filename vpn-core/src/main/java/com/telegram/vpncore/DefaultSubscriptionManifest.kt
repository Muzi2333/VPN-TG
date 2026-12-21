package com.telegram.vpncore

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Keeps the bundled default subscription's name and URL in sync with the fork's public
 * manifest in the GitHub repository (`vpn-default-subscription.json` on the main branch).
 *
 * The APK always retains the built-in fallback ([VpnSubscriptionRepository.DEFAULT_SUBSCRIPTION_NAME]
 * / [VpnSubscriptionRepository.DEFAULT_SUBSCRIPTION_URL]) and the last successfully fetched
 * values are cached locally; the manifest is only applied when a valid copy could be
 * downloaded, so a blocked or flaky GitHub connection never leaves the app without a default
 * subscription.
 */
object DefaultSubscriptionManifest {

    private const val TAG = "DefaultSubManifest"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 8_000
    private const val MAX_BYTES = 16 * 1024

    // Mirrors of vpn-default-subscription.json at the repository root. Kept in sync with the
    // repo path/owner; extra mirrors help when raw.githubusercontent.com is unreachable.
    private const val RAW_URL =
        "https://raw.githubusercontent.com/Muzi2333/VPN-TG/main/vpn-default-subscription.json"
    private const val JSDELIVR_URL =
        "https://cdn.jsdelivr.net/gh/Muzi2333/VPN-TG@main/vpn-default-subscription.json"
    private const val FASTLY_URL =
        "https://fastly.jsdelivr.net/gh/Muzi2333/VPN-TG@main/vpn-default-subscription.json"

    private val MANIFEST_URLS = listOf(RAW_URL, JSDELIVR_URL, FASTLY_URL)

    private data class Manifest(
        val name: String,
        val url: String,
        val whitelist: List<String>?,
        val blacklist: List<String>?
    )

    /**
     * Downloads the latest manifest (best effort, blocking — call from a background thread)
     * and applies it to the default subscription. Returns true when the stored default changed.
     * Never throws.
     */
    fun sync(context: Context): Boolean {
        val appContext = context.applicationContext
        val manifest = fetch() ?: return false
        return try {
            VpnSubscriptionRepository(appContext).applyRemoteDefault(
                manifest.name, manifest.url, manifest.whitelist, manifest.blacklist
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not apply default subscription manifest: ${e.javaClass.simpleName}")
            false
        }
    }

    /** Returns the parsed manifest from the first reachable valid mirror, or null. Never logs the URL. */
    private fun fetch(): Manifest? {
        for (url in MANIFEST_URLS) {
            try {
                val text = download(url) ?: continue
                val json = JSONObject(text)
                val name = json.optString("name", "").trim()
                val subUrl = json.optString("url", "").trim()
                if (name.isNotEmpty() && subUrl.length <= 2048 &&
                    subUrl.startsWith("https://", ignoreCase = true)
                ) {
                    return Manifest(
                        name = name,
                        url = subUrl,
                        whitelist = keywordArray(json, "whitelist"),
                        blacklist = keywordArray(json, "blacklist")
                    )
                }
                Log.w(TAG, "Ignoring invalid default subscription manifest from $url")
            } catch (e: Exception) {
                Log.w(TAG, "Default subscription manifest unreachable at $url: ${e.javaClass.simpleName}")
            }
        }
        return null
    }

    /** Null when the manifest has no such field (keep the stored list); normalized when present. */
    private fun keywordArray(json: JSONObject, key: String): List<String>? {
        val arr = json.optJSONArray(key) ?: return null
        val list = (0 until arr.length()).map { arr.optString(it) }
        return VpnFilterRepository.normalize(list)
    }

    private fun download(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", "VPN-TG-Android")
        try {
            if (conn.responseCode != 200) return null
            val buf = StringBuilder()
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val chunk = CharArray(4096)
                while (true) {
                    val n = reader.read(chunk)
                    if (n < 0) break
                    buf.append(chunk, 0, n)
                    if (buf.length > MAX_BYTES) return null
                }
            }
            return buf.toString()
        } finally {
            conn.disconnect()
        }
    }
}
