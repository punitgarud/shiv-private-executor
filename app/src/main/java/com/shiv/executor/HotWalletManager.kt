package com.shiv.executor

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object HotWalletManager {
    private var isInitialized: Boolean = false
    private var activePublicKey: String = "Dy95ncLFPhJYeGSdSkVsADid7nchu7EYtDdMhnATxXsh"
    private var liveBalance: Double = 0.0
    private var lastLoggedBalance: Double? = null
    private lateinit var prefs: SharedPreferences
    private var mwaAuthToken: String? = null
    private var mwaAuthorized: Boolean = false

    fun init(context: Context) {
        prefs = context.getSharedPreferences("shiv_wallet_prefs", Context.MODE_PRIVATE)
        activePublicKey = prefs.getString("saved_pubkey", activePublicKey) ?: activePublicKey
        liveBalance = prefs.getFloat("cached_balance", 0f).toDouble()
        StatusManager.setBalance(liveBalance)
        isInitialized = true
        StatusManager.appendLog("HotWalletManager initialized: ${activePublicKey.take(6)}...${activePublicKey.takeLast(4)}")
    }

    fun getPublicKey(): String = activePublicKey
    fun getHotWalletPubkey(): String = activePublicKey
    fun isReady(): Boolean = isInitialized

    fun importWallet(pubKey: String) {
        activePublicKey = pubKey
        lastLoggedBalance = null
        if (::prefs.isInitialized) {
            prefs.edit().putString("saved_pubkey", pubKey).apply()
        }
        StatusManager.appendLog("MWA Authorized: ${pubKey.take(6)}...${pubKey.takeLast(4)}")
    }

    suspend fun fetchOnChainBalance(logChangesOnly: Boolean = true): Double = withContext(Dispatchers.IO) {
        try {
            val url = URL("https://api.mainnet-beta.solana.com")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.connectTimeout = 4000
            conn.readTimeout = 4000

            val payload = """{"jsonrpc":"2.0","id":1,"method":"getBalance","params":["$activePublicKey"]}"""
            conn.outputStream.write(payload.toByteArray())

            if (conn.responseCode == 200) {
                val response = conn.inputStream.bufferedReader().use { it.readText() }
                val result = JSONObject(response).optJSONObject("result")
                if (result != null) {
                    val lamports = result.optLong("value", 0L)
                    val fetched = lamports / 1_000_000_000.0
                    liveBalance = fetched
                    StatusManager.setBalance(liveBalance)
                    if (::prefs.isInitialized) {
                        prefs.edit().putFloat("cached_balance", liveBalance.toFloat()).apply()
                    }
                    if (!logChangesOnly || lastLoggedBalance != liveBalance) {
                        StatusManager.appendLog("RPC Balance synced: $liveBalance SOL")
                        lastLoggedBalance = liveBalance
                    }
                    return@withContext liveBalance
                }
            }
        } catch (_: Exception) {
            // Keep last known balance on transient RPC/rate-limit errors
        }
        return@withContext StatusManager.getBalance()
    }

    fun deposit(amount: Double): Boolean {
        val next = StatusManager.getBalance() + amount
        liveBalance = next
        StatusManager.setBalance(next)
        lastLoggedBalance = next
        if (::prefs.isInitialized) prefs.edit().putFloat("cached_balance", next.toFloat()).apply()
        StatusManager.appendLog("DEPOSIT: +$amount SOL. Balance: $next SOL")
        return true
    }

    fun withdraw(amount: Double): Boolean {
        val current = StatusManager.getBalance()
        if (current < amount) {
            StatusManager.appendLog("WITHDRAW BLOCKED: Insufficient balance ($current SOL)")
            return false
        }
        val next = current - amount
        liveBalance = next
        StatusManager.setBalance(next)
        lastLoggedBalance = next
        if (::prefs.isInitialized) prefs.edit().putFloat("cached_balance", next.toFloat()).apply()
        StatusManager.appendLog("WITHDRAW: -$amount SOL. Remaining: $next SOL")
        return true
    }

    fun isAuthorized(): Boolean = mwaAuthorized && activePublicKey.isNotBlank()

    fun getAuthToken(): String? = mwaAuthToken

    fun bindMwaAuthorization(pubkeyBase58: String, authToken: String?) {
        activePublicKey = pubkeyBase58
        mwaAuthToken = authToken
        mwaAuthorized = pubkeyBase58.isNotBlank()
        if (::prefs.isInitialized) {
            prefs.edit()
                .putString("saved_pubkey", pubkeyBase58)
                .putString("mwa_auth_token", authToken)
                .putBoolean("mwa_authorized", mwaAuthorized)
                .apply()
        }
    }
}
