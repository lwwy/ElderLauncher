package com.example.elderlauncher.phone.call

import android.telecom.Call
import java.util.Locale

/**
 * 通话界面的三种适老化模式。
 *
 * 作为默认电话应用后，本应用必须完整接管 Telecom 的通话 UI：
 *  - [INCOMING]：来电振铃，上红挂断 / 下绿接听；
 *  - [DIALING]：去电拨号中，只显示对方信息与大号红色「挂断」（取消拨号）；
 *  - [ACTIVE]：通话中，显示对方信息、通话计时与大号红色「挂断」。
 */
object CallUiMode {
    /** 尚未收到 Telecom 状态：Activity 用 intent extras 兜底渲染。 */
    const val UNKNOWN = 0
    const val INCOMING = 1
    const val DIALING = 2
    const val ACTIVE = 3

    /**
     * Telecom [Call] 状态 → 界面模式；无需展示的状态（如 NEW/DISCONNECTED）返回 null。
     * 刻意只使用 API 23 起就存在的 Call.STATE_* 常量，兼容 minSdk 24。
     */
    fun from(callState: Int): Int? = when (callState) {
        Call.STATE_RINGING -> INCOMING
        Call.STATE_DIALING, Call.STATE_CONNECTING -> DIALING
        Call.STATE_ACTIVE, Call.STATE_HOLDING -> ACTIVE
        else -> null
    }

    /** 该状态是否意味着通话已结束（需关闭界面） */
    fun isEnded(callState: Int): Boolean =
        callState == Call.STATE_DISCONNECTED || callState == Call.STATE_DISCONNECTING
}

/** 通话界面渲染所需的全部数据；与 Activity 解耦，便于单元测试驱动。 */
data class CallUiState(
    val mode: Int,
    val number: String = "",
    val name: String? = null,
    val avatarSlot: Int = -1,
    /** 进入 ACTIVE 的单调时钟起点（SystemClock.elapsedRealtime 毫秒），用于通话计时；非 ACTIVE 为 0。 */
    val startedAtMillis: Long = 0L
) {
    /** 通话时长文本：秒级精确到分秒「00:12」，超过 1 小时显示「1:02:03」。 */
    fun formatElapsed(nowMillis: Long): String {
        if (startedAtMillis <= 0L || nowMillis <= startedAtMillis) return "00:00"
        val total = (nowMillis - startedAtMillis) / 1000
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
