package com.echoguard.app.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.MatchLevel
import kotlin.math.abs

/**
 * 跨应用系统级全局悬浮「流体胶囊」（WindowManager TYPE_APPLICATION_OVERLAY）。
 *
 * 工程防崩设计：
 * 1. 纯 Android 原生 View + GradientDrawable 构建，完全不依赖 Compose LifecycleOwner，
 *    避免在后台 Service 弹出时因缺少 ViewTreeLifecycleOwner 崩溃；
 * 2. 展示前检查 Settings.canDrawOverlays，未授权时静默退出并无缝交由系统悬浮通知接管；
 * 3. 支持手指拖动移动位置与点击【重听片段】/【关闭】，8.5 秒后自动卸载。
 */
class FloatingCapsuleOverlayController(context: Context) {

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentView: View? = null
    private var currentParams: WindowManager.LayoutParams? = null
    private val autoDismissRunnable = Runnable { dismiss() }

    /** 判断是否已被用户授予跨应用悬浮窗权限。 */
    fun canDrawOverlay(): Boolean = Settings.canDrawOverlays(appContext)

    /** 在屏幕顶部弹出跨应用流体胶囊；若无悬浮权限则直接返回 false。 */
    fun show(
        event: AlertEvent,
        onReplayClick: () -> Unit
    ): Boolean {
        if (!canDrawOverlay()) return false

        mainHandler.post {
            dismissInternal()
            val accentHex = when (event.level) {
                MatchLevel.HIGH_CONFIDENCE -> 0xFF0D9488.toInt()
                MatchLevel.FUZZY_SUSPECT -> 0xFFD97706.toInt()
                MatchLevel.HAZARD_SIREN -> 0xFFDC2626.toInt()
            }

            val root = buildCapsuleView(event, accentHex, onReplayClick)
            val params = WindowManager.LayoutParams(
                (appContext.resources.displayMetrics.widthPixels * 0.92f).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(42)
            }

            attachDragListener(root, params)
            runCatching {
                windowManager.addView(root, params)
                currentView = root
                currentParams = params
                mainHandler.removeCallbacks(autoDismissRunnable)
                mainHandler.postDelayed(autoDismissRunnable, 8_500L)
            }
        }
        return true
    }

    /** 手动关闭全局悬浮胶囊。 */
    fun dismiss() {
        mainHandler.post { dismissInternal() }
    }

    private fun dismissInternal() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        currentView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        currentView = null
        currentParams = null
    }

    private fun buildCapsuleView(
        event: AlertEvent,
        accentColor: Int,
        onReplayClick: () -> Unit
    ): LinearLayout {
        val bg = GradientDrawable().apply {
            setColor(0xF5161B22.toInt())
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1f), 0xFF2D3642.toInt())
        }

        val container = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(dp(16), dp(13), dp(16), dp(13))
            elevation = dp(8).toFloat()
        }

        val topRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(appContext).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accentColor)
            }
        }
        topRow.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(9) })

        val titleView = TextView(appContext).apply {
            text = event.title
            setTextColor(0xFFF3F5F7.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            paint.isFakeBoldText = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topRow.addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (event.hasCachedAudio) {
            val replayBtn = TextView(appContext).apply {
                text = appContext.getString(com.echoguard.app.R.string.overlay_replay)
                setTextColor(0xFFFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                paint.isFakeBoldText = true
                background = GradientDrawable().apply {
                    setColor(0xFF0E7490.toInt())
                    cornerRadius = dp(10).toFloat()
                }
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(11), dp(5), dp(11), dp(5))
                setOnClickListener { onReplayClick() }
            }
            topRow.addView(replayBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) })
        }

        val closeBtn = TextView(appContext).apply {
            text = "✕"
            contentDescription = "收起提醒"
            setTextColor(0xFF9EA8B5.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setOnClickListener { dismiss() }
        }
        topRow.addView(closeBtn)

        val subtitleView = TextView(appContext).apply {
            text = appContext.getString(com.echoguard.app.R.string.overlay_transcript, event.recognizedTranscript)
            setTextColor(Color.parseColor("#D1D8E0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }

        container.addView(topRow)
        container.addView(subtitleView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(7) })

        return container
    }

    private fun attachDragListener(view: View, params: WindowManager.LayoutParams) {
        val touchSlop = ViewConfiguration.get(appContext).scaledTouchSlop
        val frame = Rect()
        val origin = IntArray(2)
        var dragging = false
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        view.setOnTouchListener { target, motion ->
            when (motion.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    target.getWindowVisibleDisplayFrame(frame)
                    target.getLocationOnScreen(origin)
                    initialX = params.x
                    initialY = params.y
                    touchX = motion.rawX
                    touchY = motion.rawY
                    mainHandler.removeCallbacks(autoDismissRunnable)
                    mainHandler.postDelayed(autoDismissRunnable, 10_000L)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (motion.rawX - touchX).toInt()
                    val dy = (motion.rawY - touchY).toInt()
                    if (dragging || abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        dragging = true
                        // x 以屏幕中心为基准，用按下时的实际屏幕位置限定可移动距离。
                        val left = frame.left - origin[0]
                        val top = frame.top - origin[1]
                        params.x = initialX + dx.coerceIn(left, maxOf(left, frame.right - origin[0] - target.width))
                        params.y = initialY + dy.coerceIn(top, maxOf(top, frame.bottom - origin[1] - target.height))
                        runCatching { windowManager.updateViewLayout(target, params) }
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragging) target.performClick()
                MotionEvent.ACTION_CANCEL -> dragging = false
            }
            true
        }
    }

    private fun dp(value: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            appContext.resources.displayMetrics
        ).toInt()
    }

    private fun dp(value: Int): Int = dp(value.toFloat())
}
