package com.shiv.executor

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.solana.mobilewalletadapter.clientlib.ActivityResultSender
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val activityResultSender = ActivityResultSender(this)

    private lateinit var statusText: TextView
    private lateinit var moduleStatsText: TextView
    private lateinit var logsText: TextView
    private var pollerJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HotWalletManager.init(applicationContext)
        MwaSessionManager.init(applicationContext)
        MwaSessionManager.savedPubkey()?.let { HotWalletManager.importWallet(it) }

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0A"))
            setPadding(20, 20, 20, 20)
        }

        rootLayout.addView(TextView(this).apply {
            text = "⚡ SHIV v5 BLACK [SEEKER ID]"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00FF66"))
            setPadding(0, 0, 0, 8)
        })

        statusText = TextView(this).apply {
            text = "Loading Seeker ID & On-Chain Balance..."
            textSize = 12f
            setTextColor(Color.parseColor("#DDDDDD"))
            setBackgroundColor(Color.parseColor("#161616"))
            setPadding(16, 16, 16, 16)
        }
        rootLayout.addView(statusText)

        moduleStatsText = TextView(this).apply {
            text = "Module PnL Performance:\nLoading..."
            textSize = 11f
            setTextColor(Color.parseColor("#00E5FF"))
            setBackgroundColor(Color.parseColor("#121212"))
            setPadding(16, 16, 16, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 10, 0, 10) }
        }
        rootLayout.addView(moduleStatsText)

        fun rowParams(marginBottom: Int = 8) = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, marginBottom) }

        fun btnParams(isRight: Boolean = false) = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply { if (isRight) setMargins(12, 0, 0, 0) }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = rowParams()
        }
        row1.addView(Button(this).apply {
            text = "Toggle Service"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#00FF66"))
            setTextColor(Color.parseColor("#000000"))
            layoutParams = btnParams(false)
            setOnClickListener {
                startForegroundService(Intent(this@MainActivity, ShivAutoService::class.java))
                Toast.makeText(this@MainActivity, "SHIV Background Service Started", Toast.LENGTH_SHORT).show()
            }
        })
        row1.addView(Button(this).apply {
            text = "Connect Seeker ID"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#00E5FF"))
            setTextColor(Color.parseColor("#000000"))
            layoutParams = btnParams(true)
            setOnClickListener { connectViaMwa() }
        })
        rootLayout.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = rowParams()
        }
        row2.addView(Button(this).apply {
            text = "+ Fund (0.5 SOL)"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#222222"))
            setTextColor(Color.parseColor("#00FF66"))
            layoutParams = btnParams(false)
            setOnClickListener {
                HotWalletManager.deposit(0.5)
                Toast.makeText(this@MainActivity, "Deposited +0.5 SOL", Toast.LENGTH_SHORT).show()
            }
        })
        row2.addView(Button(this).apply {
            text = "- Withdraw (0.1 SOL)"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#222222"))
            setTextColor(Color.parseColor("#FF5555"))
            layoutParams = btnParams(true)
            setOnClickListener {
                val ok = HotWalletManager.withdraw(0.1)
                Toast.makeText(this@MainActivity, if (ok) "Withdrew 0.1 SOL" else "Insufficient funds", Toast.LENGTH_SHORT).show()
            }
        })
        rootLayout.addView(row2)

        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = rowParams(12)
        }
        row3.addView(Button(this).apply {
            text = "History"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#222222"))
            setTextColor(Color.parseColor("#00FF66"))
            layoutParams = btnParams(false)
            setOnClickListener { startActivity(Intent(this@MainActivity, HistoryActivity::class.java)) }
        })
        row3.addView(Button(this).apply {
            text = "Clear Logs"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#222222"))
            setTextColor(Color.parseColor("#FF5555"))
            layoutParams = btnParams(true)
            setOnClickListener {
                StatusManager.clearLogs()
                StatusManager.appendLog("Logs cleared")
            }
        })
        rootLayout.addView(row3)

        rootLayout.addView(TextView(this).apply {
            text = "Live Execution Telemetry:"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00FF66"))
            setPadding(0, 4, 0, 4)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        logsText = TextView(this).apply {
            text = "SHIV v5 BLACK initialized.\n"
            textSize = 10f
            setTextColor(Color.parseColor("#00FF66"))
            typeface = Typeface.MONOSPACE
        }
        scrollView.addView(logsText)
        rootLayout.addView(scrollView)

        setContentView(rootLayout)
        startStatusPoller()
    }

    private fun connectViaMwa() {
        StatusManager.appendLog("MWA: Launching Seeker Seed Vault authorization...")
        lifecycleScope.launch {
            val res = MwaSessionManager.connect(activityResultSender)
            res.onSuccess { pubkey ->
                val label = MwaSessionManager.savedLabel() ?: "Seeker ID"
                StatusManager.appendLog("MWA Connected: $label ($pubkey)")
                Toast.makeText(this@MainActivity, "Connected: $label", Toast.LENGTH_LONG).show()
                HotWalletManager.fetchOnChainBalance(logChangesOnly = false)
            }.onFailure { err ->
                StatusManager.appendLog("MWA connect failed: ${err.message}")
                Toast.makeText(this@MainActivity, err.message ?: "MWA connection failed", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startStatusPoller() {
        pollerJob?.cancel()
        pollerJob = lifecycleScope.launch {
            var ticks = 0
            HotWalletManager.fetchOnChainBalance(logChangesOnly = false)
            while (isActive) {
                try {
                    if (ticks > 0 && ticks % 10 == 0) {
                        HotWalletManager.fetchOnChainBalance(logChangesOnly = true)
                    }
                    ticks++

                    val balance = StatusManager.getBalance()
                    val dailyLoss = StatusManager.getDailyLoss()
                    val canTrade = PerformanceService.canTrade()
                    val pubKey = HotWalletManager.getHotWalletPubkey()
                    val label = MwaSessionManager.savedLabel() ?: "punitgarud.skr"

                    statusText.text =
                        "Balance: $balance SOL | Daily Loss: $dailyLoss SOL\n" +
                        "Can Trade: $canTrade\n" +
                        "Seeker ID: $label\n($pubKey)"

                    val statsBuilder = StringBuilder("Module PnL Performance:\n")
                    for ((mod, pnlVal) in StatusManager.getModulePnl()) {
                        statsBuilder.append(" • $mod: +$pnlVal SOL\n")
                    }
                    moduleStatsText.text = statsBuilder.toString().trim()

                    val logs = StatusManager.getLogs().takeLast(30).joinToString("\n")
                    logsText.text = logs.ifEmpty { "Scanning analysis modules..." }
                } catch (_: Exception) {
                }
                delay(1500)
            }
        }
    }

    override fun onDestroy() {
        pollerJob?.cancel()
        super.onDestroy()
    }
}
