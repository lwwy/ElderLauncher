package com.example.elderlauncher.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.elderlauncher.BuildConfig
import com.example.elderlauncher.data.LocalContacts
import com.tencent.qcloud.tuikit.tuicallkit.TUICallKit
import com.tencent.qcloud.tuikit.tuicallkit.common.CallKitContactLoader
import com.tencent.qcloud.tuikit.tuicallkit.common.CallKitDiag
import io.trtc.tuikit.atomicxcore.api.CompletionHandler
import io.trtc.tuikit.atomicxcore.api.call.CallEndReason
import io.trtc.tuikit.atomicxcore.api.call.CallListener
import io.trtc.tuikit.atomicxcore.api.call.CallMediaType
import io.trtc.tuikit.atomicxcore.api.call.CallStore
import io.trtc.tuikit.atomicxcore.api.login.LoginStore

/**
 * 视频通话统一入口（腾讯云 TUICallKit，源码 module 集成）。
 *
 * 职责：
 * 1. [login] 在 Application 启动时登录 TUICallKit（登录成功才能收来电）。
 * 2. [call] 由桌面大按钮触发，向指定 userId 发起视频通话；无摄像头设备降级为语音。
 * 3. 注册 [CallListener]，来电时用本地 TTS 播报"XX 打来视频电话"，照顾不看屏幕的老人。
 *
 * 约定（家庭自用）：
 * - SDKAppID 固定为 [BuildConfig.CALL_SDK_APP_ID]（1600179368），两端必须一致。
 * - 本端 userId = BuildConfig.CALL_USER_ID；对端子女用另一个 userId 登录同一 SDKAppID。
 * - 老人桌面联系人「电话」字段即对方的 userId：点某联系人视频呼叫，就是 call(该字段)。
 *   因此家人之间要约定：老人存的"电话"填对方登录用的 userId（可用手机号）。
 * - userSig 从 local.properties 读取（不进仓库）；正式上线务必改为服务端签发，
 *   切勿把 SDKSecretKey 或本地签发逻辑打进包里。
 */
object VideoCallManager {

    private const val TAG = "VideoCallManager"

    @Volatile
    private var loggedIn = false

    @Volatile
    private var listenerRegistered = false

    /**
     * 来电监听器的强引用。
     *
     * 关键：SDK 的 CallStore.addListener 内部用 WeakReference 持有 listener，
     * 若只是 new 一个匿名对象传进去、不保留强引用，GC 一次后回调就全部失效 ——
     * 表现为「来电没有任何提示 / 诊断日志里没有 onCallReceived」，且时好时坏。
     * 这里用 object 字段强引用持有，确保回调在整个进程生命周期内有效。
     */
    private var incomingListener: CallListener? = null

    /** 最近一次通话开始的时刻（SystemClock.elapsedRealtime），用于计算挂断前经历了多久 */
    @Volatile
    private var callStartElapsedMs = 0L

    /** 登录状态，供设置页展示。UI 状态与内部 [loggedIn] 分开，避免展示层误改业务标志。 */
    enum class State { NOT_CONFIGURED, LOGGING_IN, LOGGED_IN, FAILED }

    @Volatile
    private var state: State = State.LOGGING_IN

    @Volatile
    private var stateDetail: String = ""

    /** 在 ElderApp.onCreate 中调用。登录是异步的，成功回调里注册来电监听。 */
    fun login(context: Context) {
        val app = context.applicationContext
        attachContext(app)
        // 日志桥：把 SDK 内部界面路由决策（来电/呼叫界面走到哪一步、activeCall 是否写入）
        // 写进本地诊断日志。没有它，导出日志里就看不到 SDK 为什么不弹界面 —— 这正是
        // 1.2.20 排查时最大的盲区。sink 写入失败在 CallKitDiag 内部已吞掉，零副作用。
        CallKitDiag.setSink { line -> CrashLogger.trace("视频通话[$line]") }
        // 注入「视频账号 userId → 联系人姓名」映射：来电界面优先显示本地姓名，
        // 而不是腾讯云 userId（视频账号）。用户可把视频账号填成中文姓名，也可能填
        // 英文/手机号，无论哪种，来电都显示该联系人在桌面存的姓名。
        CallKitContactLoader.setNameProvider { userId ->
            if (userId.isBlank()) return@setNameProvider null
            // 来电显示姓名，与「拨打时可选视频」开关无关（开关只影响老人主动拨打时
            // 是否多一个视频选项），因此这里不检查 videoEnabled。
            // 子女账号可能填在「视频账号」或「电话」任一字段，两者都尝试匹配（忽略大小写/首尾空格）。
            val matched = (0 until LocalContacts.COUNT).firstNotNullOfOrNull { i ->
                LocalContacts.get(app, i)?.let { c ->
                    val idHit = c.videoUserId.trim().equals(userId.trim(), ignoreCase = true) ||
                        c.phone.trim().equals(userId.trim(), ignoreCase = true)
                    if (idHit) c.name.takeIf { it.isNotBlank() } else null
                }
            }
            Log.i(TAG, "来电姓名映射: userId=$userId -> ${matched ?: "未命中(显示账号)"}")
            CrashLogger.trace("来电姓名映射 userId=$userId -> ${matched ?: "未命中"}")
            matched
        }
        val sdkAppId = BuildConfig.CALL_SDK_APP_ID
        val userId = BuildConfig.CALL_USER_ID
        val userSig = BuildConfig.CALL_USER_SIG

        if (userSig.isBlank()) {
            // 未配置 userSig 时只记录，不崩溃：保证没填凭证也能装、能编译、能进桌面。
            state = State.NOT_CONFIGURED
            stateDetail = ""
            Log.w(TAG, "userSig 未配置（local.properties 的 video.call.sig），跳过登录；来电/呼叫不可用")
            CrashLogger.trace("视频通话跳过登录：userSig 未配置")
            return
        }

        state = State.LOGGING_IN
        stateDetail = ""
        // 先初始化 TUICallKit 单例（登录成功后具备来电能力）
        val kit = TUICallKit.createInstance(app)
        // 来电横幅保持默认开启：SDK 在「App 退到后台」时只响铃、回到前台再由
        // restoreIncomingUIIfNeeded 补弹全屏界面。若全局关掉横幅，后台来电会走
        // startActivity，被 Android 10+ 的后台启动限制拦截 —— 表现为「毫无反应」。
        // 前台来电改为直接全屏大按钮的逻辑在 SDK 的 CallLauncher.showForegroundIncoming 中处理。
        @Suppress("UNUSED_VARIABLE") val keepKit = kit
        LoginStore.shared.login(app, sdkAppId, userId, userSig, object : CompletionHandler {
            override fun onSuccess() {
                loggedIn = true
                state = State.LOGGED_IN
                stateDetail = userId
                registerIncomingListener()
                CrashLogger.trace("视频通话登录成功 userId=$userId")
                Log.i(TAG, "login success")
            }

            override fun onFailure(code: Int, desc: String) {
                loggedIn = false
                state = State.FAILED
                stateDetail = "$code $desc"
                CrashLogger.trace("视频通话登录失败 code=$code desc=$desc")
                Log.e(TAG, "login failed: $code $desc")
            }
        })
    }

    fun isLoggedIn(): Boolean = loggedIn

    /** 当前登录状态（供设置页刷新显示）。 */
    fun getState(): State = state

    /** 最近一次失败原因，仅失败态有意义。 */
    fun getStateDetail(): String = stateDetail

    /** 设置页「重新登录」按钮：用已保存的 Application Context 重新发起登录。 */
    fun retryLogin() {
        val ctx = appContextForTts ?: return
        login(ctx)
    }

    /**
     * 发起视频通话。targetUserId 一般是桌面联系人的「电话」字段（见类注释约定）。
     * 权限（相机/麦克风）由 TUICallKit.calls 内部自动申请，这里无需重复申请。
     */
    fun call(context: Context, targetUserId: String) {
        CrashLogger.trace("视频通话call入口 target=$targetUserId loggedIn=$loggedIn")
        if (targetUserId.isBlank()) {
            TtsManager.speakNow(context, "没有选择联系人")
            CrashLogger.trace("视频通话call中止：target为空")
            return
        }
        if (!loggedIn) {
            // 未登录（多为 userSig 未配置）：给老人一句语音提示，而不是静默失败。
            TtsManager.speakNow(context, "视频通话还没有配置好，请联系家人")
            CrashLogger.trace("视频通话发起失败：未登录")
            return
        }

        val hasCamera = try {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        } catch (_: Exception) {
            false
        }
        val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val mediaType = if (hasCamera) CallMediaType.Video else CallMediaType.Audio
        CrashLogger.trace("视频通话call发起中 target=$targetUserId type=$mediaType mic=$micOk cam=$camOk")

        // 关键修复：这里必须传 null，不能传 CallParams。
        // 实测证据：传 CallParams(timeout=90) 后，主叫方 SDK 的 activeCall 状态流不再进入
        // Waiting，导致"正在呼叫"全屏界面完全不弹（18:38 传 null 时界面正常）。
        // 等待时长由「接听方」决定：真正需要久等的场景是子女打给老人，子女端 Web 已设
        // timeout=90；老人主动打给子女时对方是年轻人，SDK 默认时长足够。
        val kit = TUICallKit.createInstance(context.applicationContext)
        kit.calls(listOf(targetUserId), mediaType, null, object : CompletionHandler {
            override fun onSuccess() {
                callStartElapsedMs = SystemClock.elapsedRealtime()
                CrashLogger.trace("视频通话发起成功 target=$targetUserId type=$mediaType")
            }

            override fun onFailure(code: Int, desc: String) {
                CrashLogger.trace("视频通话发起失败 target=$targetUserId code=$code desc=$desc")
                TtsManager.speakNow(context, "电话没有打通，请稍后再试")
            }
        })
    }

    /** 注册来电监听：来电时用 TTS 播报，照顾可能没看屏幕的老人。 */
    private fun registerIncomingListener() {
        if (listenerRegistered) return
        try {
            // SDK 内部用 WeakReference 持有 listener，必须在 object 上保留强引用，
            // 否则 GC 后回调失效（来电无提示、无日志）。见 incomingListener 字段注释。
            val listener = object : CallListener() {
                override fun onCallReceived(callId: String, mediaType: CallMediaType, userData: String) {
                    super.onCallReceived(callId, mediaType, userData)
                    // 被叫方收到来电也记一次起始时刻，便于算「响铃多久被挂断」
                    callStartElapsedMs = SystemClock.elapsedRealtime()
                    val what = if (mediaType == CallMediaType.Video) "视频电话" else "语音电话"
                    CrashLogger.trace("视频通话来电: from=$callId type=${mediaType.name}")
                    val ctx = appContextForTts
                    if (ctx != null) {
                        TtsManager.speakNow(ctx, "${what}来电，请接听")
                    }
                }

                override fun onCallStarted(callId: String, mediaType: CallMediaType) {
                    super.onCallStarted(callId, mediaType)
                    CrashLogger.trace("视频通话接通: callId=$callId type=${mediaType.name}")
                }

                /**
                 * 挂断原因写进诊断日志：以后排查「为什么 20~30 秒自动挂断」只需导出日志，
                 * 不再需要设置页显示状态。reason 枚举含义：
                 * NoResponse=无人接听超时 / Hangup=正常挂断 / Reject=拒接 /
                 * Offline=对方离线 / LineBusy=忙 / Canceled=主叫取消 / EndByServer=服务端结束。
                 */
                override fun onCallEnded(
                    callId: String, mediaType: CallMediaType,
                    reason: CallEndReason, userId: String
                ) {
                    super.onCallEnded(callId, mediaType, reason, userId)
                    val dur = if (callStartElapsedMs > 0L) {
                        (SystemClock.elapsedRealtime() - callStartElapsedMs) / 1000L
                    } else -1L
                    callStartElapsedMs = 0L
                    CrashLogger.trace(
                        "视频通话结束: reason=${reason.name} type=${mediaType.name} " +
                            "peer=$userId 持续=${dur}s callId=$callId"
                    )
                    Log.i(TAG, "onCallEnded reason=${reason.name} dur=${dur}s")
                }
            }
            incomingListener = listener
            CallStore.shared.addListener(listener)
            listenerRegistered = true
        } catch (e: Throwable) {
            Log.w(TAG, "注册来电监听失败：${e.message}")
        }
    }

    /** 来电回调里拿不到 Context，用静态持有 Application Context（不会泄漏）。 */
    @Volatile
    private var appContextForTts: Context? = null

    /** 由 [login] 记录 Application Context，供来电 TTS 使用。 */
    internal fun attachContext(context: Context) {
        appContextForTts = context.applicationContext
    }
}
