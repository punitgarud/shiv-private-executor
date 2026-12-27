package com.shiv.executor

import com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient.Chain

import android.net.Uri
import android.util.Base64
import com.solana.mobilewalletadapter.clientlib.ActivityResultSender
import com.solana.mobilewalletadapter.clientlib.ConnectionIdentity
import com.solana.mobilewalletadapter.clientlib.MobileWalletAdapter
import com.solana.mobilewalletadapter.clientlib.TransactionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

object SeekerVaultTrader {
    private var senderRef: WeakReference<ActivityResultSender>? = null

    val identity = ConnectionIdentity(
        identityUri = Uri.parse("https://github.com/punitgarud/shiv-private-executor"),
        iconUri = Uri.parse("favicon.ico"),
        identityName = "SHIV v5 BLACK"
    )

    fun bindSender(sender: ActivityResultSender) {
        senderRef = WeakReference(sender)
    }

    fun clearSender(sender: ActivityResultSender) {
        if (senderRef?.get() === sender) {
            senderRef = null
        }
    }

    private fun decodeBase58(input: String): ByteArray {
        val alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
        var num = java.math.BigInteger.ZERO
        val base = java.math.BigInteger.valueOf(58)
        for (ch in input) {
            val idx = alphabet.indexOf(ch)
            require(idx >= 0) { "Invalid base58 char" }
            num = num.multiply(base).add(java.math.BigInteger.valueOf(idx.toLong()))
        }
        val bytes = num.toByteArray()
        val stripped = if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
        val leadingZeros = input.takeWhile { it == '1' }.length
        return ByteArray(leadingZeros) + stripped
    }

    private fun encodeBase58(input: ByteArray): String {
        val alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
        if (input.isEmpty()) return ""
        var num = java.math.BigInteger(1, input)
        val base = java.math.BigInteger.valueOf(58)
        val sb = StringBuilder()
        while (num > java.math.BigInteger.ZERO) {
            val (q, r) = num.divideAndRemainder(base)
            sb.append(alphabet[r.toInt()])
            num = q
        }
        for (b in input) {
            if (b.toInt() == 0) sb.append('1') else break
        }
        return sb.reverse().toString()
    }

    suspend fun authorizeWallet(): Boolean = withContext(Dispatchers.Main) {
        val sender = senderRef?.get()
        if (sender == null) {
            StatusManager.appendLog("SeekerVaultTrader: No ActivityResultSender active")
            return@withContext false
        }
        val adapter = MobileWalletAdapter(identity)
        val result = adapter.transact(sender) { authResult ->
            val account = authResult.accounts.firstOrNull()
            if (account != null) {
                val pubkeyBase58 = encodeBase58(account.publicKey)
                HotWalletManager.bindMwaAuthorization(pubkeyBase58, authResult.authToken)
            }
        }
        when (result) {
            is TransactionResult.Success<*> -> {
                val ok = HotWalletManager.isAuthorized()
                if (!ok) StatusManager.appendLog("SeekerVaultTrader: MWA returned no account")
                ok
            }
            is TransactionResult.NoWalletFound -> {
                StatusManager.appendLog("SeekerVaultTrader: No MWA wallet/Seed Vault found")
                false
            }
            is TransactionResult.Failure -> {
                StatusManager.appendLog("SeekerVaultTrader: Auth failed (${result.message})")
                false
            }
        }
    }

    suspend fun signAndSendBase64Transaction(base64Tx: String): String? = withContext(Dispatchers.Main) {
        val sender = senderRef?.get()
        if (sender == null) {
            StatusManager.appendLog("SeekerVaultTrader: Foreground MWA sender required for signing")
            return@withContext null
        }
        if (!HotWalletManager.isAuthorized()) {
            StatusManager.appendLog("SeekerVaultTrader: Wallet not MWA-authorized")
            return@withContext null
        }
        val txBytes = try {
            Base64.decode(base64Tx, Base64.DEFAULT)
        } catch (e: Exception) {
            StatusManager.appendLog("SeekerVaultTrader: Invalid base64 tx (${e.message})")
            return@withContext null
        }

        val adapter = MobileWalletAdapter(identity)
        var signatureBase58: String? = null
        val result = adapter.transact(sender) {
            val existingToken: String? = HotWalletManager.getAuthToken()?.toString()
            if (!existingToken.isNullOrBlank()) {
                reauthorize(
                    identityUri = identity.identityUri,
                    iconUri = identity.iconUri,
                    identityName = identity.identityName,
                    authToken = existingToken
                )
            } else {
                authorize(
                    identityUri = identity.identityUri,
                    iconUri = identity.iconUri,
                    identityName = identity.identityName,
                    chain = Chain.Solana
                )
            }
            val signed = signAndSendTransactions(arrayOf(txBytes))
            val sigBytes = signed.signatures.firstOrNull()
            if (sigBytes != null) {
                signatureBase58 = encodeBase58(sigBytes)
            }
        }

        when (result) {
            is TransactionResult.Success<*> -> {
                if (signatureBase58 != null) {
                    StatusManager.appendLog("SeekerVaultTrader: Sent tx sig=$signatureBase58")
                }
                signatureBase58
            }
            is TransactionResult.NoWalletFound -> {
                StatusManager.appendLog("SeekerVaultTrader: No MWA wallet found for signing")
                null
            }
            is TransactionResult.Failure -> {
                StatusManager.appendLog("SeekerVaultTrader: Sign/send failed (${result.message})")
                null
            }
        }
    }

    suspend fun signAndExecuteTransaction(
        mint: String,
        amount: Double,
        dryRun: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (mint.isBlank() || amount <= 0.0) return@withContext false
        if (!HotWalletManager.isReady()) {
            StatusManager.appendLog("SeekerVaultTrader: Wallet not ready")
            return@withContext false
        }
        if (dryRun) {
            StatusManager.appendLog("SeekerVaultTrader: Dry-run check passed for $mint")
            return@withContext true
        }
        StatusManager.appendLog("SeekerVaultTrader: Use signAndSendBase64Transaction() with a Jupiter swap tx")
        false
    }

    fun pubkeyToBytes(base58: String): ByteArray = decodeBase58(base58)
}
