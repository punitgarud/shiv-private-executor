package com.shiv.executor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object JupiterRealTrader {
    private const val SOL_MINT = "So11111111111111111111111111111111111111112"
    private const val QUOTE_BASE_URL = "https://lite-api.jup.ag/swap/v1/quote"

    data class QuoteResult(
        val ok: Boolean,
        val outAmount: String? = null,
        val priceImpactPct: Double? = null,
        val error: String? = null
    )

    suspend fun fetchQuote(
        outputMint: String,
        amountSol: Double,
        slippageBps: Int = 50,
        inputMint: String = SOL_MINT
    ): QuoteResult = withContext(Dispatchers.IO) {
        if (outputMint.isBlank() || amountSol <= 0.0) {
            return@withContext QuoteResult(ok = false, error = "Invalid mint or amount")
        }
        if (inputMint == outputMint) {
            return@withContext QuoteResult(ok = false, error = "Input and output mints match")
        }

        val lamports = (amountSol * 1_000_000_000.0).toLong().coerceAtLeast(1L)
        val urlString = buildString {
            append(QUOTE_BASE_URL)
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
            val impactPct = json.optString("priceImpactPct", "0").toDoubleOrNull() ?: 0.0
            if (outAmount.isBlank()) {
                return@withContext QuoteResult(ok = false, error = "Missing outAmount")
            }
            QuoteResult(ok = true, outAmount = outAmount, priceImpactPct = impactPct)
        } catch (e: Exception) {
            QuoteResult(ok = false, error = e.localizedMessage ?: e.message ?: "Quote error")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun executeSwap(
        mint: String,
        amount: Double,
        slippageBps: Int = 50,
        allowSimulatedDryRun: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (!PerformanceService.canTrade()) {
            StatusManager.appendLog("JupiterRealTrader: Blocked by PerformanceService.canTrade()")
            return@withContext false
        }
        if (mint.isBlank() || amount <= 0.0 || mint == SOL_MINT) {
            StatusManager.appendLog("JupiterRealTrader: Invalid swap parameters for $mint ($amount)")
            return@withContext false
        }

        val quote = fetchQuote(outputMint = mint, amountSol = amount, slippageBps = slippageBps)
        if (!quote.ok) {
            StatusManager.appendLog("JupiterRealTrader: Quote failed for $mint (${quote.error})")
            return@withContext false
        }

        val impactBps = ((quote.priceImpactPct ?: 0.0) * 10_000.0).toInt()
        StatusManager.appendLog(
            "JupiterRealTrader: Quote ok for $mint out=${quote.outAmount} impact=${impactBps}bps"
        )

        if (!allowSimulatedDryRun) {
            StatusManager.appendLog("JupiterRealTrader: Broadcast blocked (MWA/SeedVault signer not wired)")
            return@withContext false
        }

        val signed = SeekerVaultTrader.signAndExecuteTransaction(mint, amount, dryRun = true)
        if (!signed) {
            StatusManager.appendLog("JupiterRealTrader: Dry-run sign check failed for $mint")
            return@withContext false
        }
        StatusManager.appendLog("JupiterRealTrader: Dry-run verified for $mint (no on-chain broadcast)")
        true
    }
}
