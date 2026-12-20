package com.example.elderlauncher.ui

import android.os.Bundle
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.phone.call.ElderInCallService
import java.lang.ref.WeakReference

/**
 * 全屏适老化来电大卡片：顶部显示本地联系人姓名 / 头像（匹配不到显示「有人来电」），
 * 上半屏红色挂断、下半屏绿色接听，沿用旧版上下两半屏的大卡片布局。
 *
 * 界面只做展示与按钮转发：接听 / 挂断都交给 [ElderInCallService] 操作 Telecom [Call]，
 * 本类不接触通话音频与媒体流。
 */
class IncomingCallActivity : AppCompatActivity() {

    private var answered = false

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            // 来电卡片必须明确选择接听或挂断，不响应返回键，避免误触退出。
        }
    }

    companion object {
        const val EXTRA_NUMBER = "extra_number"
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_AVATAR_SLOT = "extra_avatar_slot"
    }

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

        ElderInCallService.activityRef = WeakReference(this)

        val name = intent.getStringExtra(EXTRA_NAME)
        val slot = intent.getIntExtra(EXTRA_AVATAR_SLOT, -1)
        val number = intent.getStringExtra(EXTRA_NUMBER).orEmpty()

        findViewById<TextView>(R.id.tvCallerName).text =
            name?.takeIf { it.isNotBlank() } ?: getString(R.string.caller_unknown)
        findViewById<TextView>(R.id.tvCallerNumber).text =
            number.ifBlank { getString(R.string.caller_unknown) }

        val avatar = if (slot in 0 until LocalContacts.COUNT) {
            LocalContacts.loadAvatar(this, slot)
        } else {
            null
        }
        val avatarView = findViewById<ImageView>(R.id.imgCallerAvatar)
        if (avatar != null) {
            avatarView.setImageBitmap(avatar)
        } else {
            avatarView.setImageResource(R.drawable.ic_person)
        }

        val rejectButton = findViewById<android.view.View>(R.id.btnReject)
        val answerButton = findViewById<android.view.View>(R.id.btnAnswer)
        val answerLabel = findViewById<TextView>(R.id.tvAnswerLabel)

        rejectButton.setOnClickListener {
            ElderInCallService.rejectCurrent()
            finish()
        }
        answerButton.setOnClickListener {
            if (answered) return@setOnClickListener
            ElderInCallService.answerCurrent()
            answered = true
            answerLabel.setText(R.string.call_action_active)
            answerButton.isClickable = false
            answerButton.isFocusable = false
        }
    }

    override fun onDestroy() {
        if (ElderInCallService.activityRef?.get() === this) {
            ElderInCallService.activityRef = null
        }
        super.onDestroy()
    }
}
