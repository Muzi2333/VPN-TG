package com.telegram.vpncore

import android.content.Context
import java.util.Locale

/**
 * Keyword whitelist / blacklist applied to the server list on the VPN screen.
 *
 * Lists belong to each subscription: every subscription carries its own [VpnSubscription.whitelist]
 * and [VpnSubscription.blacklist], so filtering one subscription's servers never affects another's.
 * A server is matched against the lists of the subscription it came from; servers added by hand
 * (not linked to any subscription) are never hidden.
 *
 * Nothing is deleted from storage: a server matching the blacklist (or missing from a
 * non-empty whitelist) is only hidden, so editing or clearing the keywords brings it back.
 */
class VpnFilterRepository(context: Context) {

    private val appContext = context.applicationContext
    private val subscriptionRepository by lazy { VpnSubscriptionRepository(appContext) }

    companion object {
        /** Splits comma/semicolon/newline separated input into trimmed, de-duplicated keywords. */
        fun splitKeywords(raw: String): List<String> = normalize(
            raw.split(',', '，', '\n', '\r', ';', '；', '、')
        )

        /** Trims, drops blanks and removes case-insensitive duplicates (first one wins). */
        fun normalize(keywords: List<String>): List<String> = keywords
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }

        /**
         * True when the server name passes the subscription's filter: the whitelist is
         * applied first (empty = no restriction) and the blacklist removes matches after that.
         */
        fun passes(name: String, whitelist: List<String>, blacklist: List<String>): Boolean {
            if (whitelist.isNotEmpty() && whitelist.none { name.contains(it, ignoreCase = true) }) {
                return false
            }
            return blacklist.none { name.contains(it, ignoreCase = true) }
        }
    }

    /**
     * Keeps the servers allowed by the keywords of the subscription each server belongs to.
     * Matching is case-insensitive against [VpnConfig.displayName].
     */
    fun filter(configs: List<VpnConfig>): List<VpnConfig> {
        if (configs.isEmpty()) return configs
        val subs = subscriptionRepository.getAll()
        if (subs.isEmpty()) return configs
        val owner = HashMap<String, VpnSubscription>()
        for (sub in subs) {
            for (id in sub.configIds) owner[id] = sub
        }
        return configs.filter { config ->
            val sub = owner[config.id] ?: return@filter true
            passes(config.displayName, sub.whitelist, sub.blacklist)
        }
    }
}
