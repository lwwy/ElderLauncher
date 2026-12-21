package com.example.elderlauncher.phone.call

import android.content.Intent
import android.telecom.Call
import android.telecom.InCallService
import android.telecom.VideoProfile
import com.example.elderlauncher.core.CrashLogger
import com.example.elderlauncher.core.TtsManager
import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.phone.TelecomHelper
import com.example.elderlauncher.ui.IncomingCallActivity
import java.lang.ref.WeakReference

/**
 * 系统电话框架绑定的来电界面服务（Android Telecom InCallService）。
 *
 * 本应用被设为默认电话应用（ROLE_DIALER）后，系统在有来电时绑定本服务，
 * 通过 [onCallAdded] 把 [Call] 交过来；服务只负责把来电交给全屏适老化
 * [IncomingCallActivity]，并把接听 / 挂断动作转发回 [Call]。
 *
 * 链路保持纯运营商电话：不接入任何音视频 SDK、不申请联网 / 摄像头 / 录音权限，
 * 通话音频由系统 Telecom 通道处理，本服务不接触媒体流。
 */
class ElderInCallService : InCallService() {

    companion object {
        @Volatile
        private var current: Call? = null

        /** 当前来电界面的弱引用：通话被远端挂断 / 断开时据此关闭界面。 */
        @Volatile
        internal var activityRef: WeakReference<IncomingCallActivity>? = null

        /** 接听当前来电（音频通话）。由来电大卡片的绿色按钮调用。 */
        fun answerCurrent() {
            val call = current ?: return
            try {
                call.answer(VideoProfile.STATE_AUDIO_ONLY)
                CrashLogger.trace("来电已接听（音频）")
            } catch (e: Exception) {
                CrashLogger.trace("接听失败：${e.javaClass.simpleName}: ${e.message}")
            }
        }

        /** 挂断 / 拒接当前来电。由来电大卡片的红色按钮调用。 */
        fun rejectCurrent() {
            val call = current ?: return
            try {
                call.disconnect()
                CrashLogger.trace("来电已拒接")
            } catch (e: Exception) {
                CrashLogger.trace("拒接失败：${e.javaClass.simpleName}: ${e.message}")
            }
            current = null
        }
    }

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            when (state) {
                Call.STATE_RINGING -> presentIncoming(call)
                Call.STATE_DISCONNECTED -> onCallEnded(call)
            }
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        current = call
        call.registerCallback(callCallback)
        if (call.state == Call.STATE_RINGING) presentIncoming(call)
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        if (current === call) current = null
        call.unregisterCallback(callCallback)
    }

    private fun presentIncoming(call: Call) {
        val number = numberFrom(call)
        // 保留原始槽位（含空槽位 null）：头像按 contact_N.jpg 的原始槽位存储，
        // 必须用原始槽位号去加载，不能用过滤空槽位后的列表下标（否则空槽位在前时头像错位）。
        val slots = (0 until LocalContacts.COUNT).map { LocalContacts.get(this, it) }
        val slot = CallContactMatcher.matchSlot(slots, number)
        val name = slots.getOrNull(slot)?.name?.takeIf { it.isNotBlank() }

        // 振铃播报：本地 TTS，纯离线；匹配不到姓名时兜底「有人来电」。
        val announce = if (name != null) "$name 打来电话，请接听" else "有人来电，请接听"
        TtsManager.speakNow(applicationContext, announce)

        val intent = Intent(this, IncomingCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(IncomingCallActivity.EXTRA_NUMBER, number)
            putExtra(IncomingCallActivity.EXTRA_NAME, name)
            putExtra(IncomingCallActivity.EXTRA_AVATAR_SLOT, slot)
        }
        try {
            startActivity(intent)
            CrashLogger.trace("来电大卡片已拉起，号码：${TelecomHelper.maskNumber(number)}")
        } catch (e: Exception) {
            CrashLogger.trace("拉起来电界面失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun onCallEnded(call: Call) {
        if (current === call) current = null
        activityRef?.get()?.finish()
        activityRef = null
    }

    private fun numberFrom(call: Call): String {
        val handle = call.details?.handle ?: return ""
        return handle.schemeSpecificPart.ifBlank { handle.toString() }
    }

}
