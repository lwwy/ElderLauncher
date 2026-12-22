package com.example.elderlauncher.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.phone.call.CallUiMode
import com.example.elderlauncher.phone.call.CallUiState
import com.example.elderlauncher.phone.call.ElderInCallService

/**
 * 全屏适老化通话界面：作为默认电话应用后接管来电、去电拨号中与通话中全部状态。
 *
 *  - 来电（[CallUiMode.INCOMING]）：头像 + 姓名/号码，上半屏红色「挂断」、下半屏绿色「接听」；
 *  - 拨号中（[CallUiMode.DIALING]）：同一信息区 + 占满下半屏的大号红色「挂断」（取消呼叫）；
 *  - 通话中（[CallUiMode.ACTIVE]）：显示通话计时 + 大号红色「挂断」，接听按钮隐藏，
 *    彻底消除「接听后只剩禁用绿按钮、无法挂断」的死界面。
 *
 * 界面只做展示与按钮转发：接听 / 挂断都交给 [ElderInCallService] 操作 Telecom Call，
 * 本类不接触通话音频与媒体流。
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

    private lateinit var imgAvatar: ImageView
    private lateinit var tvName: TextView
    private lateinit var tvNumber: TextView
    private lateinit var tvCallState: TextView
    private lateinit var btnReject: View
    private lateinit var tvRejectLabel: TextView
    private lateinit var btnAnswer: View
    private lateinit var tvAnswerLabel: TextView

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

        imgAvatar = findViewById(R.id.imgCallerAvatar)
        tvName = findViewById(R.id.tvCallerName)
        tvNumber = findViewById(R.id.tvCallerNumber)
        tvCallState = findViewById(R.id.tvCallState)
        btnReject = findViewById(R.id.btnReject)
        tvRejectLabel = findViewById(R.id.tvRejectLabel)
        btnAnswer = findViewById(R.id.btnAnswer)
        tvAnswerLabel = findViewById(R.id.tvAnswerLabel)

        btnReject.setOnClickListener {
            ElderInCallService.rejectCurrent()
            finish()
        }
        btnAnswer.setOnClickListener {
            btnAnswer.isClickable = false
            ElderInCallService.answerCurrent()
            // 接通后由 ElderInCallService 收到 STATE_ACTIVE 切到「通话中」模式；
            // 这里先隐藏接听按钮，防止状态回调到达前的重复点击。
            btnAnswer.visibility = View.GONE
            weightOf(btnReject, 2f)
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

        val avatar = if (effective.avatarSlot in 0 until LocalContacts.COUNT) {
            LocalContacts.loadAvatar(this, effective.avatarSlot)
        } else {
            null
        }
        if (avatar != null) {
            imgAvatar.setImageBitmap(avatar)
        } else {
            imgAvatar.setImageResource(R.drawable.ic_person)
        }

        when (effective.mode) {
            CallUiMode.INCOMING -> {
                tvCallState.text = getString(R.string.call_state_incoming)
                weightOf(btnReject, 1f)
                tvRejectLabel.text = getString(R.string.call_action_reject)
                btnAnswer.visibility = View.VISIBLE
                btnAnswer.isClickable = true
                weightOf(btnAnswer, 1f)
                tvAnswerLabel.text = getString(R.string.call_action_answer)
                stopTimer()
            }
            CallUiMode.DIALING -> {
                tvCallState.text = getString(R.string.call_state_dialing)
                showFullHangup()
                stopTimer()
            }
            CallUiMode.ACTIVE -> {
                showFullHangup()
                startTimer(effective)
            }
            else -> {
                tvCallState.text = getString(R.string.call_state_incoming)
                showFullHangup()
                stopTimer()
            }
        }
    }

    /** 去电拨号中 / 通话中：隐藏接听按钮，红色挂断占满操作区，始终可一键挂断。 */
    private fun showFullHangup() {
        btnAnswer.visibility = View.GONE
        btnAnswer.isClickable = false
        weightOf(btnReject, 2f)
        tvRejectLabel.text = getString(R.string.call_action_reject)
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

    private fun weightOf(view: View, weight: Float) {
        view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, weight
        )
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
