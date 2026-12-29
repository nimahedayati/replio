package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.NegarApplication
import com.example.R
import com.example.data.model.DraftReviewFeedback
import com.example.data.model.DraftReviewResult
import com.example.data.model.DraftReviewVerdict
import com.example.data.model.GenerationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Foreground Service managing:
 * 1) Two connected vertical floating buttons (Top: Generate Reply, Bottom: Improve My Draft)
 *    shown ONLY inside an active direct or group chat (hidden in home screen, chat list, and channels).
 * 2) A Messenger-style bottom trash drop target that removes the overlay when dragged onto it.
 * 3) A sleek centered floating notification banner positioned below Telegram's profile bar:
 *    tap banner to insert text directly into Telegram's composer (never auto-sends), or tap × to dismiss.
 *    Error banners auto-dismiss after a few seconds; improve-draft banners display clean text only.
 */
class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var dockView: View? = null
    private var trashView: View? = null
    private var bannerView: View? = null

    private var dockParams: WindowManager.LayoutParams? = null
    private var trashParams: WindowManager.LayoutParams? = null
    private var bannerParams: WindowManager.LayoutParams? = null

    private var activeTaskType: TaskType? = null
    private var currentBannerText: String = ""
    private val pendingBubbles: ArrayDeque<String> = ArrayDeque()
    private var totalBubbleCount: Int = 0
    private var isHoveringTrash: Boolean = false
    private var autoHideBannerJob: Job? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = applicationContext as NegarApplication
    private val repository get() = app.container.repository

    private enum class TaskType { GENERATE, IMPROVE }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        createNotificationChannel()
        startForegroundSafely(ConversationStateHolder.isAssistantActive.value)
        attachTrashTarget()
        attachFloatingBanner()
        attachDualDock()
        ConversationStateHolder.setOverlayRunning(true)

        // Show floating dock strictly ONLY when inside a real chat screen (never channels/lists/other apps)
        serviceScope.launch {
            ConversationStateHolder.isInDirectChatScreen.collectLatest { inChat ->
                updateDockVisibility(inChat)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_ACTIVE -> {
                val active = ConversationStateHolder.toggleAssistantActive()
                updateNotification(active)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely(active: Boolean) {
        val notification = buildNotification(active)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    @SuppressLint("InflateParams")
    private fun attachTrashTarget() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_trash_target, null)
        view.visibility = View.GONE
        trashView = view

        val params = WindowManager.LayoutParams(
            dp(88),
            dp(88),
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(42)
        }
        trashParams = params
        runCatching { windowManager.addView(view, params) }
    }

    @SuppressLint("InflateParams")
    private fun attachFloatingBanner() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_floating_banner, null)
        view.visibility = View.GONE
        bannerView = view

        val screenWidth = resources.displayMetrics.widthPixels
        val bannerWidth = (screenWidth - dp(48)).coerceIn(dp(220), dp(340))
        // Position cleanly beneath Telegram's profile/header bar
        val topOffset = (resources.displayMetrics.heightPixels * 0.112f).toInt().coerceIn(dp(84), dp(132))

        val params = WindowManager.LayoutParams(
            bannerWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = topOffset
        }
        bannerParams = params

        val contentArea = view.findViewById<View>(R.id.banner_content_area)
        val btnClose = view.findViewById<View>(R.id.btn_banner_close)

        contentArea.setOnClickListener {
            val text = currentBannerText.trim()
            if (text.isBlank()) {
                hideBanner()
                return@setOnClickListener
            }

            val accessibility = TelegramAccessibilityService.getInstance()
            val inserted = if (accessibility != null) {
                accessibility.insertDraftIntoActiveChat(text)
            } else {
                TelegramAccessibilityService.copyToClipboard(this, text)
                false
            }

            if (pendingBubbles.isNotEmpty()) {
                val doneIndex = (totalBubbleCount - pendingBubbles.size).coerceAtLeast(1)
                val nextBubble = pendingBubbles.removeFirst()
                displayBubbleText(nextBubble)
                val msg = if (inserted) {
                    "پیام $doneIndex/$totalBubbleCount در کادر قرار گرفت — بعدی آماده است"
                } else {
                    "پیام $doneIndex/$totalBubbleCount کپی شد — بعدی آماده است"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            } else {
                hideBanner()
                val toastMsg = when {
                    accessibility == null -> "کپی شد (سرویس دسترسی خاموش است)"
                    inserted -> "در کادر تایپ قرار گرفت"
                    else -> "کپی شد — در کادر پیست کنید"
                }
                Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
            }
        }

        btnClose.setOnClickListener {
            pendingBubbles.clear()
            totalBubbleCount = 0
            hideBanner()
        }

        runCatching { windowManager.addView(view, params) }
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun attachDualDock() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_bubble_pair, null)
        view.visibility = if (ConversationStateHolder.isInDirectChatScreen.value) View.VISIBLE else View.GONE
        dockView = view

        val screenWidth = resources.displayMetrics.widthPixels
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth - dp(52)
            y = (resources.displayMetrics.heightPixels * 0.42f).toInt()
        }
        dockParams = params

        val btnGenerate = view.findViewById<FrameLayout>(R.id.btn_bubble_generate)
        val btnImprove = view.findViewById<FrameLayout>(R.id.btn_bubble_improve)

        fun createConnectedTouchListener(onTap: () -> Unit): View.OnTouchListener {
            var initialX = 0
            var initialY = 0
            var startRawX = 0f
            var startRawY = 0f
            var isDragging = false

            return View.OnTouchListener { v, event ->
                val metrics = resources.displayMetrics
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        startRawX = event.rawX
                        startRawY = event.rawY
                        isDragging = false
                        isHoveringTrash = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - startRawX).toInt()
                        val dy = (event.rawY - startRawY).toInt()
                        if (!isDragging && (abs(dx) > dp(8) || abs(dy) > dp(8))) {
                            isDragging = true
                            showTrashTarget()
                        }
                        if (isDragging) {
                            params.x = initialX + dx
                            params.y = (initialY + dy).coerceIn(dp(24), metrics.heightPixels - dp(100))
                            runCatching { windowManager.updateViewLayout(view, params) }

                            val hoveringNow = isPointerOverTrash(event.rawX, event.rawY, metrics.widthPixels, metrics.heightPixels)
                            if (hoveringNow != isHoveringTrash) {
                                isHoveringTrash = hoveringNow
                                updateTrashHighlight(hoveringNow)
                                if (hoveringNow) {
                                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!isDragging) {
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onTap()
                        } else {
                            val dropInTrash = isHoveringTrash
                            hideTrashTarget()
                            if (dropInTrash) {
                                Toast.makeText(this, "دکمه شناور بسته شد", Toast.LENGTH_SHORT).show()
                                stopSelf()
                            } else {
                                // Snap connected dock cleanly to nearest edge
                                val mid = metrics.widthPixels / 2
                                params.x = if (params.x + dp(22) >= mid) {
                                    metrics.widthPixels - dp(50)
                                } else {
                                    dp(6)
                                }
                                runCatching { windowManager.updateViewLayout(view, params) }
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        btnGenerate.setOnTouchListener(createConnectedTouchListener { runInstantGenerate() })
        btnImprove.setOnTouchListener(createConnectedTouchListener { runInstantImprove() })

        runCatching { windowManager.addView(view, params) }
    }

    private fun updateDockVisibility(inChat: Boolean) {
        val dock = dockView ?: return
        if (inChat) {
            if (dock.visibility != View.VISIBLE) {
                dock.alpha = 0f
                dock.visibility = View.VISIBLE
                dock.animate().alpha(1f).setDuration(150).start()
            }
        } else {
            hideBanner()
            trashView?.visibility = View.GONE
            isHoveringTrash = false
            if (dock.visibility == View.VISIBLE) {
                dock.animate().alpha(0f).setDuration(120).withEndAction {
                    dock.visibility = View.GONE
                }.start()
            }
        }
    }

    private fun isPointerOverTrash(rawX: Float, rawY: Float, screenW: Int, screenH: Int): Boolean {
        val centerX = screenW / 2f
        val centerY = screenH - dp(86).toFloat()
        val hitRadius = dp(78).toFloat()
        val dx = rawX - centerX
        val dy = rawY - centerY
        return (dx * dx + dy * dy) <= (hitRadius * hitRadius)
    }

    private fun showTrashTarget() {
        val tv = trashView ?: return
        tv.alpha = 0f
        tv.translationY = dp(24).toFloat()
        tv.visibility = View.VISIBLE
        tv.animate().alpha(1f).translationY(0f).setDuration(150).start()
        updateTrashHighlight(false)
    }

    private fun hideTrashTarget() {
        val tv = trashView ?: return
        tv.animate().alpha(0f).translationY(dp(24).toFloat()).setDuration(130).withEndAction {
            tv.visibility = View.GONE
            isHoveringTrash = false
        }.start()
    }

    private fun updateTrashHighlight(active: Boolean) {
        val tv = trashView ?: return
        val circle = tv.findViewById<View>(R.id.trash_circle)
        circle.setBackgroundResource(
            if (active) R.drawable.bg_overlay_trash_active else R.drawable.bg_overlay_trash_idle
        )
        val scale = if (active) 1.18f else 1f
        circle.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
    }

    private fun runInstantGenerate() {
        if (activeTaskType != null) return
        setLoadingState(TaskType.GENERATE)

        serviceScope.launch {
            val freshSnapshot = TelegramAccessibilityService.getInstance()?.refreshSnapshotNow()
                ?: ConversationStateHolder.activeSnapshot.value

            if (freshSnapshot == null) {
                showErrorBanner("چت تلگرام پیدا نشد. ابتدا یک گفتگو را باز کنید.")
                setLoadingState(null)
                return@launch
            }

            when (val result = repository.generateReplyForSnapshot(freshSnapshot)) {
                is GenerationResult.Success -> {
                    ConversationStateHolder.setDraft(result.text, feedback = null)
                    showResultBanner(text = result.text, feedback = null)
                }
                is GenerationResult.Error -> {
                    ConversationStateHolder.setError(result.messageFa)
                    showErrorBanner(result.messageFa)
                }
            }
            setLoadingState(null)
        }
    }

    private fun runInstantImprove() {
        if (activeTaskType != null) return
        setLoadingState(TaskType.IMPROVE)

        serviceScope.launch {
            val accessibility = TelegramAccessibilityService.getInstance()
            val freshSnapshot = accessibility?.refreshSnapshotNow()
                ?: ConversationStateHolder.activeSnapshot.value

            val userDraft = accessibility?.captureCurrentComposerText()?.takeIf { it.isNotBlank() }
                ?: freshSnapshot?.composerDraft?.takeIf { it.isNotBlank() }
                ?: ""

            if (freshSnapshot == null) {
                showErrorBanner("چت تلگرام پیدا نشد. ابتدا یک گفتگو را باز کنید.")
                setLoadingState(null)
                return@launch
            }

            if (userDraft.isBlank()) {
                showErrorBanner("اول متن خودتان را در کادر تایپ تلگرام بنویسید.")
                setLoadingState(null)
                return@launch
            }

            when (val result = repository.reviewAndImproveDraft(freshSnapshot, userDraft)) {
                is DraftReviewResult.Success -> {
                    val fb = DraftReviewFeedback(result.verdict, result.feedbackFa)
                    ConversationStateHolder.setDraft(result.improvedText, fb)
                    showResultBanner(text = result.improvedText, feedback = fb)
                }
                is DraftReviewResult.Error -> {
                    ConversationStateHolder.setError(result.messageFa)
                    showErrorBanner(result.messageFa)
                }
            }
            setLoadingState(null)
        }
    }

    private fun setLoadingState(task: TaskType?) {
        activeTaskType = task
        val v = dockView ?: return

        val genIcon = v.findViewById<ImageView>(R.id.icon_bubble_generate)
        val genProg = v.findViewById<ProgressBar>(R.id.progress_bubble_generate)
        val impIcon = v.findViewById<ImageView>(R.id.icon_bubble_improve)
        val impProg = v.findViewById<ProgressBar>(R.id.progress_bubble_improve)

        genIcon.visibility = if (task == TaskType.GENERATE) View.INVISIBLE else View.VISIBLE
        genProg.visibility = if (task == TaskType.GENERATE) View.VISIBLE else View.GONE
        impIcon.visibility = if (task == TaskType.IMPROVE) View.INVISIBLE else View.VISIBLE
        impProg.visibility = if (task == TaskType.IMPROVE) View.VISIBLE else View.GONE
    }

    private fun showResultBanner(text: String, @Suppress("UNUSED_PARAMETER") feedback: DraftReviewFeedback?) {
        autoHideBannerJob?.cancel()
        val parts = text.split("|||")
            .map { it.trim() }
            .filter { it.isNotBlank() }

        pendingBubbles.clear()
        if (parts.isEmpty()) return

        totalBubbleCount = parts.size
        val firstBubble = parts.first()
        for (i in 1 until parts.size) {
            pendingBubbles.addLast(parts[i])
        }
        displayBubbleText(firstBubble)
    }

    private fun displayBubbleText(text: String) {
        val v = bannerView ?: return
        currentBannerText = text

        val fbTv = v.findViewById<TextView>(R.id.tv_banner_feedback)
        val textTv = v.findViewById<TextView>(R.id.tv_banner_text)

        // Never clutter the floating banner with extra explanation text on generate or improve
        fbTv.visibility = View.GONE

        textTv.text = text
        textTv.setTextColor(Color.parseColor("#F5F7FA"))

        if (v.visibility != View.VISIBLE) {
            v.alpha = 0f
            v.translationY = -dp(16).toFloat()
            v.visibility = View.VISIBLE
            v.animate().alpha(1f).translationY(0f).setDuration(170).start()
        }
    }

    private fun showErrorBanner(errorMessage: String) {
        autoHideBannerJob?.cancel()
        pendingBubbles.clear()
        totalBubbleCount = 0
        val v = bannerView ?: return
        currentBannerText = ""

        val fbTv = v.findViewById<TextView>(R.id.tv_banner_feedback)
        val textTv = v.findViewById<TextView>(R.id.tv_banner_text)

        fbTv.visibility = View.GONE
        textTv.text = errorMessage
        textTv.setTextColor(Color.parseColor("#FDA4AF"))

        if (v.visibility != View.VISIBLE) {
            v.alpha = 0f
            v.translationY = -dp(16).toFloat()
            v.visibility = View.VISIBLE
            v.animate().alpha(1f).translationY(0f).setDuration(170).start()
        }

        // Auto-dismiss error banner cleanly after 3.5 seconds
        autoHideBannerJob = serviceScope.launch {
            delay(3500L)
            hideBanner()
        }
    }

    private fun hideBanner() {
        autoHideBannerJob?.cancel()
        pendingBubbles.clear()
        totalBubbleCount = 0
        currentBannerText = ""
        val v = bannerView ?: return
        if (v.visibility != View.VISIBLE) return
        v.animate().alpha(0f).translationY(-dp(16).toFloat()).setDuration(140).withEndAction {
            v.visibility = View.GONE
        }.start()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.overlay_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.overlay_channel_desc)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(active: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, FloatingOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_overlay_spark)
            .setContentTitle(getString(R.string.overlay_notif_title))
            .setContentText(
                if (active) getString(R.string.overlay_notif_text_active)
                else getString(R.string.overlay_notif_text_paused)
            )
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(0, "بستن", stopIntent)
            .build()
    }

    private fun updateNotification(active: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(active))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        autoHideBannerJob?.cancel()
        ConversationStateHolder.setOverlayRunning(false)
        dockView?.let { runCatching { windowManager.removeView(it) } }
        trashView?.let { runCatching { windowManager.removeView(it) } }
        bannerView?.let { runCatching { windowManager.removeView(it) } }
        dockView = null
        trashView = null
        bannerView = null
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "negar_overlay_channel"
        private const val NOTIFICATION_ID = 1042
        private const val ACTION_STOP = "com.example.action.STOP_OVERLAY"
        private const val ACTION_TOGGLE_ACTIVE = "com.example.action.TOGGLE_ACTIVE"

        fun start(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
