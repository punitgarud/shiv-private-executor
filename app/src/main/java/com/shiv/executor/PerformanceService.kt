package com.shiv.executor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import java.time.Instant

data class TopToken(
    val id: String,
    val name: String,
    val score: Int,
    val mint: String,
    val signal: String,
    val sharpe: Double,
    val winRate: Int,
    val maxDrawdown: Double,
    val rugScore: Int,
    val unlockDays: Int,
    val tradable: Boolean = true,
    val liquidityUsd: Double = 0.0,
    val maxPriceImpactBps: Int = 100
)

object PerformanceService {
    private const val DATA_URL = "https://punitgarud.github.io/Shiv/data.json"

    @Volatile
    private var lastFeedUpdatedAt: String? = null

    @Volatile
    private var lastFeedMaxAgeSec: Long = 300L

    @Volatile
    private var lastMinLiquidityUsd: Double = 50000.0

    @Volatile
    private var lastFeedStale: Boolean = false

    suspend fun fetchTop4(): List<TopToken> = withContext(Dispatchers.IO) {
        try {
            val response = URL(DATA_URL).readText()
            val json = JSONObject(response)
            StatusManager.setLastSolPrice(json.optDouble("solPriceUsd", 150.0))

            val updatedAt = json.optString("updatedAt", "")
            val maxAgeSec = json.optLong("maxAgeSec", 300L).coerceAtLeast(1L)
            val minLiquidityUsd = json.optDouble("minLiquidityUsd", 50000.0).coerceAtLeast(0.0)

            lastFeedUpdatedAt = updatedAt.ifBlank { null }
            lastFeedMaxAgeSec = maxAgeSec
            lastMinLiquidityUsd = minLiquidityUsd

            val stale = isTimestampStale(updatedAt, maxAgeSec)
            lastFeedStale = stale
            if (stale) {
                StatusManager.appendLog("Feed Warning: stale or missing updatedAt ($updatedAt)")
            }

            val top4Array = json.getJSONArray("top4")
            val list = mutableListOf<TopToken>()
            for (i in 0 until top4Array.length()) {
                val item = top4Array.getJSONObject(i)
                list.add(
                    TopToken(
                        id = item.optString("id", "JUP"),
                        name = item.optString("name", "Jupiter Scan"),
                        score = item.optInt("score", 90),
                        mint = item.optString("mint", "So11111111111111111111111111111111111111112"),
                        signal = item.optString("signal", "BUY"),
                        sharpe = item.optDouble("sharpe", 2.0),
                        winRate = item.optInt("winRate", 75),
                        maxDrawdown = item.optDouble("maxDrawdown", -2.5),
                        rugScore = item.optInt("rugScore", 80),
                        unlockDays = item.optInt("unlockDays", 30),
                        tradable = item.optBoolean("tradable", true),
                        liquidityUsd = item.optDouble("liquidityUsd", 0.0),
                        maxPriceImpactBps = item.optInt("maxPriceImpactBps", 100)
                    )
                )
            }
            list
        } catch (e: Exception) {
            lastFeedStale = true
            StatusManager.appendLog("Fetch Error: ${e.message}")
            fallback()
        }
    }

    fun isFeedStale(): Boolean = lastFeedStale

    fun isTradableCandidate(token: TopToken, estimatedPriceImpactBps: Int = 0): Boolean {
        if (lastFeedStale) return false
        if (!token.tradable) return false
        if (!token.signal.equals("BUY", ignoreCase = true)) return false
        if (token.liquidityUsd < lastMinLiquidityUsd) return false
        if (estimatedPriceImpactBps > token.maxPriceImpactBps) return false
        return true
    }

    fun fallback(): List<TopToken> {
        return listOf(
            TopToken("JUP", "Jupiter Scan", 92, "So11111111111111111111111111111111111111112", "BUY", 2.1, 78, -2.3, 85, 30, tradable = false)
        )
    }

    fun recordTrade(success: Boolean) {
        if (!success) {
            StatusManager.addDailyLoss(0.01)
        }
        StatusManager.setTrades(StatusManager.getTrades() + 1)
        StatusManager.setPnl(StatusManager.getPnl() + if (success) 0.02 else -0.01)
    }

    fun canTrade(): Boolean {
        val maxAllowedLoss = StatusManager.getBalance() * 0.03 // Dynamic 3% Max Drawdown Circuit Breaker
        return !lastFeedStale && StatusManager.getDailyLoss() < maxAllowedLoss
    }

    private fun isTimestampStale(updatedAt: String, maxAgeSec: Long): Boolean {
        if (updatedAt.isBlank()) return true
        return try {
            val parsed = Instant.parse(updatedAt)
            val ageSec = Instant.now().epochSecond - parsed.epochSecond
            ageSec < 0 || ageSec > maxAgeSec
        } catch (_: Exception) {
            true
        }
    }
}
