package com.podpulse.airpods.service

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.podpulse.airpods.MainActivity
import com.podpulse.airpods.R
import com.podpulse.airpods.ble.PodStateStore

/**
 * Samsung One UI 9 frosted-glass floating bottom overlay with native Android 12+
 * hardware blur-behind, specular perimeter highlight, and live in-place battery updates.
 */
object LidOverlayPopup {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentView: View? = null
    private var dismissRunnable: Runnable? = null

    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var leftPctView: TextView? = null
    private var leftBarView: ProgressBar? = null
    private var rightPctView: TextView? = null
    private var rightBarView: ProgressBar? = null
    private var casePctView: TextView? = null
    private var caseBarView: ProgressBar? = null

    fun canShowOverlay(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun isShowing(): Boolean = currentView != null

    fun show(context: Context, subtitleOverride: String? = null) {
        if (!canShowOverlay(context)) return
        mainHandler.post {
            dismissInternal(context)
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
            val state = PodStateStore.state.value
            val subtitleText = subtitleOverride ?: defaultSubtitle(state.bluetoothConnected)

            val card = buildOneUi9GlassCard(
                context = context,
                title = state.deviceName,
                subtitleText = subtitleText,
                left = state.leftBattery ?: state.combinedHfpBattery,
                leftCh = state.leftCharging,
                right = state.rightBattery ?: state.combinedHfpBattery,
                rightCh = state.rightCharging,
                caseBat = state.caseBattery,
                caseCh = state.caseCharging,
                onOpenApp = {
                    dismissInternal(context)
                    val openIntent = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    try {
                        context.startActivity(openIntent)
                    } catch (_: Throwable) {
                    }
                },
                onClose = { dismissInternal(context) }
            )

            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dp(context, 24)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    blurBehindRadius = 48
                }
            }

            try {
                wm.addView(card, params)
                currentView = card
                card.alpha = 0f
                card.translationY = dp(context, 48).toFloat()
                card.animate().alpha(1f).translationY(0f).setDuration(240L).start()

                val autoHide = Runnable { dismissInternal(context) }
                dismissRunnable = autoHide
                mainHandler.postDelayed(autoHide, 7500L)
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Live-updates the currently displayed popup in place when BLE battery packets or
     * Bluetooth connection state arrive right after the popup opens.
     */
    fun refreshIfVisible(context: Context, subtitleOverride: String? = null) {
        if (currentView == null) return
        mainHandler.post {
            if (currentView == null) return@post
            val state = PodStateStore.state.value
            titleView?.text = state.deviceName
            if (subtitleOverride != null) {
                subtitleView?.text = subtitleOverride
            } else if (state.bluetoothConnected) {
                subtitleView?.text = "Connected"
            }

            val left = state.leftBattery ?: state.combinedHfpBattery
            val right = state.rightBattery ?: state.combinedHfpBattery
            val caseBat = state.caseBattery

            leftPctView?.text = formatBat(left, state.leftCharging)
            leftBarView?.progress = left ?: 0
            rightPctView?.text = formatBat(right, state.rightCharging)
            rightBarView?.progress = right ?: 0
            casePctView?.text = formatBat(caseBat, state.caseCharging)
            caseBarView?.progress = caseBat ?: 0
        }
    }

    fun dismiss(context: Context) {
        mainHandler.post { dismissInternal(context) }
    }

    private fun dismissInternal(context: Context) {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        titleView = null
        subtitleView = null
        leftPctView = null
        leftBarView = null
        rightPctView = null
        rightBarView = null
        casePctView = null
        caseBarView = null
        val view = currentView ?: return
        currentView = null
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.removeViewImmediate(view)
        } catch (_: Throwable) {
        }
    }

    private fun defaultSubtitle(connected: Boolean): String =
        if (connected) "Connected" else "Case opened • Ready to connect"

    private fun formatBat(level: Int?, charging: Boolean): String =
        level?.let { "$it%${if (charging) " ⚡" else ""}" } ?: "--"

    private fun buildOneUi9GlassCard(
        context: Context,
        title: String,
        subtitleText: String,
        left: Int?,
        leftCh: Boolean,
        right: Int?,
        rightCh: Boolean,
        caseBat: Int?,
        caseCh: Boolean,
        onOpenApp: () -> Unit,
        onClose: () -> Unit
    ): View {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), 0, dp(context, 16), 0)
        }

        val cardBg = GradientDrawable().apply {
            setColor(Color.parseColor("#DD161820"))
            cornerRadius = dp(context, 30).toFloat()
            setStroke(dp(context, 1), Color.parseColor("#2EFFFFFF"))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(context, 22), dp(context, 20), dp(context, 22), dp(context, 20))
            elevation = dp(context, 16).toFloat()
            setOnClickListener { onOpenApp() }
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(context).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleView = titleTv

        val closeBtn = TextView(context).apply {
            text = "Done"
            setTextColor(Color.parseColor("#4B93FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(context, 12), dp(context, 6), dp(context, 4), dp(context, 6))
            setOnClickListener { onClose() }
        }
        header.addView(titleTv)
        header.addView(closeBtn)
        card.addView(header)

        val subTv = TextView(context).apply {
            text = subtitleText
            setTextColor(Color.parseColor("#A0A4B2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(context, 2), 0, dp(context, 16))
        }
        subtitleView = subTv
        card.addView(subTv)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val (leftCol, lPct, lBar) = buildBatCol(context, "Left", left, leftCh)
        val (rightCol, rPct, rBar) = buildBatCol(context, "Right", right, rightCh)
        val (caseCol, cPct, cBar) = buildBatCol(context, "Case", caseBat, caseCh)
        leftPctView = lPct
        leftBarView = lBar
        rightPctView = rPct
        rightBarView = rBar
        casePctView = cPct
        caseBarView = cBar

        row.addView(leftCol)
        row.addView(rightCol)
        row.addView(caseCol)
        card.addView(row)

        wrapper.addView(card)
        return wrapper
    }

    private fun buildBatCol(
        context: Context,
        label: String,
        level: Int?,
        charging: Boolean
    ): Triple<View, TextView, ProgressBar> {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(context, 6), 0, dp(context, 6), 0)
            }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B8252834"))
                cornerRadius = dp(context, 20).toFloat()
                setStroke(dp(context, 1), Color.parseColor("#22FFFFFF"))
            }
            setPadding(dp(context, 10), dp(context, 12), dp(context, 10), dp(context, 12))
        }

        val lbl = TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#A0A4B2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val pct = TextView(context).apply {
            text = formatBat(level, charging)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(context, 4), 0, dp(context, 8))
        }
        val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = level ?: 0
            progressDrawable = context.getDrawable(R.drawable.widget_progress)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 6))
        }
        col.addView(lbl)
        col.addView(pct)
        col.addView(bar)
        return Triple(col, pct, bar)
    }

    private fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
