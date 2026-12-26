package com.podpulse.airpods.service

import android.content.Context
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
import com.podpulse.airpods.R
import com.podpulse.airpods.ble.PodStateStore

/**
 * Samsung One UI 9 frosted-glass floating bottom overlay with native Android 12+
 * hardware blur-behind and specular perimeter highlight.
 */
object LidOverlayPopup {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentView: View? = null
    private var dismissRunnable: Runnable? = null

    fun canShowOverlay(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun show(context: Context) {
        if (!canShowOverlay(context)) return
        mainHandler.post {
            dismissInternal(context)
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
            val state = PodStateStore.state.value

            val card = buildOneUi9GlassCard(
                context,
                state.deviceName,
                state.leftBattery ?: state.combinedHfpBattery, state.leftCharging,
                state.rightBattery ?: state.combinedHfpBattery, state.rightCharging,
                state.caseBattery, state.caseCharging
            ) {
                dismissInternal(context)
            }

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

    fun dismiss(context: Context) {
        mainHandler.post { dismissInternal(context) }
    }

    private fun dismissInternal(context: Context) {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        val view = currentView ?: return
        currentView = null
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.removeViewImmediate(view)
        } catch (_: Throwable) {
        }
    }

    private fun buildOneUi9GlassCard(
        context: Context,
        title: String,
        left: Int?,
        leftCh: Boolean,
        right: Int?,
        rightCh: Boolean,
        caseBat: Int?,
        caseCh: Boolean,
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
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(context).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = TextView(context).apply {
            text = "Done"
            setTextColor(Color.parseColor("#4B93FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(context, 12), dp(context, 6), dp(context, 4), dp(context, 6))
            setOnClickListener { onClose() }
        }
        header.addView(titleView)
        header.addView(closeBtn)
        card.addView(header)

        val subtitle = TextView(context).apply {
            text = "Case opened • Ready to connect"
            setTextColor(Color.parseColor("#A0A4B2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(context, 2), 0, dp(context, 16))
        }
        card.addView(subtitle)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row.addView(buildBatCol(context, "Left", left, leftCh))
        row.addView(buildBatCol(context, "Right", right, rightCh))
        row.addView(buildBatCol(context, "Case", caseBat, caseCh))
        card.addView(row)

        wrapper.addView(card)
        return wrapper
    }

    private fun buildBatCol(context: Context, label: String, level: Int?, charging: Boolean): View {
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
            text = level?.let { "$it%${if (charging) " ⚡" else ""}" } ?: "--"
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
        return col
    }

    private fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
