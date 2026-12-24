package com.example.elderlauncher.ui

import android.app.ActivityManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.elderlauncher.R
import com.example.elderlauncher.core.CrashLogger
import com.example.elderlauncher.core.TtsManager
import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.phone.TelecomHelper
import com.example.elderlauncher.phone.call.CallPreview
import com.example.elderlauncher.phone.call.CallUiMode
import com.example.elderlauncher.phone.call.CallUiState
import com.example.elderlauncher.phone.call.ElderInCallService
import com.google.android.material.imageview.ShapeableImageView

/**
 * 全屏适老化通话界面：作为默认电话应用后接管来电、去电拨号中与通话中全部状态。
 *
 *  - 来电（[CallUiMode.INCOMING]）：大字体联系人姓名 + 上半屏红色「挂断」、
 *    下半屏绿色「接听」两半卡片——接听是老人唯一需要操作的通话内动作，保持超大热区；
 *  - 拨号中（[CallUiMode.DIALING]）：信息区 + 底部正常大小的「免提切换 + 挂断」按钮栏；
 *  - 通话中（[CallUiMode.ACTIVE]）：通话计时 + 同款按钮栏。
 *
 * 去电与通话中的挂断由子女侧主动完成，按钮恢复常规大小即可；老人日常只需
 * 「桌面一键拨打」与「来电一键接听」两个大热区操作。
 *
 * 界面只做展示与按钮转发：接听 / 挂断 / 免提切换都交给 [ElderInCallService]
 * 操作 Telecom Call，本类不接触通话音频与媒体流。
 */
class IncomingCallActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var tickRunnable: Runnable? = null

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            // 真机通话界面必须明确选择接听或挂断，不响应返回键；预览模式保留返回退出，避免测试卡在贴近状态。
            if (mockMode) finish()
        }
    }

    companion object {
        const val EXTRA_NUMBER = "extra_number"
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_AVATAR_SLOT = "extra_avatar_slot"

        /** 去电预览拨号后自动模拟接通的等待时长（毫秒）。 */
        private const val MOCK_DIALING_CONNECT_DELAY_MILLIS = 3000L

        /** 来电预览界面先显示，播报延迟时长（毫秒），避免号码首位数字被吞。 */
        private const val MOCK_ANNOUNCE_DELAY_MILLIS = 600L

        /** 预览贴近保护：整页变暗模拟黑屏，挂断 / 免提仍可操作，保证测试可以退出。 */
        private const val MOCK_PROXIMITY_DIM_ALPHA = 0.35f

        /** 接近锁超时兜底：即使异常路径漏掉 release，系统也会在超时后自动释放，避免屏幕长期无法点亮。 */
        private const val PROXIMITY_LOCK_TIMEOUT_MS = 10 * 60 * 1000L
    }

    /** 本地预览模式：不连接 Telecom，按钮只切换界面状态并关闭页面，不调用真实服务。 */
    private var mockMode = false
    private var mockState: CallUiState? = null
    private var mockSpeakerOn = false
    private var mockRingtone: Ringtone? = null
    private var mockHangupRunnable: Runnable? = null
    private var mockAnnounceRunnable: Runnable? = null

    /** 贴近脸部保护：真机 ACTIVE 同时持有接近锁并注册传感器兜底；预览 ACTIVE 注册真实接近传感器，贴近时整页变暗。 */
    private var proximityWakeLock: PowerManager.WakeLock? = null
    private var proximityNear = false
    private var proximityProtected = false
    private var proximitySensor: Sensor? = null
    private var sensorManager: SensorManager? = null
    private var sensorRegistered = false
    private var proximityFarConfirmed = false

    private val proximitySensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val distance = event.values.firstOrNull() ?: return
            val maxRange = proximitySensor?.maximumRange ?: return
            val far = !proximityIsNear(distance, maxRange)
            // 启动后先忽略一次贴近事件，直到收到远离读数，避免传感器初始上报把界面误判成贴近。
            if (far) proximityFarConfirmed = true
            if (!proximityFarConfirmed) return
            setProximityNear(!far)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** 二进制接近传感器远离时上报最大量程，只有小于量程才判为贴近；避免把远离误判成贴近。 */
    internal fun proximityIsNear(distance: Float, maxRange: Float): Boolean =
        maxRange > 0f && distance < maxRange

    private lateinit var callRoot: View
    private lateinit var tvName: TextView
    private lateinit var tvNumber: TextView
    private lateinit var tvCallState: TextView
    private lateinit var imgAvatar: ShapeableImageView
    private lateinit var btnReject: View
    private lateinit var tvRejectLabel: TextView
    private lateinit var btnAnswer: View
    private lateinit var tvAnswerLabel: TextView
    private lateinit var controlBar: LinearLayout
    private lateinit var btnAudioRoute: TextView
    private lateinit var btnHangup: TextView
    private var resumedOnce = false
    private var focusOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 锁屏 / 息屏状态下也能直接弹出来电界面并点亮屏幕。
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )
        setContentView(R.layout.activity_incoming_call)
        onBackPressedDispatcher.addCallback(this, backCallback)

        mockMode = intent.getBooleanExtra(CallPreview.EXTRA_MOCK_PREVIEW, false)
        val intentNumber = intent.getStringExtra(EXTRA_NUMBER).orEmpty()
        CrashLogger.trace(
            "通话页面 onCreate：预览=$mockMode，号码：${TelecomHelper.maskNumber(intentNumber)}，" +
                "场景=${intent.getIntExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_UNKNOWN)}"
        )

        callRoot = findViewById(R.id.callRoot)
        callRoot.alpha = 1f
        tvName = findViewById(R.id.tvCallerName)
        tvNumber = findViewById(R.id.tvCallerNumber)
        tvCallState = findViewById(R.id.tvCallState)
        imgAvatar = findViewById(R.id.imgCallAvatar)
        btnReject = findViewById(R.id.btnReject)
        tvRejectLabel = findViewById(R.id.tvRejectLabel)
        btnAnswer = findViewById(R.id.btnAnswer)
        tvAnswerLabel = findViewById(R.id.tvAnswerLabel)
        controlBar = findViewById(R.id.callControlBar)
        btnAudioRoute = findViewById(R.id.btnAudioRoute)
        btnHangup = findViewById(R.id.btnHangup)

        btnReject.setOnClickListener {
            CrashLogger.trace("页面挂断按钮（上半卡）点击：预览=$mockMode")
            if (mockMode) {
                finish()
            } else {
                ElderInCallService.rejectCurrent()
                finish()
            }
        }
        btnHangup.setOnClickListener {
            CrashLogger.trace("页面挂断按钮（底部栏）点击：预览=$mockMode")
            if (mockMode) {
                finish()
            } else {
                ElderInCallService.rejectCurrent()
                finish()
            }
        }
        btnAudioRoute.setOnClickListener {
            CrashLogger.trace("页面免提按钮点击：预览=$mockMode")
            if (mockMode) {
                mockSpeakerOn = !mockSpeakerOn
                renderAudioRoute(mockSpeakerOn)
            } else {
                ElderInCallService.toggleSpeakerRoute()?.let { renderAudioRoute(it) }
            }
        }
        btnAnswer.setOnClickListener {
            CrashLogger.trace("页面接听按钮点击：预览=$mockMode")
            if (mockMode) {
                answerMockCall()
            } else {
                btnAnswer.isClickable = false
                ElderInCallService.answerCurrent()
                // 接通后由 ElderInCallService 收到 STATE_ACTIVE 切到「通话中」按钮栏；
                // 这里先禁点，防止状态回调到达前的重复点击。
            }
        }

        // 初始化与 singleTop 复用统一走「先清状态、再分配模式」，避免预览任务污染真实来电。
        resetCallUiState()
        if (intent.getBooleanExtra(CallPreview.EXTRA_MOCK_PREVIEW, false)) {
            enterPreview(intent)
        } else {
            mockMode = false
            // 注册并立即按 Telecom 最新状态渲染（包含服务已先于 Activity 收到状态变化的情况）
            ElderInCallService.onUiReady(this)
        }
    }

    /**
     * 清空上一轮（尤其是通话预览）的异步任务与界面残留状态。
     * onCreate 与 onNewIntent 复用实例前都必须无条件调用：真实来电到来时若仍留着
     * 预览的 mockMode / 自动接通任务 / 铃声 / 播报 / 接听禁点 / 贴近变暗，按钮会走预览分支，
     * 出现「按了接听却只关页面」或「预览播报压过通话声音」的问题。
     *
     * 这里绝不调用 TtsManager.stopSpeaking()：TTS 是全局单例，真机来电播报由
     * ElderInCallService 延迟 600ms 触发，低端机建页/复用恰好可能落在该窗口内；
     * 即使上一轮是预览，服务侧 speak() 使用 QUEUE_FLUSH 也会自然打断预览播报。
     * 仅预览内部动作（点接听、预览退出）才通过 stopMockCallAudio 停 TTS。
     */
    private fun resetCallUiState() {
        stopTimer()
        mockHangupRunnable?.let(handler::removeCallbacks)
        mockHangupRunnable = null
        stopMockRingtone()
        stopMockAnnounce()
        mockState = null
        mockSpeakerOn = false
        btnAnswer.isClickable = true
        applyProximityProtection(false)
        setProximityNear(false)
        callRoot.alpha = 1f
    }

    /** 进入通话预览：按场景构造本地状态直接渲染，不向 InCallService 注册、不触发真实通话。 */
    private fun enterPreview(source: Intent) {
        mockMode = true
        val scenario = source.getIntExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_UNKNOWN)
        val previewMode = source.getIntExtra(CallPreview.EXTRA_MOCK_MODE, CallUiMode.INCOMING)
        val contact = LocalContacts.get(this, CallPreview.CONTACT_SLOT)
        mockState = CallPreview.incomingState(scenario, contact?.name, contact?.phone, previewMode)
        renderCall(mockState!!)
        if (mockState!!.mode == CallUiMode.INCOMING) {
            startMockIncomingAudio(mockState!!)
        } else if (mockState!!.mode == CallUiMode.DIALING) {
            scheduleMockConnect()
        }
    }

    /** 预览模式下的「接听」：本地把来电状态切到通话中，不调用 Telecom answer；接通后默认免提开启。 */
    private fun answerMockCall() {
        val base = mockState ?: return
        mockState = base.copy(
            mode = CallUiMode.ACTIVE,
            startedAtMillis = SystemClock.elapsedRealtime()
        )
        btnAnswer.isClickable = false
        stopMockCallAudio()
        mockSpeakerOn = true
        renderCall(mockState!!)
    }

    /** 预览来电：循环系统默认铃声；界面先显示，短暂延迟后再播报，避免号码首字被语音启动吞掉。 */
    private fun startMockIncomingAudio(state: CallUiState) {
        if (state.mode != CallUiMode.INCOMING) return
        stopMockRingtone()
        stopMockAnnounce()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            mockRingtone = RingtoneManager.getRingtone(applicationContext, uri)
            mockRingtone?.play()
        } catch (e: Exception) {
            mockRingtone = null
        }
        val text = incomingAnnounce(state)
        val announce = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            TtsManager.speakNow(applicationContext, text)
        }
        mockAnnounceRunnable = announce
        handler.postDelayed(announce, MOCK_ANNOUNCE_DELAY_MILLIS)
    }

    private fun stopMockAnnounce() {
        mockAnnounceRunnable?.let { handler.removeCallbacks(it) }
        mockAnnounceRunnable = null
    }

    /** 真机 / 预览共用的来电播报文案：有姓名念姓名；陌生来电念号码；都没有才提示有人来电。 */
    internal fun incomingAnnounce(state: CallUiState): String = when {
        !state.name.isNullOrBlank() -> "${state.name} 打来电话，请接听"
        state.number.isNotBlank() -> "${state.number} 打来电话，请接听"
        else -> "有人来电，请接听"
    }

    /** 停止预览铃声、待播报任务与正在播报的 TTS，避免残留语音压过通话声音。 */
    private fun stopMockCallAudio() {
        stopMockRingtone()
        stopMockAnnounce()
        TtsManager.stopSpeaking()
    }

    /** 去电预览：拨号几秒后自动模拟接通，进入通话中界面；不连接真实 Telecom。 */
    private fun scheduleMockConnect() {
        mockHangupRunnable?.let { handler.removeCallbacks(it) }
        val base = mockState ?: return
        val connect = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            mockState = base.copy(
                mode = CallUiMode.ACTIVE,
                startedAtMillis = SystemClock.elapsedRealtime()
            )
            mockSpeakerOn = true
            renderCall(mockState!!)
        }
        mockHangupRunnable = connect
        handler.postDelayed(connect, MOCK_DIALING_CONNECT_DELAY_MILLIS)
    }

    private fun stopMockRingtone() {
        try {
            mockRingtone?.stop()
        } catch (_: Exception) {
        }
        mockRingtone = null
    }

    /** 由 ElderInCallService 在 Telecom 状态变化时调用，始终运行在主线程。 */
    internal fun renderCall(state: CallUiState) {
        if (isFinishing || isDestroyed) {
            CrashLogger.trace("renderCall 跳过：页面已结束或销毁，mode=${state.mode}")
            return
        }
        val effective = if (state.mode != CallUiMode.UNKNOWN) state else stateFromIntent()
        CrashLogger.trace(
            "通话页面 renderCall：mode=${effective.mode}，号码：${TelecomHelper.maskNumber(effective.number)}，" +
                "预览=$mockMode"
        )

        val name = effective.name?.takeIf { it.isNotBlank() }
        val hasNumber = effective.number.isNotBlank()
        val hasAvatar = renderAvatar(effective.avatarSlot)
        tvName.text = name.orEmpty()
        tvName.visibility = if (name != null) View.VISIBLE else View.GONE
        tvNumber.text = effective.number
        // 有头像的联系人重点展示头像：来电、去电拨号中、通话中都不再显示号码；
        // 陌生来电无头像、无姓名时，号码作为主信息放大加粗显示。预览与真机走同一套规则。
        val hideNumberWithAvatar = hasAvatar
        tvNumber.visibility = if (hasNumber && !hideNumberWithAvatar) View.VISIBLE else View.GONE
        tvNumber.setTypeface(
            tvNumber.typeface,
            if (name == null && hasNumber) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
        )

        when (effective.mode) {
            CallUiMode.INCOMING -> {
                // 有头像联系人重点展示头像，隐藏「来电」状态文字；其余来电场景保留白色状态文字。
                if (hasAvatar) {
                    tvCallState.visibility = View.GONE
                } else {
                    tvCallState.visibility = View.VISIBLE
                    tvCallState.text = getString(R.string.call_state_incoming)
                    tvCallState.setTextColor(ContextCompat.getColor(this, android.R.color.white))
                }
                showBigButtons()
                stopTimer()
            }
            CallUiMode.DIALING -> {
                tvCallState.visibility = View.VISIBLE
                tvCallState.text = getString(R.string.call_state_dialing)
                tvCallState.setTextColor(ContextCompat.getColor(this, android.R.color.white))
                showControlBar()
                stopTimer()
            }
            CallUiMode.ACTIVE -> {
                tvCallState.visibility = View.VISIBLE
                tvCallState.setTextColor(ContextCompat.getColor(this, R.color.callStateBlue))
                showControlBar()
                startTimer(effective)
            }
            else -> {
                tvCallState.visibility = View.VISIBLE
                tvCallState.text = getString(R.string.call_state_incoming)
                tvCallState.setTextColor(ContextCompat.getColor(this, android.R.color.white))
                showControlBar()
                stopTimer()
            }
        }
        renderAudioRoute(if (mockMode) mockSpeakerOn else ElderInCallService.speakerOn)

        // 只有接通后的通话中启用贴近保护；振铃、拨号等待保持亮屏且按钮可用。
        applyProximityProtection(effective.mode == CallUiMode.ACTIVE)
    }

    /** 接通后启用 / 释放贴近保护；真机同时持有接近锁并注册传感器兜底，预览注册真实接近传感器并用整页变暗模拟黑屏。 */
    private fun applyProximityProtection(enabled: Boolean) {
        if (enabled && !proximityProtected) {
            proximityProtected = true
            acquireProximityLock()
            registerProximitySensor()
        } else if (!enabled && proximityProtected) {
            proximityProtected = false
            unregisterProximitySensor()
            releaseProximityLock()
            setProximityNear(false)
        }
    }

    private fun acquireProximityLock() {
        if (proximityWakeLock != null) return
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            proximityWakeLock = pm.newWakeLock(
                PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                "ElderLauncher:CallProximity"
            ).apply {
                // 关闭引用计数：本锁只由本页持有，续期应当是「刷新超时」而非叠加引用。
                // 默认引用计数下每分钟 acquire 一次会累积引用，挂断只 release 一次，
                // 残留引用各自带 10 分钟超时，导致挂断后手靠近传感器屏幕仍被关闭。
                setReferenceCounted(false)
            }
            proximityWakeLock?.acquire(PROXIMITY_LOCK_TIMEOUT_MS)
        } catch (e: Exception) {
            proximityWakeLock = null
        }
    }

    /** 长通话每分钟续期一次接近锁，避免超时后贴近保护提前失效。 */
    private fun renewProximityLock() {
        val lock = proximityWakeLock ?: return
        try {
            // 非引用计数模式下重复 acquire 只刷新超时；这里不判断是否仍持有，
            // 以便上一次超时已自动释放时也能重新获取，长通话中途不会静默失去贴近保护。
            lock.acquire(PROXIMITY_LOCK_TIMEOUT_MS)
        } catch (_: Exception) {
        }
    }

    private fun releaseProximityLock() {
        try {
            if (proximityWakeLock?.isHeld == true) proximityWakeLock?.release()
        } catch (_: Exception) {
        }
        proximityWakeLock = null
    }

    private fun registerProximitySensor() {
        if (sensorRegistered) return
        proximityFarConfirmed = false
        sensorManager = getSystemService(SENSOR_SERVICE) as? SensorManager
        proximitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        if (proximitySensor == null) return
        sensorManager?.registerListener(
            proximitySensorListener,
            proximitySensor,
            SensorManager.SENSOR_DELAY_UI
        )
        sensorRegistered = true
    }

    private fun unregisterProximitySensor() {
        if (sensorRegistered) {
            sensorManager?.unregisterListener(proximitySensorListener)
        }
        sensorRegistered = false
        proximitySensor = null
        sensorManager = null
    }

    /** 测试入口：由预览场景直接驱动贴近 / 远离；真机与预览都走同一套按钮禁用与恢复逻辑。 */
    internal fun setMockProximityNear(near: Boolean) {
        setProximityNear(near)
    }

    private fun setProximityNear(near: Boolean) {
        if (proximityNear == near) return
        proximityNear = near
        val enabled = !near
        btnHangup.isEnabled = enabled
        btnAudioRoute.isEnabled = enabled
        btnHangup.alpha = if (enabled) 1f else 0.45f
        btnAudioRoute.alpha = if (enabled) 1f else 0.45f
        // 预览用整页变暗模拟黑屏；真机由接近锁黑屏，并在传感器回调用同一状态禁用挂断 / 免提触摸。
        if (mockMode) {
            callRoot.alpha = if (near) MOCK_PROXIMITY_DIM_ALPHA else 1f
        } else {
            callRoot.alpha = if (near) 0.35f else 1f
        }
    }

    /** 有头像时显示照片；无头像联系人或陌生来电都隐藏头像占位图。返回头像是否成功加载。 */
    private fun renderAvatar(avatarSlot: Int): Boolean {
        val avatar = if (avatarSlot >= 0) LocalContacts.loadAvatar(this, avatarSlot) else null
        if (avatar != null) {
            imgAvatar.visibility = View.VISIBLE
            imgAvatar.imageTintList = null
            imgAvatar.setImageBitmap(avatar)
            return true
        }
        imgAvatar.visibility = View.GONE
        imgAvatar.setImageBitmap(null)
        return false
    }

    /** 由 ElderInCallService 在音频路由变化时调用（主线程已保证）。 */
    internal fun renderAudioRoute(speakerOn: Boolean) {
        if (isFinishing || isDestroyed) return
        btnAudioRoute.text = getString(
            if (speakerOn) R.string.call_audio_speaker_on else R.string.call_audio_speaker_off
        )
        // 免提开启时文字用通话状态同款蓝色；关闭保持中性浅色。
        val textColor = ContextCompat.getColor(
            this, if (speakerOn) R.color.callStateBlue else R.color.colorOnSurface
        )
        btnAudioRoute.setTextColor(textColor)
    }

    /** 来电：上半红「挂断」+ 下半绿「接听」两半卡片，老人超大热区操作。 */
    private fun showBigButtons() {
        btnReject.visibility = View.VISIBLE
        btnReject.isClickable = true
        btnReject.setBackgroundColor(ContextCompat.getColor(this, R.color.callRejectRed))
        tvRejectLabel.visibility = View.VISIBLE
        tvRejectLabel.text = getString(R.string.call_action_reject)
        btnAnswer.visibility = View.VISIBLE
        btnAnswer.isClickable = true
        tvAnswerLabel.text = getString(R.string.call_action_answer)
        controlBar.visibility = View.GONE
    }

    /** 去电拨号中 / 通话中：绿色接听卡片收起，上半区转为深色信息区，底部显示按钮栏。 */
    private fun showControlBar() {
        btnReject.visibility = View.VISIBLE
        btnReject.isClickable = false
        btnReject.setBackgroundColor(ContextCompat.getColor(this, R.color.colorBackground))
        tvRejectLabel.visibility = View.GONE
        btnAnswer.visibility = View.GONE
        btnAnswer.isClickable = false
        controlBar.visibility = View.VISIBLE
    }

    private fun startTimer(state: CallUiState) {
        stopTimer()
        var tickCount = 0
        val tick = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                tvCallState.text = getString(R.string.call_state_active) +
                    " " + state.formatElapsed(SystemClock.elapsedRealtime())
                if (tickCount++ % 60 == 0) renewProximityLock()
                handler.postDelayed(this, 1000)
            }
        }
        tickRunnable = tick
        tick.run()
    }

    private fun stopTimer() {
        tickRunnable?.let(handler::removeCallbacks)
        tickRunnable = null
    }

    /** 记录当前前台应用包名；Android 新版普通应用可能只能读到自身，失败时记录未知。 */
    private fun foregroundPackageName(): String = try {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val running = am.runningAppProcesses?.firstOrNull {
            it.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        }
        running?.processName ?: "未知/受系统限制"
    } catch (e: Exception) {
        "读取失败：${e.javaClass.simpleName}"
    }

    /** 服务状态未同步时的兜底：从启动 intent 还原基本来电信息。 */
    private fun stateFromIntent(): CallUiState = CallUiState(
        mode = CallUiMode.INCOMING,
        number = intent.getStringExtra(EXTRA_NUMBER).orEmpty(),
        name = intent.getStringExtra(EXTRA_NAME),
        avatarSlot = intent.getIntExtra(EXTRA_AVATAR_SLOT, -1)
    )

    /** singleTop 复用实例时先清干净预览态，再按新 intent 分流真机 / 预览。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val isPreview = intent.getBooleanExtra(CallPreview.EXTRA_MOCK_PREVIEW, false)
        CrashLogger.trace("通话页面 onNewIntent：预览=$isPreview")
        resetCallUiState()
        if (isPreview) {
            enterPreview(intent)
        } else {
            mockMode = false
            ElderInCallService.onUiReady(this)
        }
    }

    override fun onResume() {
        super.onResume()
        resumedOnce = true
        CrashLogger.trace(
            "通话页面 onResume：获得交互状态，预览=$mockMode，taskId=$taskId，" +
                "hasFocus=${hasWindowFocus()}，前台包名=${foregroundPackageName()}"
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) focusOnce = true
        CrashLogger.trace(
            "通话页面焦点变化：hasFocus=$hasFocus，曾获焦点=$focusOnce，" +
                "taskId=$taskId，前台包名=${foregroundPackageName()}"
        )
    }

    override fun onStart() {
        super.onStart()
        CrashLogger.trace(
            "通话页面 onStart：开始可见，预览=$mockMode，taskId=$taskId，" +
                "已进入过 onResume=$resumedOnce，曾获焦点=$focusOnce，前台包名=${foregroundPackageName()}"
        )
        if (proximityProtected) registerProximitySensor()
    }

    override fun onStop() {
        CrashLogger.trace(
            "通话页面 onStop：离开前台，预览=$mockMode，taskId=$taskId，" +
                "已进入过 onResume=$resumedOnce，曾获焦点=$focusOnce，前台包名=${foregroundPackageName()}"
        )
        super.onStop()
        unregisterProximitySensor()
    }

    override fun onDestroy() {
        CrashLogger.trace(
            "通话页面 onDestroy：销毁，预览=$mockMode，taskId=$taskId，" +
                "已进入过 onResume=$resumedOnce，曾获焦点=$focusOnce"
        )
        stopTimer()
        mockHangupRunnable?.let { handler.removeCallbacks(it) }
        stopMockAnnounce()
        // 仅预览模式才停全局 TTS：真机来电期间旋转屏幕/重建 Activity 时，
        // 若停掉服务侧正在播报的姓名，服务不会重播（incomingAnnounced 已置位）。
        if (mockMode) {
            stopMockCallAudio()
        } else {
            stopMockRingtone()
        }
        proximityProtected = false
        unregisterProximitySensor()
        releaseProximityLock()
        if (ElderInCallService.activityRef?.get() === this) {
            ElderInCallService.activityRef = null
        }
        super.onDestroy()
    }
}
