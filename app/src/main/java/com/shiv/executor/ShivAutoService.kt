package com.shiv.executor

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.*

class ShivAutoService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Shiv:AutoServiceLock")
        wakeLock?.acquire()
        StatusManager.appendLog("Autonomous Fund Rotation Service Started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (serviceScope.coroutineContext[Job]?.children?.none { it.isActive } != false) {
            startRotationLoop()
        }
        return START_STICKY
    }

    private fun startRotationLoop() {
        serviceScope.launch {
            while (isActive) {
                try {
                    if (!PerformanceService.canTrade()) {
                        val reason = if (PerformanceService.isFeedStale()) {
                            "Feed stale or unreachable"
                        } else {
                            "Daily loss limit reached"
                        }
                        StatusManager.appendLog("Circuit breaker active: $reason.")
                        delay(30000)
                        continue
                    }

                    val candidates = PerformanceService.fetchTop4()
                    if (PerformanceService.isFeedStale()) {
                        StatusManager.appendLog("Rotation skipped: feed failed freshness gate.")
                        delay(30000)
                        continue
                    }

                    val eligible = candidates
                        .filter { it.rugScore >= 90 && PerformanceService.isTradableCandidate(it) }
                        .maxByOrNull { it.score }

                    if (eligible == null) {
                        StatusManager.appendLog("Rotation skipped: no tradable candidate passed gates.")
                        delay(20000)
                        continue
                    }

                    val solPrice = CryptoMarketService.fetchTokenPrice("So11111111111111111111111111111111111111112")
                    StatusManager.appendLog(
                        "ROTATION READY: [${eligible.id}] score=${eligible.score} liq=${eligible.liquidityUsd.toLong()} SOL=\$$solPrice"
                    )
                } catch (e: Exception) {
                    StatusManager.appendLog("Rotation error: ${e.localizedMessage ?: e.message}")
                }
                delay(20000)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        wakeLock?.release()
        serviceScope.cancel()
        StatusManager.appendLog("Autonomous Fund Rotation Service Stopped")
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
