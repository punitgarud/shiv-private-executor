package com.shiv.executor

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object HotWalletManager {
    private const val DEFAULT_RPC_URL = "https://api.mainnet-beta.solana.com"
    private const val PREFS_NAME = "shiv_wallet_prefs"
    private const val KEY_PUBKEY = "saved_pubkey"
    private const val KEY_AUTH_TOKEN = "mwa_auth_token"
    private const val KEY_AUTHORIZED = "mwa_authorized"

    @Volatile private var isInitialized: Boolean = false
    @Volatile private var isAuthorizedSession: Boolean = false
    @Volatile private var activePublicKey: String = ""
    @Volatile private var authToken: String? = null
    @Volatile private var liveBalance: Double = 0.0
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        activePublicKey = prefs.getString(KEY_PUBKEY, "")?.trim().orEmpty()
        authToken = prefs.getString(KEY_AUTH_TOKEN, null)
        isAuthorizedSession = prefs.getBoolean(KEY_AUTHORIZED, false) && activePublicKey.isNotBlank()
        isInitialized = true

        if (activePublicKey.isNotBlank()) {
            StatusManager.appendLog(
                "HotWalletManager initialized: ${activePublicKey.take(6)}... (authorized=$isAuthorizedSession)"
            )
        } else {
            StatusManager.appendLog("HotWalletManager initialized: no wallet authorized")
        }
    }

    fun getPublicKey(): String = activePublicKey
    fun getHotWalletPubkey(): String = activePublicKey
    fun getAuthToken(): String? = authToken
    fun isAuthorized(): Boolean = isInitialized && isAuthorizedSession && activePublicKey.isNotBlank()
    fun isReady(): Boolean = isAuthorized()

    fun bindMwaAuthorization(pubKey: String, token: String?) {
        val cleanKey = pubKey.trim()
        if (cleanKey.isEmpty()) return
        activePublicKey = cleanKey
        authToken = token?.takeIf { it.isNotBlank() }
        isAuthorizedSession = true
        if (::prefs.isInitialized) {
            prefs.edit()
                .putString(KEY_PUBKEY, cleanKey)
                .putString(KEY_AUTH_TOKEN, authToken)
                .putBoolean(KEY_AUTHORIZED, true)
                .apply()
        }
        StatusManager.appendLog("MWA Authorized: ${cleanKey.take(6)}...${cleanKey.takeLast(4)}")
    }

    fun clearAuthorization() {
        activePublicKey = ""
        authToken = null
        isAuthorizedSession = false
        liveBalance = 0.0
        if (::prefs.isInitialized) {
            prefs.edit()
                .remove(KEY_PUBKEY)
                .remove(KEY_AUTH_TOKEN)
                .putBoolean(KEY_AUTHORIZED, false)
                .apply()
        }
        StatusManager.setBalance(0.0)
        StatusManager.appendLog("Wallet authorization cleared")
    }

    fun importWallet(pubKey: String) {
        bindMwaAuthorization(pubKey, token = null)
    }

    suspend fun fetchOnChainBalance(rpcUrl: String = DEFAULT_RPC_URL): Double = withContext(Dispatchers.IO) {
        if (activePublicKey.isBlank()) {
            return@withContext 0.0
        }
        var conn: HttpURLConnection? = null
        try {
            val url = URL(rpcUrl)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 6000
                readTimeout = 6000
            }

            val payload = """
                {"jsonrpc":"2.0","id":1,"method":"getBalance","params":["$activePublicKey",{"commitment":"confirmed"}]}
            """.trimIndent()

            conn.outputStream.use { it.write(payload.toByteArray()) }
            val code = conn.responseCode
            if (code == 200) {
                val response = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(response)
                val err = json.optJSONObject("error")
                if (err != null) {
                    StatusManager.appendLog("RPC getBalance error: ${err.optString("message")}")
                    return@withContext StatusManager.getBalance()
                }
                val lamports = json.optJSONObject("result")?.optLong("value", 0L) ?: 0L
                liveBalance = lamports / 1_000_000_000.0
                StatusManager.setBalance(liveBalance)
                StatusManager.appendLog("RPC Balance synced: $liveBalance SOL")
                return@withContext liveBalance
            } else {
                StatusManager.appendLog("RPC HTTP $code for getBalance")
            }
        } catch (e: Exception) {
            StatusManager.appendLog("RPC balance fetch failed: ${e.localizedMessage ?: e.message}")
        } finally {
            conn?.disconnect()
        }
        return@withContext StatusManager.getBalance()
    }

    fun deposit(amount: Double): Boolean {
        liveBalance = StatusManager.getBalance() + amount
        StatusManager.setBalance(liveBalance)
        StatusManager.appendLog("DEPOSIT: +$amount SOL. Balance: $liveBalance SOL")
        return true
    }

    fun withdraw(amount: Double): Boolean {
        val current = StatusManager.getBalance()
        if (current < amount) return false
        liveBalance = current - amount
        StatusManager.setBalance(liveBalance)
        StatusManager.appendLog("WITHDRAW: -$amount SOL. Remaining: $liveBalance SOL")
        return true
    }
}
