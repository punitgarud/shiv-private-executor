package com.shiv.executor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SeekerVaultTrader {
    suspend fun signAndExecuteTransaction(
        mint: String,
        amount: Double,
        dryRun: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (mint.isBlank() || amount <= 0.0) {
            StatusManager.appendLog("SeekerVaultTrader: Invalid tx params for $mint ($amount)")
            return@withContext false
        }
        try {
            StatusManager.appendLog("SeekerVaultTrader: Checking wallet readiness for $mint...")
            if (!HotWalletManager.isReady()) {
                StatusManager.appendLog("SeekerVaultTrader: HotWalletManager not ready")
                return@withContext false
            }
            if (!dryRun) {
                StatusManager.appendLog("SeekerVaultTrader: Live MWA/SeedVault signing not yet wired")
                return@withContext false
            }
            StatusManager.appendLog("SeekerVaultTrader: Dry-run check passed for $mint")
            true
        } catch (e: Exception) {
            StatusManager.appendLog("SeekerVaultTrader error: ${e.localizedMessage ?: e.message}")
            false
        }
    }
}
