package com.shiv.executor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object JupiterRealTrader {
    private const val SOL_MINT = "So11111111111111111111111111111111111111112"
    private const val QUOTE_URL = "https://lite-api.jup.ag/swap/v1/quote"
    private const val SWAP_URL = "https://lite-api.jup.ag/swap/v1/swap"

    data class QuoteResult(
        val ok: Boolean,
        val outAmount: String? = null,
        val priceImpactPct: Double? = null,
        val rawJson: String? = null,
        val error: String? = null
    )

    suspend fun fetchQuote(
        outputMint: String,
        amountSol: Double,
        slippageBps: Int = 50,
        inputMint: String = SOL_MINT
    ): QuoteResult = withContext(Dispatchers.IO) {
        if (outputMint.isBlank() || amountSol <= 0.0 || inputMint == outputMint) {
            return@withContext QuoteResult(ok = false, error = "Invalid swap parameters")
        }
        val lamports = (amountSol * 1_000_000_000.0).toLong().coerceAtLeast(1L)
        val urlString = buildString {
            append(QUOTE_URL)
            append("?inputMint=").append(URLEncoder.encode(inputMint, "UTF-8"))
            append("&outputMint=").append(URLEncoder.encode(outputMint, "UTF-8"))
            append("&amount=").append(lamports)
            append("&slippageBps=").append(slippageBps)
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext QuoteResult(ok = false, error = "HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val outAmount = json.optString("outAmount", "")
            if (outAmount.isBlank()) {
                return@withContext QuoteResult(ok = false, error = "Missing outAmount")
            }
            val impactPct = json.optString("priceImpactPct", "0").toDoubleOrNull() ?: 0.0
            QuoteResult(ok = true, outAmount = outAmount, priceImpactPct = impactPct, rawJson = body)
        } catch (e: Exception) {
            QuoteResult(ok = false, error = e.localizedMessage ?: e.message ?: "Quote error")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun buildSwapTransaction(
        outputMint: String,
        amountSol: Double,
        slippageBps: Int = 50,
        maxPriceImpactBps: Int = 800
    ): String? = withContext(Dispatchers.IO) {
        val userPubkey = HotWalletManager.getPublicKey()
        if (!HotWalletManager.isAuthorized() || userPubkey.isBlank()) {
            StatusManager.appendLog("JupiterRealTrader: Wallet not MWA-authorized")
            return@withContext null
        }
        val quote = fetchQuote(outputMint = outputMint, amountSol = amountSol, slippageBps = slippageBps)
        if (!quote.ok || quote.rawJson == null) {
            StatusManager.appendLog("JupiterRealTrader: Quote failed (${quote.error})")
            return@withContext null
        }
        val impactBps = ((quote.priceImpactPct ?: 0.0) * 10_000.0).toInt()
        if (impactBps > maxPriceImpactBps) {
            StatusManager.appendLog("JupiterRealTrader: Impact ${impactBps}bps > max ${maxPriceImpactBps}bps")
            return@withContext null
        }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(SWAP_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
            }
            val payload = JSONObject().apply {
                put("quoteResponse", JSONObject(quote.rawJson))
                put("userPublicKey", userPubkey)
                put("wrapAndUnwrapSol", true)
                put("dynamicComputeUnitLimit", true)
                put("prioritizationFeeLamports", "auto")
            }.toString()

            conn.outputStream.use { it.write(payload.toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                StatusManager.appendLog("JupiterRealTrader: /swap HTTP $code")
                return@withContext null
            }
            val resp = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tx = resp.optString("swapTransaction", "")
            if (tx.isBlank()) {
                StatusManager.appendLog("JupiterRealTrader: Missing swapTransaction")
                return@withContext null
            }
            tx
        } catch (e: Exception) {
            StatusManager.appendLog("JupiterRealTrader: Swap build error (${e.message})")
            null
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun executeLiveSwap(outputMint: String, amountSol: Double, slippageBps: Int = 50): String? {
        if (!PerformanceService.canTrade()) {
            StatusManager.appendLog("JupiterRealTrader: Blocked by PerformanceService.canTrade()")
            return null
        }
        val txBase64 = buildSwapTransaction(outputMint, amountSol, slippageBps) ?: return null
        val sig = SeekerVaultTrader.signAndSendBase64Transaction(txBase64)
        if (sig != null) {
            HotWalletManager.fetchOnChainBalance()
        }
        return sig
    }

    suspend fun executeSwap(
        mint: String,
        amount: Double,
        slippageBps: Int = 50,
        allowSimulatedDryRun: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (!PerformanceService.canTrade()) return@withContext false
        val quote = fetchQuote(outputMint = mint, amountSol = amount, slippageBps = slippageBps)
        if (!quote.ok) {
            StatusManager.appendLog("JupiterRealTrader: Quote failed for $mint (${quote.error})")
            return@withContext false
        }
        if (!allowSimulatedDryRun) {
            StatusManager.appendLog("JupiterRealTrader: Use executeLiveSwap() for real MWA execution")
            return@withContext false
        }
        SeekerVaultTrader.signAndExecuteTransaction(mint, amount, dryRun = true)
    }
}
