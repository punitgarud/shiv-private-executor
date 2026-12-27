package com.shiv.executor

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.solana.mobilewalletadapter.clientlib.ActivityResultSender
import com.solana.mobilewalletadapter.clientlib.ConnectionIdentity
import com.solana.mobilewalletadapter.clientlib.MobileWalletAdapter
import com.solana.mobilewalletadapter.clientlib.TransactionResult
import com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient.AuthorizationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MwaSessionManager {
    private const val PREFS_NAME = "shiv_mwa_prefs"
    private const val KEY_AUTH_TOKEN = "auth_token"
    private const val KEY_PUBKEY = "pubkey_base58"
    private const val KEY_LABEL = "account_label"

    private const val BASE58_ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"

    private lateinit var prefs: SharedPreferences
    private val identity = ConnectionIdentity(
        identityUri = Uri.parse("https://shiv.executor.local"),
        iconUri = Uri.parse("favicon.ico"),
        identityName = "SHIV v5 BLACK"
    )

    private val adapter = MobileWalletAdapter(connectionIdentity = identity).apply {
        blockchain = com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient.Blockchain.SolanaMainnet
    }

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_AUTH_TOKEN, null)?.let { adapter.authToken = it }
    }

    fun savedPubkey(): String? = prefs.getString(KEY_PUBKEY, null)
    fun savedLabel(): String? = prefs.getString(KEY_LABEL, null)

    suspend fun connect(sender: ActivityResultSender): Result<String> = withContext(Dispatchers.Main) {
        prefs.getString(KEY_AUTH_TOKEN, null)?.let { adapter.authToken = it }
        when (val result = adapter.connect(sender)) {
            is TransactionResult.Success<*> -> {
                val auth = result.payload as? AuthorizationResult ?: return@withContext Result.failure(IllegalStateException("Invalid auth payload"))
                val account = auth.accounts.firstOrNull()
                    ?: return@withContext Result.failure(IllegalStateException("Wallet returned no accounts"))
                val base58 = encodeBase58(account.publicKey)
                val label = account.accountLabel
                prefs.edit()
                    .putString(KEY_AUTH_TOKEN, auth.authToken)
                    .putString(KEY_PUBKEY, base58)
                    .putString(KEY_LABEL, label)
                    .apply()
                HotWalletManager.importWallet(base58)
                Result.success(base58)
            }
            is TransactionResult.NoWalletFound ->
                Result.failure(IllegalStateException("No MWA-compatible wallet found on device"))
            is TransactionResult.Failure ->
                Result.failure(result.e)
        }
    }

    fun clearSession() {
        adapter.authToken = null
        prefs.edit().clear().apply()
    }

    private fun encodeBase58(input: ByteArray): String {
        if (input.isEmpty()) return ""
        var zeros = 0
        while (zeros < input.size && input[zeros].toInt() == 0) zeros++
        val encoded = IntArray(input.size * 2)
        var outputStart = encoded.size
        var inputStart = zeros
        while (inputStart < input.size) {
            var remainder = input[inputStart].toInt() and 0xFF
            var i = encoded.size - 1
            while (i > outputStart || remainder != 0) {
                remainder += 256 * encoded[i]
                encoded[i] = remainder % 58
                remainder /= 58
                i--
            }
            outputStart = i + 1
            inputStart++
        }
        val sb = StringBuilder(zeros + (encoded.size - outputStart))
        repeat(zeros) { sb.append('1') }
        for (i in outputStart until encoded.size) sb.append(BASE58_ALPHABET[encoded[i]])
        return sb.toString()
    }
}
