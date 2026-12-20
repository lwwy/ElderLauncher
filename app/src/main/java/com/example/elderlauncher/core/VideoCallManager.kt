package com.example.elderlauncher.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.elderlauncher.BuildConfig
import com.example.elderlauncher.data.LocalContacts
import com.tencent.cloud.tuikit.engine.call.TUICallDefine
import com.tencent.cloud.tuikit.engine.call.TUICallEngine
import com.tencent.cloud.tuikit.engine.call.TUICallObserver
import com.tencent.cloud.tuikit.engine.common.TUICommonDefine
import com.tencent.qcloud.tuicore.TUILogin
import com.tencent.qcloud.tuicore.interfaces.TUICallback
import com.tencent.qcloud.tuikit.tuicallkit.TUICallKit

/**
 * 视频通话统一入口（腾讯云 TUICallKit 官方完整架构）。
 *
 * 2026-12-20 重构：从"自制简化版 tuicallkit-kt + atomicx-core/LoginStore"整体切换到官方 demo 同款架构
 * （tuicore + rtc_room_engine + TUILogin + 官方 TUICallKitImpl）。官方 demo 在本机被测两端均正常，
 * 而旧架构被叫无反应、状态流不更新，根因是旧架构只做了 IM 登录（LoginStore），未走 TUILogin 的
 * 全局登录态 + 通话引擎初始化链路，导致来电监听无法被激活。
 *
 * 职责：
 * 1. [login]：Application 启动时用 TUILogin 登录（登录成功才能收来电）。
 * 2. [call]：桌面联系人卡片触发，向指定 userId 发起视频/语音通话。
 * 3. 通过 TUICallEngine.addObserver 注册来电监听，来电时用本地 TTS 播报"XX 打来视频电话"。
 *
 * 约定（家庭自用）：
 * - SDKAppID 固定为 [BuildConfig.CALL_SDK_APP_ID]（1600179368），两端必须一致。
 * - 本端 userId = BuildConfig.CALL_USER_ID（elder1）；子女端用 xiaoming 登录同一 SDKAppID。
 * - userSig 从 local.properties 读取（不进仓库）；正式上线务必改为服务端签发。
 */
object VideoCallManager {

    private const val TAG = "VideoCallManager"

    @Volatile
    private var loggedIn = false

    @Volatile
    private var observerRegistered = false

    /** 来电观察者强引用（SDK 内部弱引用持有，必须保留强引用防 GC）。 */
    private var callObserver: TUICallObserver? = null

    /** 最近一次通话开始的时刻（SystemClock.elapsedRealtime），用于计算挂断前经历了多久。 */
    @Volatile
    private var callStartElapsedMs = 0L

    /** 最近一次来电人姓名（本地通讯录解析），供适老化来电覆盖层显示，与 TTS 播报保持一致。 */
    @Volatile
    internal var lastIncomingName: String = ""

    /** 最近一次来电人 userId，供覆盖层兜底解析姓名。 */
    @Volatile
    internal var lastIncomingUserId: String = ""

    enum class State { NOT_CONFIGURED, LOGGING_IN, LOGGED_IN, FAILED }

    @Volatile
    private var state: State = State.LOGGING_IN

    @Volatile
    private var stateDetail: String = ""

    /** 在 ElderApp.onCreate 中调用。登录是异步的，成功回调里注册来电监听。 */
    fun login(context: Context) {
        val app = context.applicationContext
        attachContext(app)
        val sdkAppId = BuildConfig.CALL_SDK_APP_ID
        val userId = BuildConfig.CALL_USER_ID
        val userSig = BuildConfig.CALL_USER_SIG

        if (userSig.isBlank()) {
            state = State.NOT_CONFIGURED
            stateDetail = ""
            Log.w(TAG, "userSig 未配置，跳过登录")
            CrashLogger.trace("视频通话跳过登录：userSig 未配置")
            return
        }

        state = State.LOGGING_IN
        stateDetail = ""
        CrashLogger.trace("视频通话登录开始(官方架构) userId=$userId sdkAppId=$sdkAppId")

        // 官方架构标准登录入口：TUILogin.login（内部会发全局登录事件并初始化通话引擎链路）
        TUILogin.login(app, sdkAppId, userId, userSig, object : TUICallback() {
            override fun onSuccess() {
                loggedIn = true
                state = State.LOGGED_IN
                stateDetail = userId
                // 初始化 TUICallKit 单例（官方 createInstance 返回 TUICallKitImpl，内部注册来电监听）
                val kit = TUICallKit.createInstance(app)
                // 关闭悬浮横幅：让来电直接进全屏 CallMainActivity，才能显示适老化全屏上下大按钮
                // （悬浮横幅 IncomingFloatBanner 是原生小接听条，不走 CallAdapter 覆盖层）
                kit.enableIncomingBanner(false)
                // 适老化来电界面：全屏上下红/绿大按钮（官方 CallAdapter 定制入口）
                kit.setAdapter(ElderCallAdapter())
                // 设置本端昵称，便于对端来电界面显示名字
                kit.setSelfInfo(resolveNameForUser(app, userId), null, null)
                registerIncomingObserver()
                CrashLogger.trace("视频通话登录成功(官方架构) userId=$userId")
                Log.i(TAG, "TUILogin onSuccess")
            }

            override fun onError(code: Int, msg: String?) {
                loggedIn = false
                state = State.FAILED
                stateDetail = "$code ${msg ?: ""}"
                CrashLogger.trace("视频通话登录失败 code=$code desc=$msg")
                Log.e(TAG, "TUILogin onError: $code $msg")
            }
        })
    }

    fun isLoggedIn(): Boolean = loggedIn

    fun getState(): State = state

    fun getStateDetail(): String = stateDetail

    fun retryLogin() {
        val ctx = appContextForTts ?: return
        login(ctx)
    }

    /**
     * 发起视频通话。targetUserId 一般是桌面联系人的「电话」字段。
     * 权限（相机/麦克风）由 TUICallKit.calls 内部自动申请。
     */
    fun call(context: Context, targetUserId: String) {
        CrashLogger.trace("视频通话call入口 target=$targetUserId loggedIn=$loggedIn")
        if (targetUserId.isBlank()) {
            TtsManager.speakNow(context, "没有选择联系人")
            CrashLogger.trace("视频通话call中止：target为空")
            return
        }
        if (!loggedIn) {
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
        val mediaType = if (hasCamera) TUICallDefine.MediaType.Video else TUICallDefine.MediaType.Audio
        CrashLogger.trace("视频通话call发起中 target=$targetUserId type=$mediaType mic=$micOk cam=$camOk")

        TUICallKit.createInstance(context.applicationContext).calls(
            listOf(targetUserId), mediaType, null,
            object : TUICommonDefine.Callback {
                override fun onSuccess() {
                    callStartElapsedMs = SystemClock.elapsedRealtime()
                    CrashLogger.trace("视频通话发起成功 target=$targetUserId type=$mediaType")
                }

                override fun onError(errCode: Int, errMsg: String?) {
                    CrashLogger.trace("视频通话发起失败 target=$targetUserId code=$errCode desc=$errMsg")
                    TtsManager.speakNow(context, "电话没有打通，请稍后再试")
                }
            }
        )
    }

    /** 注册来电监听：官方架构用 TUICallEngine.addObserver，来电时 TTS 播报 + 记日志。 */
    private fun registerIncomingObserver() {
        if (observerRegistered) return
        try {
            val ctx = appContextForTts ?: return
            val observer = object : TUICallObserver() {
                override fun onCallReceived(
                    callId: String?, callerId: String?, calleeIdList: MutableList<String>?,
                    mediaType: TUICallDefine.MediaType?, info: TUICallDefine.CallObserverExtraInfo?
                ) {
                    super.onCallReceived(callId, callerId, calleeIdList, mediaType, info)
                    callStartElapsedMs = SystemClock.elapsedRealtime()
                    val what = if (mediaType == TUICallDefine.MediaType.Video) "视频电话" else "语音电话"
                    val name = resolveNameForUser(ctx, callerId.orEmpty())
                    lastIncomingName = name
                    lastIncomingUserId = callerId.orEmpty()
                    CrashLogger.trace("视频通话来电: from=$callerId($name) type=$mediaType callId=$callId")
                    TtsManager.speakNow(ctx, "${name}打来${what}，请接听")
                }

                override fun onCallBegin(
                    callId: String?, mediaType: TUICallDefine.MediaType?,
                    extraInfo: TUICallDefine.CallObserverExtraInfo?
                ) {
                    super.onCallBegin(callId, mediaType, extraInfo)
                    CrashLogger.trace("视频通话接通: callId=$callId type=$mediaType")
                }

                override fun onCallEnd(
                    callId: String?, mediaType: TUICallDefine.MediaType?,
                    reason: TUICallDefine.CallEndReason?, userId: String?,
                    duration: Long, extraInfo: TUICallDefine.CallObserverExtraInfo?
                ) {
                    super.onCallEnd(callId, mediaType, reason, userId, duration, extraInfo)
                    val dur = if (callStartElapsedMs > 0L) {
                        (SystemClock.elapsedRealtime() - callStartElapsedMs) / 1000L
                    } else -1L
                    callStartElapsedMs = 0L
                    CrashLogger.trace("视频通话结束: reason=$reason type=$mediaType peer=$userId 持续=${dur}s callId=$callId")
                }
            }
            callObserver = observer
            TUICallEngine.createInstance(ctx).addObserver(observer)
            observerRegistered = true
            CrashLogger.trace("视频通话来电监听注册成功(官方架构)")
        } catch (e: Throwable) {
            Log.w(TAG, "注册来电监听失败：${e.message}")
            CrashLogger.trace("视频通话来电监听注册失败：${e.message}")
        }
    }

    /** userId → 联系人姓名（视频账号字段或电话字段命中均可）。 */
    internal fun resolveNameForUser(app: Context, userId: String): String {
        if (userId.isBlank()) return "有人"
        val name = (0 until LocalContacts.COUNT).firstNotNullOfOrNull { i ->
            LocalContacts.get(app, i)?.let { c ->
                val hit = c.videoUserId.trim().equals(userId.trim(), ignoreCase = true) ||
                    c.phone.trim().equals(userId.trim(), ignoreCase = true)
                if (hit) c.name?.takeIf { it.isNotBlank() } else null
            }
        }
        return name ?: userId
    }

    /** 来电回调里拿不到 Context，用静态持有 Application Context（不会泄漏）。 */
    @Volatile
    private var appContextForTts: Context? = null

    internal fun attachContext(context: Context) {
        appContextForTts = context.applicationContext
    }
}
