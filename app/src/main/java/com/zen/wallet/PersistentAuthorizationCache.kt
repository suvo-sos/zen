package com.zen.wallet

import android.content.Context
import android.util.Base64
import com.solanamobile.seekerconnect.AuthorizationCache
import com.solanamobile.seekerconnect.SeekerAccount
import com.solanamobile.seekerconnect.SeekerWalletCapabilities
import com.solanamobile.seekerconnect.StoredAuthorization
import org.json.JSONArray
import org.json.JSONObject

/**
 * The wallet authorization cache, in the same storage and format as
 * the SDK's SharedPreferencesAuthorizationCache, but written with
 * synchronous commits.
 *
 * The SDK cache writes with SharedPreferences.apply(), which flushes
 * to disk asynchronously. Closing or killing the app right after
 * connecting could lose the token before the flush, so the next
 * launch started disconnected. commit() writes before returning, so
 * a granted authorization survives the app being closed at any time
 * after Connect finishes.
 */
class PersistentAuthorizationCache(context: Context) : AuthorizationCache {

    private val preferences = context.applicationContext.getSharedPreferences(
        "SeekerConnectAuthorizationCache",
        Context.MODE_PRIVATE,
    )

    override suspend fun get(): StoredAuthorization? {
        val json = preferences.getString(KEY, null) ?: return null
        return try {
            JSONObject(json).takeIf { it.getInt("version") == VERSION }
                ?.toStoredAuthorization()
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun set(authorization: StoredAuthorization) {
        preferences.edit()
            .putString(KEY, authorization.toJson().toString())
            .commit()
    }

    override suspend fun clear() {
        preferences.edit().remove(KEY).commit()
    }

    /** True when a token record exists on disk, readable or not. */
    fun hasRawStoredAuthorization(): Boolean = preferences.contains(KEY)

    private fun StoredAuthorization.toJson(): JSONObject = JSONObject()
        .put("version", VERSION)
        .put(
            "accounts",
            JSONArray(
                accounts.map {
                    JSONObject()
                        .put("address", it.address)
                        .put("publicKey", Base64.encodeToString(it.publicKey, Base64.NO_WRAP))
                        .putOpt("label", it.label)
                },
            ),
        )
        .put("authToken", authToken)
        .putOpt("walletUriBase", walletUriBase)
        .put("chain", chain)
        .put(
            "capabilities",
            JSONObject()
                .putOpt("maxMessagesPerRequest", capabilities.maxMessagesPerRequest)
                .putOpt("maxTransactionsPerRequest", capabilities.maxTransactionsPerRequest)
                .put("supportedTransactionVersions", JSONArray(capabilities.supportedTransactionVersions))
                .put("features", JSONArray(capabilities.features))
                .put("supportsSignAndSendTransactions", capabilities.supportsSignAndSendTransactions),
        )

    private fun JSONObject.toStoredAuthorization(): StoredAuthorization {
        val caps = getJSONObject("capabilities")
        return StoredAuthorization(
            accounts = List(getJSONArray("accounts").length()) { index ->
                val account = getJSONArray("accounts").getJSONObject(index)
                SeekerAccount(
                    account.getString("address"),
                    Base64.decode(account.getString("publicKey"), Base64.NO_WRAP),
                    account.optStringOrNull("label"),
                )
            },
            authToken = getString("authToken"),
            walletUriBase = optStringOrNull("walletUriBase"),
            chain = getString("chain"),
            capabilities = SeekerWalletCapabilities(
                maxMessagesPerRequest = caps.optIntOrNull("maxMessagesPerRequest"),
                maxTransactionsPerRequest = caps.optIntOrNull("maxTransactionsPerRequest"),
                supportedTransactionVersions = List(caps.getJSONArray("supportedTransactionVersions").length()) { index ->
                    caps.getJSONArray("supportedTransactionVersions").get(index)
                },
                features = List(caps.getJSONArray("features").length()) { index ->
                    caps.getJSONArray("features").getString(index)
                },
                supportsSignAndSendTransactions = caps.getBoolean("supportsSignAndSendTransactions"),
            ),
        )
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (has(key) && !isNull(key)) getString(key) else null

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) getInt(key) else null

    private companion object {
        const val KEY = "authorization"
        const val VERSION = 1
    }
}
