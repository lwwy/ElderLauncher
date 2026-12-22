package com.example.elderlauncher.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.phone.call.CallUiMode
import com.example.elderlauncher.phone.call.CallUiState
import com.example.elderlauncher.phone.call.ElderInCallService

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
            // 通话界面必须明确选择接听或挂断，不响应返回键，避免老人误触退出后无界面可挂断。
        }
    }

    companion object {
        const val EXTRA_NUMBER = "extra_number"
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_AVATAR_SLOT = "extra_avatar_slot"
    }

    private lateinit var tvName: TextView
    private lateinit var tvNumber: TextView
    private lateinit var tvCallState: TextView
    private lateinit var btnReject: View
    private lateinit var tvRejectLabel: TextView
    private lateinit var btnAnswer: View
    private lateinit var tvAnswerLabel: TextView
    private lateinit var controlBar: LinearLayout
    private lateinit var btnAudioRoute: TextView
    private lateinit var btnHangup: TextView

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

        tvName = findViewById(R.id.tvCallerName)
        tvNumber = findViewById(R.id.tvCallerNumber)
        tvCallState = findViewById(R.id.tvCallState)
        btnReject = findViewById(R.id.btnReject)
        tvRejectLabel = findViewById(R.id.tvRejectLabel)
        btnAnswer = findViewById(R.id.btnAnswer)
        tvAnswerLabel = findViewById(R.id.tvAnswerLabel)
        controlBar = findViewById(R.id.callControlBar)
        btnAudioRoute = findViewById(R.id.btnAudioRoute)
        btnHangup = findViewById(R.id.btnHangup)

        btnReject.setOnClickListener {
            ElderInCallService.rejectCurrent()
            finish()
        }
        btnHangup.setOnClickListener {
            ElderInCallService.rejectCurrent()
            finish()
        }
        btnAudioRoute.setOnClickListener {
            ElderInCallService.toggleSpeakerRoute()?.let { renderAudioRoute(it) }
        }
        btnAnswer.setOnClickListener {
            btnAnswer.isClickable = false
            ElderInCallService.answerCurrent()
            // 接通后由 ElderInCallService 收到 STATE_ACTIVE 切到「通话中」按钮栏；
            // 这里先禁点，防止状态回调到达前的重复点击。
        }

        // 注册并立即按 Telecom 最新状态渲染（包含服务已先于 Activity 收到状态变化的情况）
        ElderInCallService.onUiReady(this)
    }

    /** 由 ElderInCallService 在 Telecom 状态变化时调用，始终运行在主线程。 */
    internal fun renderCall(state: CallUiState) {
        if (isFinishing || isDestroyed) return
        val effective = if (state.mode != CallUiMode.UNKNOWN) state else stateFromIntent()

        val name = effective.name?.takeIf { it.isNotBlank() }
        tvName.text = name ?: getString(
            if (effective.mode == CallUiMode.INCOMING) R.string.caller_unknown
            else R.string.caller_unknown_number
        )
        tvNumber.text = effective.number.ifBlank { getString(R.string.caller_unknown_number) }

        when (effective.mode) {
            CallUiMode.INCOMING -> {
                tvCallState.text = getString(R.string.call_state_incoming)
                showBigButtons()
                stopTimer()
            }
            CallUiMode.DIALING -> {
                tvCallState.text = getString(R.string.call_state_dialing)
                showControlBar()
                stopTimer()
            }
            CallUiMode.ACTIVE -> {
                showControlBar()
                startTimer(effective)
            }
            else -> {
                tvCallState.text = getString(R.string.call_state_incoming)
                showControlBar()
                stopTimer()
            }
        }
        renderAudioRoute(ElderInCallService.speakerOn)
    }

    /** 由 ElderInCallService 在音频路由变化时调用（主线程已保证）。 */
    internal fun renderAudioRoute(speakerOn: Boolean) {
        if (isFinishing || isDestroyed) return
        btnAudioRoute.text = getString(
            if (speakerOn) R.string.call_audio_speaker_on else R.string.call_audio_speaker_off
        )
    }

    /** 来电：上半红「挂断」+ 下半绿「接听」两半卡片，老人超大热区操作。 */
    private fun showBigButtons() {
        btnReject.visibility = View.VISIBLE
        btnReject.isClickable = true
        tvRejectLabel.text = getString(R.string.call_action_reject)
        btnAnswer.visibility = View.VISIBLE
        btnAnswer.isClickable = true
        tvAnswerLabel.text = getString(R.string.call_action_answer)
        controlBar.visibility = View.GONE
    }

    /** 去电拨号中 / 通话中：两半卡片收起，底部正常大小「免提 + 挂断」按钮栏。 */
    private fun showControlBar() {
        btnReject.visibility = View.GONE
        btnReject.isClickable = false
        btnAnswer.visibility = View.GONE
        btnAnswer.isClickable = false
        controlBar.visibility = View.VISIBLE
    }

    private fun startTimer(state: CallUiState) {
        stopTimer()
        val tick = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                tvCallState.text = getString(R.string.call_state_active) +
                    " " + state.formatElapsed(System.currentTimeMillis())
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

    /** 服务状态未同步时的兜底：从启动 intent 还原基本来电信息。 */
    private fun stateFromIntent(): CallUiState = CallUiState(
        mode = CallUiMode.INCOMING,
        number = intent.getStringExtra(EXTRA_NUMBER).orEmpty(),
        name = intent.getStringExtra(EXTRA_NAME),
        avatarSlot = intent.getIntExtra(EXTRA_AVATAR_SLOT, -1)
    )

    /** singleTop 复用实例时重新向服务注册并按最新 Telecom 状态刷新界面。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ElderInCallService.onUiReady(this)
    }

    override fun onDestroy() {
        stopTimer()
        if (ElderInCallService.activityRef?.get() === this) {
            ElderInCallService.activityRef = null
        }
        super.onDestroy()
    }
}
