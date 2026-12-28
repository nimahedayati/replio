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
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.example.MainActivity
import com.example.NegarApplication
import com.example.R
import com.example.data.model.DraftReviewFeedback
import com.example.data.model.DraftReviewResult
import com.example.data.model.DraftReviewVerdict
import com.example.data.model.GenerationResult
import com.example.data.model.QuickRefinements
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Foreground Service managing the draggable floating bubble and minimal expandable
 * Persian AI reply panel over Telegram. Supports generating replies, refining them,
 * and reviewing/improving the user's own typed draft with tone/vibe warnings.
 * Never auto-sends any message.
 */
class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var bubbleView: View? = null
    private var panelView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var isPanelExpanded = false

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = applicationContext as NegarApplication
    private val repository get() = app.container.repository

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        createNotificationChannel()
        startForegroundSafely(ConversationStateHolder.isAssistantActive.value)
        attachBubble()
        attachPanelHidden()
        observeSharedState()
        ConversationStateHolder.setOverlayRunning(true)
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

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun attachBubble() {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_bubble, null)
        bubbleView = view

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
            x = screenWidth - dp(68)
            y = dp(240)
        }
        bubbleParams = params

        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    params.x = initialX + dx
                    params.y = (initialY + dy).coerceIn(dp(24), resources.displayMetrics.heightPixels - dp(120))
                    runCatching { windowManager.updateViewLayout(view, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        togglePanel()
                    } else {
                        val mid = resources.displayMetrics.widthPixels / 2
                        params.x = if (params.x + dp(28) >= mid) {
                            resources.displayMetrics.widthPixels - dp(64)
                        } else {
                            dp(8)
                        }
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }
                else -> false
            }
        }

        runCatching { windowManager.addView(view, params) }
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun attachPanelHidden() {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_panel, null)
        view.visibility = View.GONE
        panelView = view

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            y = dp(110)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        panelParams = params

        val btnClose = view.findViewById<TextView>(R.id.btn_close_panel)
        val btnToggleActive = view.findViewById<TextView>(R.id.btn_toggle_active)
        val btnGenerate = view.findViewById<TextView>(R.id.btn_generate)
        val btnImproveDraft = view.findViewById<TextView>(R.id.btn_improve_draft)
        val btnInsert = view.findViewById<TextView>(R.id.btn_insert)
        val btnCopy = view.findViewById<TextView>(R.id.btn_copy)
        val btnApplyRefine = view.findViewById<TextView>(R.id.btn_apply_refine)
        val customRefineRow = view.findViewById<LinearLayout>(R.id.custom_refine_row)
        val etRefine = view.findViewById<EditText>(R.id.et_custom_refine)
        val chipContainer = view.findViewById<LinearLayout>(R.id.refine_chips_container)
        val bodyTypeface = runCatching {
            ResourcesCompat.getFont(this, R.font.estedad)
        }.getOrNull()

        etRefine.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                setPanelFocusable(true)
                v.requestFocus()
            }
            false
        }

        btnClose.setOnClickListener {
            customRefineRow.visibility = View.GONE
            setPanelFocusable(false)
            collapsePanel()
        }

        btnToggleActive.setOnClickListener {
            val active = ConversationStateHolder.toggleAssistantActive()
            updateNotification(active)
        }

        btnGenerate.setOnClickListener {
            setPanelFocusable(false)
            triggerGeneration(refineInstruction = null)
        }

        btnImproveDraft.setOnClickListener {
            setPanelFocusable(false)
            triggerImproveUserDraft()
        }

        btnApplyRefine.setOnClickListener {
            val instruction = etRefine.text?.toString()?.trim().orEmpty()
            if (instruction.isBlank()) {
                Toast.makeText(this, "لطفاً دستور اصلاح را بنویسید", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            setPanelFocusable(false)
            triggerGeneration(refineInstruction = instruction)
            etRefine.setText("")
            customRefineRow.visibility = View.GONE
        }

        btnInsert.setOnClickListener {
            val draft = ConversationStateHolder.currentDraft.value.trim()
            if (draft.isBlank()) {
                Toast.makeText(this, "هنوز پیش‌نویسی تولید نشده است", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            setPanelFocusable(false)
            collapsePanel()
            val accessibility = TelegramAccessibilityService.getInstance()
            if (accessibility != null) {
                val inserted = accessibility.insertDraftIntoActiveChat(draft)
                val msg = if (inserted) {
                    "در کادر تایپ قرار گرفت (بدون ارسال)"
                } else {
                    "در حافظه کپی شد — در تلگرام پیست کنید"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            } else {
                TelegramAccessibilityService.copyToClipboard(this, draft)
                Toast.makeText(this, "سرویس دسترسی غیرفعال است؛ متن کپی شد", Toast.LENGTH_SHORT).show()
            }
        }

        btnCopy.setOnClickListener {
            val draft = ConversationStateHolder.currentDraft.value.trim()
            if (draft.isNotBlank()) {
                TelegramAccessibilityService.copyToClipboard(this, draft)
                Toast.makeText(this, "پاسخ کپی شد", Toast.LENGTH_SHORT).show()
            }
        }

        QuickRefinements.all.take(3).forEach { chipOption ->
            val chip = TextView(this).apply {
                text = chipOption.labelFa
                textSize = 11f
                typeface = bodyTypeface
                setTextColor(Color.parseColor("#CBD5E1"))
                setBackgroundResource(R.drawable.bg_overlay_chip)
                setPadding(dp(11), dp(6), dp(11), dp(6))
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(32)
                ).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    setPanelFocusable(false)
                    triggerGeneration(refineInstruction = chipOption.instruction)
                }
            }
            chipContainer.addView(chip)
        }

        val customToggleChip = TextView(this).apply {
            text = "سفارشی..."
            textSize = 11f
            typeface = bodyTypeface
            setTextColor(Color.parseColor("#22D3EE"))
            setBackgroundResource(R.drawable.bg_overlay_chip)
            setPadding(dp(11), dp(6), dp(11), dp(6))
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(32)
            )
            setOnClickListener {
                val willShow = customRefineRow.visibility != View.VISIBLE
                customRefineRow.visibility = if (willShow) View.VISIBLE else View.GONE
                if (!willShow) setPanelFocusable(false)
            }
        }
        chipContainer.addView(customToggleChip)

        runCatching { windowManager.addView(view, params) }
    }

    private fun triggerGeneration(refineInstruction: String?) {
        if (ConversationStateHolder.isGenerating.value) return
        val previousDraft = ConversationStateHolder.currentDraft.value.takeIf { it.isNotBlank() }

        serviceScope.launch {
            ConversationStateHolder.setGenerating(true)
            ConversationStateHolder.setError(null)
            ConversationStateHolder.clearReviewFeedback()

            // Fresh lightweight read so brand-new messages aren't missed
            val freshSnapshot = TelegramAccessibilityService.getInstance()?.refreshSnapshotNow()
                ?: ConversationStateHolder.activeSnapshot.value

            if (freshSnapshot == null) {
                ConversationStateHolder.setError("ابتدا یک چت در تلگرام باز کنید.")
                ConversationStateHolder.setGenerating(false)
                return@launch
            }

            when (
                val result = repository.generateReplyForSnapshot(
                    snapshot = freshSnapshot,
                    previousDraft = if (!refineInstruction.isNullOrBlank()) previousDraft else null,
                    refineInstruction = refineInstruction
                )
            ) {
                is GenerationResult.Success -> ConversationStateHolder.setDraft(result.text, feedback = null)
                is GenerationResult.Error -> ConversationStateHolder.setError(result.messageFa)
            }
            ConversationStateHolder.setGenerating(false)
        }
    }

    private fun triggerImproveUserDraft() {
        if (ConversationStateHolder.isGenerating.value) return

        serviceScope.launch {
            ConversationStateHolder.setGenerating(true)
            ConversationStateHolder.setError(null)

            val accessibility = TelegramAccessibilityService.getInstance()
            val freshSnapshot = accessibility?.refreshSnapshotNow()
                ?: ConversationStateHolder.activeSnapshot.value

            val userDraft = accessibility?.captureCurrentComposerText()?.takeIf { it.isNotBlank() }
                ?: freshSnapshot?.composerDraft?.takeIf { it.isNotBlank() }
                ?: ""

            if (freshSnapshot == null) {
                ConversationStateHolder.setError("ابتدا یک چت در تلگرام باز کنید.")
                ConversationStateHolder.setGenerating(false)
                return@launch
            }

            if (userDraft.isBlank()) {
                ConversationStateHolder.setError("اول متن خودتان را در کادر تایپ تلگرام بنویسید.")
                ConversationStateHolder.setGenerating(false)
                return@launch
            }

            when (val result = repository.reviewAndImproveDraft(freshSnapshot, userDraft)) {
                is DraftReviewResult.Success -> {
                    ConversationStateHolder.setDraft(
                        draft = result.improvedText,
                        feedback = DraftReviewFeedback(
                            verdict = result.verdict,
                            messageFa = result.feedbackFa
                        )
                    )
                }
                is DraftReviewResult.Error -> ConversationStateHolder.setError(result.messageFa)
            }
            ConversationStateHolder.setGenerating(false)
        }
    }

    private fun observeSharedState() {
        serviceScope.launch {
            ConversationStateHolder.isAssistantActive.collectLatest { active ->
                updateBubbleVisual(active)
                panelView?.let { v ->
                    val statusDot = v.findViewById<View>(R.id.panel_status_dot)
                    val toggle = v.findViewById<TextView>(R.id.btn_toggle_active)
                    if (active) {
                        statusDot.alpha = 1f
                        toggle.text = "فعال"
                        toggle.setTextColor(Color.parseColor("#22D3EE"))
                    } else {
                        statusDot.alpha = 0.3f
                        toggle.text = "متوقف"
                        toggle.setTextColor(Color.parseColor("#94A3B8"))
                    }
                }
            }
        }

        serviceScope.launch {
            ConversationStateHolder.activeSnapshot.collectLatest { snapshot ->
                panelView?.let { v ->
                    val nameTv = v.findViewById<TextView>(R.id.tv_contact_name)
                    nameTv.text = snapshot?.contactName ?: "Replio"
                }
            }
        }

        serviceScope.launch {
            ConversationStateHolder.reviewFeedback.collectLatest { feedback ->
                panelView?.let { v ->
                    val tv = v.findViewById<TextView>(R.id.tv_review_feedback)
                    if (feedback == null) {
                        tv.visibility = View.GONE
                    } else {
                        val (prefix, bgRes, colorHex) = when (feedback.verdict) {
                            DraftReviewVerdict.CAUTION -> Triple("⚠ ", R.drawable.bg_overlay_feedback_warn, "#FDE68A")
                            DraftReviewVerdict.GOOD -> Triple("✓ ", R.drawable.bg_overlay_feedback_ok, "#A7F3D0")
                            DraftReviewVerdict.IMPROVE -> Triple("✦ ", R.drawable.bg_overlay_btn_review, "#BAE6FD")
                        }
                        tv.text = "$prefix${feedback.messageFa}"
                        tv.setBackgroundResource(bgRes)
                        tv.setTextColor(Color.parseColor(colorHex))
                        tv.visibility = View.VISIBLE
                    }
                }
            }
        }

        serviceScope.launch {
            ConversationStateHolder.currentDraft.collectLatest { draft ->
                panelView?.let { v ->
                    val draftTv = v.findViewById<TextView>(R.id.tv_draft_output)
                    draftTv.text = if (draft.isNotBlank()) {
                        draft
                    } else {
                        "آماده تولید یا بررسی متن..."
                    }
                }
            }
        }

        serviceScope.launch {
            ConversationStateHolder.isGenerating.collectLatest { loading ->
                panelView?.let { v ->
                    val progress = v.findViewById<ProgressBar>(R.id.progress_generating)
                    val genBtn = v.findViewById<TextView>(R.id.btn_generate)
                    val improveBtn = v.findViewById<TextView>(R.id.btn_improve_draft)
                    progress.visibility = if (loading) View.VISIBLE else View.GONE
                    genBtn.isEnabled = !loading
                    improveBtn.isEnabled = !loading
                    genBtn.alpha = if (loading) 0.6f else 1f
                    improveBtn.alpha = if (loading) 0.6f else 1f
                }
            }
        }

        serviceScope.launch {
            ConversationStateHolder.errorMessage.collectLatest { err ->
                panelView?.let { v ->
                    val tv = v.findViewById<TextView>(R.id.tv_error)
                    if (err.isNullOrBlank()) {
                        tv.visibility = View.GONE
                    } else {
                        tv.text = err
                        tv.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun updateBubbleVisual(active: Boolean) {
        val v = bubbleView ?: return
        val bg = v.findViewById<View>(R.id.bubble_bg)
        val dot = v.findViewById<View>(R.id.bubble_status_dot)
        bg.setBackgroundResource(
            if (active) R.drawable.bg_overlay_bubble_active else R.drawable.bg_overlay_bubble_paused
        )
        dot.alpha = if (active) 1f else 0.35f
    }

    private fun togglePanel() {
        if (isPanelExpanded) collapsePanel() else expandPanel()
    }

    private fun expandPanel() {
        panelView?.visibility = View.VISIBLE
        isPanelExpanded = true
        // Lightly refresh active chat name when opening overlay
        serviceScope.launch {
            TelegramAccessibilityService.getInstance()?.refreshSnapshotNow()
        }
    }

    private fun collapsePanel() {
        setPanelFocusable(false)
        panelView?.visibility = View.GONE
        isPanelExpanded = false
    }

    private fun setPanelFocusable(focusable: Boolean) {
        val view = panelView ?: return
        val params = panelParams ?: return
        val newFlags = if (focusable) {
            (params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv())
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (newFlags != params.flags) {
            params.flags = newFlags
            runCatching { windowManager.updateViewLayout(view, params) }
        }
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
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingOverlayService::class.java).setAction(ACTION_TOGGLE_ACTIVE),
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
            .addAction(0, if (active) "توقف" else "فعال‌سازی", toggleIntent)
            .addAction(0, "بستن", stopIntent)
            .build()
    }

    private fun updateNotification(active: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(active))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        ConversationStateHolder.setOverlayRunning(false)
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        panelView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        panelView = null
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
