package com.example.elderlauncher.phone.call

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
import com.example.elderlauncher.core.CrashLogger
import com.example.elderlauncher.core.TtsManager
import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.phone.TelecomHelper
import com.example.elderlauncher.ui.IncomingCallActivity
import java.lang.ref.WeakReference

/**
 * 系统电话框架绑定的通话界面服务（Android Telecom InCallService）。
 *
 * 本应用被设为默认电话应用（ROLE_DIALER）后，系统在**所有通话**（去电与来电）时
 * 绑定本服务，并通过 [onCallAdded] / [Call.Callback.onStateChanged] 把状态交过来。
 * 因为 Manifest 声明了 IN_CALL_SERVICE_UI=true，系统会把通话界面职责完全交给本应用，
 * 因此本服务必须覆盖完整生命周期：
 *  - 来电振铃（STATE_RINGING）：TTS 姓名播报 + 来电大卡片（上红挂断 / 下绿接听）；
 *  - 去电拨号（STATE_DIALING / STATE_CONNECTING）：显示对方信息 + 免提切换与挂断按钮栏；
 *  - 通话中（STATE_ACTIVE / STATE_HOLDING）：保持界面、显示时长 + 免提切换与挂断按钮栏；
 *  - 结束（STATE_DISCONNECTED / onCallRemoved）：关闭界面并释放引用。
 *
 * 链路保持纯运营商电话：不接入任何音视频 SDK、不申请联网 / 摄像头 / 录音权限，
 * 通话音频由系统 Telecom 通道处理，本服务不接触媒体流。
 */
class ElderInCallService : InCallService() {

    private val handler = Handler(Looper.getMainLooper())
    private var announceRunnable: Runnable? = null

    companion object {
        @Volatile
        private var current: Call? = null

        /** 服务实例引用：免提切换需要调用实例方法 setAudioRoute。 */
        @Volatile
        private var instance: ElderInCallService? = null

        /** 当前是否免提输出；由 onCallAudioStateChanged 同步，界面据此显示按钮文案。 */
        @Volatile
        internal var speakerOn: Boolean = false

        /** 当前通话界面的弱引用：通话断开时据此关闭界面。 */
        @Volatile
        internal var activityRef: WeakReference<IncomingCallActivity>? = null

        /** 最新界面状态：Activity 创建/重建时直接取这里，保证与 Telecom 状态同步。 */
        @Volatile
        private var uiState: CallUiState = CallUiState(CallUiMode.UNKNOWN)

        /** 已发出启动 Activity 请求但尚未就绪时置 true，避免状态快速变化叠出多个界面。 */
        @Volatile
        private var uiLaunchPending = false

        /** 当前这通来电是否已播报过，避免 RINGING 多次回调重复念姓名。 */
        @Volatile
        private var incomingAnnounced = false

        /** 本次通话是否已经切到默认免提；只在进入通话中后执行一次，避免覆盖用户手动切听筒。 */
        @Volatile
        private var defaultSpeakerApplied = false

        /**
         * 本次通话首次进入 ACTIVE 的单调时钟起点（SystemClock.elapsedRealtime）。
         * 放在 Companion 里，服务实例重建但进程仍在时计时不归零；通话结束后清零。
         */
        @Volatile
        private var activeStartedAtMillis = 0L

        /** 单调时钟计时起点：系统时间被手动修改或时区变化都不会造成计时跳变。 */
        private fun startedAtForActive(): Long {
            if (activeStartedAtMillis == 0L) {
                activeStartedAtMillis = SystemClock.elapsedRealtime()
                CrashLogger.trace("记录通话接通计时起点（单调时钟）：$activeStartedAtMillis")
            }
            return activeStartedAtMillis
        }

        /**
         * 复位 Companion 中保存的当前通话状态（实例级 announceRunnable 与界面 finish
         * 由调用方处理）。用于服务销毁或 disconnect 异常且服务已解绑时的兜底清理，
         * 避免残留的 current 导致后续所有 onCallAdded 被「已有当前通话」忽略。
         */
        private fun clearCallState() {
            current = null
            uiState = CallUiState(CallUiMode.UNKNOWN)
            uiLaunchPending = false
            incomingAnnounced = false
            defaultSpeakerApplied = false
            activeStartedAtMillis = 0L
        }

        /** 来电界面先显示，播报延迟时长（毫秒），避免号码首位数字被吞。 */
        private const val INCOMING_ANNOUNCE_DELAY_MILLIS = 600L

        /**
         * 免提 / 听筒切换：去电与通话中的按钮栏调用。
         * 走 InCallService.setAudioRoute（API 23+，无需任何权限）；
         * 服务未绑定、设备不支持听筒路由（如无通话能力的平板）等异常时返回 null，
         * 界面保持原文案，不静默失败。
         *
         * @return 切换后的免提状态；切换失败返回 null。
         */
        internal fun toggleSpeakerRoute(): Boolean? {
            val svc = instance ?: return null
            return try {
                val target =
                    if (speakerOn) CallAudioState.ROUTE_EARPIECE else CallAudioState.ROUTE_SPEAKER
                svc.setAudioRoute(target)
                CrashLogger.trace(
                    "切换通话音频路由：${if (target == CallAudioState.ROUTE_SPEAKER) "免提" else "听筒"}"
                )
                target == CallAudioState.ROUTE_SPEAKER
            } catch (e: Exception) {
                CrashLogger.trace(
                    "切换音频路由失败：${e.javaClass.simpleName}: ${e.message}"
                )
                null
            }
        }

        /** 由 IncomingCallActivity.onCreate / onNewIntent 调用：标记界面已就绪并按最新状态渲染。 */
        internal fun onUiReady(activity: IncomingCallActivity) {
            CrashLogger.trace(
                "通话页面 onUiReady：uiLaunchPending=$uiLaunchPending，current=${if (current == null) "无" else "有"}，" +
                    "taskId=${activity.taskId}"
            )
            uiLaunchPending = false
            // 竞态防护：通话在 Activity 创建前就已结束，直接关闭，避免残留一张永不消失的卡片
            if (current == null) {
                CrashLogger.trace("通话页面就绪时当前通话已结束，关闭页面")
                activity.finish()
                return
            }
            activityRef = WeakReference(activity)
            CrashLogger.trace(
                "通话页面引用已登记：mode=$uiState.mode，号码：${TelecomHelper.maskNumber(uiState.number)}，" +
                    "taskId=${activity.taskId}"
            )
            postToUi(activity, uiState)
        }

        /** 保证界面渲染始终发生在主线程。 */
        private fun postToUi(activity: IncomingCallActivity, state: CallUiState) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                activity.renderCall(state)
            } else {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    activity.renderCall(state)
                }
            }
        }

        /** 接听当前来电（音频通话）。由来电大卡片的绿色按钮调用。 */
        fun answerCurrent() {
            val call = current ?: run {
                CrashLogger.trace("接听点击被忽略：当前无 Call 对象")
                return
            }
            CrashLogger.trace("接听按钮点击，准备应答当前 Call")
            instance?.let { svc ->
                svc.announceRunnable?.let(svc.handler::removeCallbacks)
                svc.announceRunnable = null
            }
            TtsManager.stopSpeaking()
            try {
                call.answer(VideoProfile.STATE_AUDIO_ONLY)
                CrashLogger.trace("来电已接听（音频）")
            } catch (e: Exception) {
                CrashLogger.trace("接听失败：${e.javaClass.simpleName}: ${e.message}")
            }
        }

        /** 挂断 / 拒接 / 取消拨号。由通话界面的红色按钮调用，三种场景统一走这里。 */
        fun rejectCurrent() {
            val call = current ?: run {
                CrashLogger.trace("挂断按钮点击被忽略：当前无 Call 对象")
                return
            }
            CrashLogger.trace("挂断按钮点击，准备 disconnect 当前 Call")
            try {
                call.disconnect()
                CrashLogger.trace("已挂断通话")
            } catch (e: Exception) {
                CrashLogger.trace("挂断失败：${e.javaClass.simpleName}: ${e.message}")
                // 不提前把 current 置 null：由 Telecom 状态回调统一走 onCallEnded，
                // 否则 600ms 延迟播报、uiLaunchPending、界面引用都得不到清理。
                // 若 disconnect 直接抛异常、系统不再回调，这里兜底完整清理；
                // 服务已销毁（instance==null）时 direct 清 Companion，防止 current 永久残留。
                val svc = instance
                if (svc != null) {
                    svc.onCallEnded(call)
                } else {
                    clearCallState()
                    TtsManager.stopSpeaking()
                    CrashLogger.trace("挂断异常且服务已解绑：已兜底清空当前通话状态")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLogger.trace("InCallService onCreate：系统通话服务实例已创建")
    }

    override fun onDestroy() {
        CrashLogger.trace("InCallService onDestroy：通话服务实例销毁")
        announceRunnable?.let(handler::removeCallbacks)
        announceRunnable = null
        if (instance === this && current != null) {
            // 服务被解绑时可能收不到 onCallRemoved/onStateChanged，兜底清空 Companion，
            // 否则后续所有来电都会被 onCallAdded 的「已有当前通话」分支忽略。
            // 限定 instance === this：避免旧实例销毁时把新实例已接管的状态一起清掉。
            clearCallState()
            TtsManager.stopSpeaking()
            // 页面此时已没有可操作的 Call，按钮会变成空操作；一并关闭，避免老人卡在死界面。
            activityRef?.get()?.finish()
            activityRef = null
            CrashLogger.trace("服务销毁：已兜底清空残留的当前通话状态并关闭通话页")
        }
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** 音频路由变化（含免提切换生效 / 系统自行切换）时同步界面按钮文案。 */
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        speakerOn = audioState?.route == CallAudioState.ROUTE_SPEAKER
        CrashLogger.trace("通话音频路由变化：speakerOn=$speakerOn，route=${audioState?.route ?: "未知"}")
        activityRef?.get()?.let { postToUi(it, uiState) }
    }

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (current !== call) {
                CrashLogger.trace("状态回调忽略：Call 不是当前通话，state=$state")
                return
            }
            val mode = CallUiMode.from(state)
            CrashLogger.trace("Call 状态变化：rawState=$state，mode=$mode，号码：${TelecomHelper.maskNumber(numberFrom(call))}")
            when {
                CallUiMode.isEnded(state) -> onCallEnded(call)
                mode != null -> render(call, mode)
            }
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        val number = numberFrom(call)
        CrashLogger.trace("onCallAdded：收到 Call，state=${call.state}，号码：${TelecomHelper.maskNumber(number)}，current=${if (current == null) "无" else "有"}")
        // 多通来电并发时只接管第一路，避免第二路覆盖当前界面 / 造成按钮错乱
        if (current != null && current !== call) {
            CrashLogger.trace("忽略第二路 Call：已有当前通话，号码：${TelecomHelper.maskNumber(number)}")
            return
        }
        current = call
        // 新通话从零计时；并在服务仍绑定时撤销上一通可能残留的延迟播报，
        // 防止上通结束回调遗漏时沿用旧锚点或把旧播报串到新来电。
        activeStartedAtMillis = 0L
        instance?.let { svc ->
            svc.announceRunnable?.let(svc.handler::removeCallbacks)
            svc.announceRunnable = null
        }
        incomingAnnounced = false
        defaultSpeakerApplied = false
        call.registerCallback(callCallback)
        CallUiMode.from(call.state)?.let { render(call, it) }
    }

    override fun onCallRemoved(call: Call) {
        val number = numberFrom(call)
        CrashLogger.trace("onCallRemoved：移除 Call，state=${call.state}，号码：${TelecomHelper.maskNumber(number)}，是否当前=${current === call}")
        super.onCallRemoved(call)
        call.unregisterCallback(callCallback)
        if (current === call) onCallEnded(call)
    }

    /** 来电播报文案：有姓名念姓名；陌生来电念号码；都没有才提示有人来电。 */
    private fun announceIncoming(name: String?, number: String): String = when {
        !name.isNullOrBlank() -> "$name 打来电话，请接听"
        number.isNotBlank() -> "$number 打来电话，请接听"
        else -> "有人来电，请接听"
    }

    /** 根据 Telecom 状态更新界面数据、触发来电播报，并确保通话界面已拉起。 */
    private fun render(call: Call, mode: Int) {
        val number = numberFrom(call)
        val (name, slot) = resolveContact(number)
        val startedAt = when (mode) {
            CallUiMode.ACTIVE -> startedAtForActive()
            else -> 0L
        }
        uiState = CallUiState(mode, number, name, slot, startedAt)
        CrashLogger.trace(
            "render 通话状态：mode=$mode，号码：${TelecomHelper.maskNumber(number)}，" +
                "已有页面=${activityRef?.get() != null}，待启动=$uiLaunchPending"
        )

        if (mode == CallUiMode.ACTIVE && !defaultSpeakerApplied) {
            defaultSpeakerApplied = true
            instance?.let { svc ->
                try {
                    svc.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
                    CrashLogger.trace("进入通话中：默认开启免提，便于老人听清")
                } catch (e: Exception) {
                    CrashLogger.trace("默认开启免提失败：${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }

        // 振铃播报：本地 TTS，纯离线；界面先渲染，短暂延迟后再播报，避免号码首位被语音启动吞掉。
        if (mode == CallUiMode.INCOMING && !incomingAnnounced) {
            incomingAnnounced = true
            val text = announceIncoming(name, number)
            announceRunnable?.let(handler::removeCallbacks)
            val announce = Runnable {
                TtsManager.speakNow(applicationContext, text)
            }
            announceRunnable = announce
            handler.postDelayed(announce, INCOMING_ANNOUNCE_DELAY_MILLIS)
        }

        val existing = activityRef?.get()
        if (existing != null && !existing.isFinishing && !existing.isDestroyed) {
            postToUi(existing, uiState)
            CrashLogger.trace("通话界面已更新：mode=$mode，号码：${TelecomHelper.maskNumber(number)}")
            return
        }
        if (uiLaunchPending) {
            CrashLogger.trace("跳过重复启动：通话页面启动请求尚未完成，mode=$mode")
            return
        }

        uiLaunchPending = true
        val intent = Intent(this, IncomingCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(IncomingCallActivity.EXTRA_NUMBER, number)
            putExtra(IncomingCallActivity.EXTRA_NAME, name)
            putExtra(IncomingCallActivity.EXTRA_AVATAR_SLOT, slot)
        }
        try {
            startActivity(intent)
            CrashLogger.trace(
                "通话界面已拉起：mode=$mode，号码：${TelecomHelper.maskNumber(number)}，" +
                    "flags=${intent.flags}"
            )
        } catch (e: Exception) {
            uiLaunchPending = false
            CrashLogger.trace("拉起通话界面失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun onCallEnded(call: Call) {
        val number = numberFrom(call)
        CrashLogger.trace(
            "onCallEnded：通话结束，号码：${TelecomHelper.maskNumber(number)}，" +
                "清理前 current=${if (current == null) "无" else "有"}，页面引用=${if (activityRef?.get() == null) "无" else "有"}"
        )
        announceRunnable?.let(handler::removeCallbacks)
        announceRunnable = null
        clearCallState()
        TtsManager.stopSpeaking()
        activityRef?.get()?.finish()
        activityRef = null
        CrashLogger.trace("通话结束，界面已关闭")
    }

    /**
     * 号码 → 本地常用联系人姓名与头像槽位。
     * 保留原始槽位（含空槽位 null）：头像按 contact_N.jpg 的原始槽位存储，
     * 必须用原始槽位号去加载，不能用过滤空槽位后的列表下标（否则空槽位在前时头像错位）。
     */
    private fun resolveContact(number: String): Pair<String?, Int> {
        val slots = (0 until LocalContacts.COUNT).map { LocalContacts.get(this, it) }
        val slot = CallContactMatcher.matchSlot(slots, number)
        val name = slots.getOrNull(slot)?.name?.takeIf { it.isNotBlank() }
        return name to slot
    }

    private fun numberFrom(call: Call): String {
        val handle = call.details?.handle ?: return ""
        return handle.schemeSpecificPart.ifBlank { handle.toString() }
    }
}
