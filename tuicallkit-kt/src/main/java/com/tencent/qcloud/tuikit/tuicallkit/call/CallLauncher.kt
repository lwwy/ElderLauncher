package com.tencent.qcloud.tuikit.tuicallkit.call

import android.os.SystemClock
import com.tencent.qcloud.tuikit.tuicallkit.R
import com.tencent.qcloud.tuikit.tuicallkit.call.incoming.IncomingBannerView
import com.tencent.qcloud.tuikit.tuicallkit.common.CallKitContext
import com.tencent.qcloud.tuikit.tuicallkit.common.CallKitDiag
import com.tencent.qcloud.tuikit.tuicallkit.common.CallKitLogger
import com.tencent.qcloud.tuikit.tuicallkit.common.CallKitPermission
import com.tencent.qcloud.tuikit.tuicallkit.common.CallKitToast
import io.trtc.tuikit.atomicxcore.api.CompletionHandler
import io.trtc.tuikit.atomicxcore.api.ai.AITranscriberStore
import io.trtc.tuikit.atomicxcore.api.ai.SourceLanguage
import io.trtc.tuikit.atomicxcore.api.ai.TranscriptionConfig
import io.trtc.tuikit.atomicxcore.api.call.CallEndReason
import io.trtc.tuikit.atomicxcore.api.call.CallListener
import io.trtc.tuikit.atomicxcore.api.call.CallMediaType
import io.trtc.tuikit.atomicxcore.api.call.CallParticipantStatus
import io.trtc.tuikit.atomicxcore.api.call.CallStore
import io.trtc.tuikit.atomicxcore.api.device.AudioRoute
import io.trtc.tuikit.atomicxcore.api.device.DeviceError
import io.trtc.tuikit.atomicxcore.api.device.DeviceStore
import io.trtc.tuikit.atomicxcore.api.login.LoginStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal object CallLauncher {

    private val logger = CallKitLogger.getLogger("CallLauncher")

    private var isHangingUp = false
    private var isAnswering = false
    private var expandedIncomingCallId = ""
    private var preparedCallId = ""
    private var joiningCallId = ""
    private var transcriber: AITranscriberStore? = null
    private var runningCallId = ""
    private var appliedLanguage: SourceLanguage? = null
    private var transcriptionGeneration = 0
    private var isTranscriptionBusy = false
    private var didRetryStopTranscription = false
    private var lastTranscriptionRequestTime = 0L
    private const val TRANSCRIPTION_REQUEST_INTERVAL_MS = 500L
    private var incomingPermissionCallId = ""
    private var incomingPermissionInFlight = false
    private var permissionGeneration = 0

    /**
     * 主叫方「正在呼叫」界面对端 ID。
     * 某些机型上 SDK 的 activeCall 状态流在呼叫发起后不更新，CallView 便拿不到对端信息而
     * 显示空白。这里由 calls() 成功时直接写入对端 ID，CallView 创建时若 activeCall 为空
     * 就用它兜底渲染，保证「正在呼叫 XX」界面一定可见。
     */
    @Volatile
    var pendingOutgoingPeerId: String = ""
        private set

    /**
     * 主叫兜底媒体类型。activeCall 为空时 CallView 不能用 activeCall.mediaType（默认 Audio）
     * 判断视频/音频，必须用 calls() 传入的真实 mediaType，否则视频呼叫会错误地显示音频界面。
     */
    @Volatile
    var pendingOutgoingMediaType: CallMediaType = CallMediaType.Audio
        private set

    /**
     * 被叫方「来电」兜底数据。某些机型上 activeCall 状态流在收到来电后不更新，
     * routeToCurrentState 看到 callId 为空会把界面关掉。这里由 onCallReceived 回调
     * 直接写入来电 callId/mediaType，主动拉起来电界面并渲染红绿大按钮，不依赖状态流。
     */
    @Volatile
    var pendingIncomingCallId: String = ""
        private set

    @Volatile
    var pendingIncomingMediaType: CallMediaType = CallMediaType.Audio
        private set

    /** 来电人姓名兜底：若 activeCall.inviterId 尚不可用，先用它显示。 */
    @Volatile
    var pendingIncomingName: String = ""
        private set

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val callListener = object : CallListener() {
        override fun onCallReceived(callId: String, mediaType: CallMediaType, userData: String) {
            super.onCallReceived(callId, mediaType, userData)
            // 无条件入口日志：确认来电回调到底有没有到达 SDK 层（诊断被叫无反应的关键）。
            CallKitDiag.log(
                "CallLauncher",
                "onCallReceived 到达 callId=${callId.take(8)} media=$mediaType userData=$userData"
            )
            // 不依赖状态流：直接写入来电兜底数据并主动拉起全屏来电界面。
            pendingIncomingCallId = callId
            pendingIncomingMediaType = mediaType
            // 尝试从 userData / activeCall 取出来电人姓名做兜底显示。
            val inviter = CallStore.shared.observerState.activeCall.value.inviterId
            pendingIncomingName = inviter
            scope.launch {
                delay(80)
                // 先按兜底数据主动拉界面（哪怕 activeCall 状态流没更新）；
                // 再走一次安全路由，若状态流正常则由它接管。
                forceShowIncomingUI()
                safeRoute()
            }
        }

        override fun onCallStarted(callId: String, mediaType: CallMediaType) {
            super.onCallStarted(callId, mediaType)
            CallKitDiag.log("CallLauncher", "onCallStarted 到达 callId=${callId.take(8)} media=$mediaType")
            scope.launch {
                delay(80)
                safeRoute()
            }
        }

        override fun onCallEnded(callId: String, mediaType: CallMediaType, reason: CallEndReason, userId: String) {
            scope.launch { handleCallEnded(reason, userId) }
        }
    }

    /** routeToCurrentState 的异常安全包装：任何异常都隔离，绝不让调用方协程死亡。 */
    private fun safeRoute() {
        try {
            routeToCurrentState()
        } catch (t: Throwable) {
            logger.error("safeRoute failed: ${t.javaClass.simpleName} ${t.message}")
            CallKitDiag.log("CallLauncher", "safeRoute 异常(已隔离): ${t.javaClass.simpleName} ${t.message}")
        }
    }

    fun init() {
        scope.launch {
            combine(
                CallStore.shared.observerState.activeCall,
                CallStore.shared.observerState.selfInfo
            ) { call, self -> "${call.callId}|${self.status}|${call.inviterId}|${call.mediaType}" }
                .distinctUntilChanged()
                .collect {
                    // 关键：这个 collect 是「主叫/被叫界面弹出」的核心驱动源。
                    // 之前启动首次路由（callId 为空 → dismissAllCallUI，此时 native 引擎可能
                    // 尚未就绪）或日志桥写入失败时抛异常，会让整个协程在 SupervisorJob 下
                    // 永久死亡且不重启 —— 表现为主叫、被叫都不弹任何界面。
                    // safeRoute 把单次异常隔离掉，保证协程存活；下次状态变化会重新路由。
                    safeRoute()
                }
        }
        CallStore.shared.addListener(callListener)
        CallKitContext.addTopActivityObserver { activity ->
            if (activity != null) {
                scope.launch { restoreIncomingUIIfNeeded() }
            }
        }
        Ringtone
        subscribeDeviceErrors()
        setupTranscriptionObserver()
    }

    private fun subscribeDeviceErrors() {
        scope.launch {
            DeviceStore.shared().deviceState.microphoneLastError.collect { error ->
                if (error == DeviceError.OCCUPIED_ERROR) {
                    DeviceStore.shared().closeLocalMicrophone()
                }
            }
        }
    }

    private fun setupTranscriptionObserver() {
        scope.launch {
            CallKitConfig.shared.transcriptionChanged.collect { applyTranscriptionState() }
        }
        scope.launch {
            combine(
                CallStore.shared.observerState.activeCall,
                CallStore.shared.observerState.selfInfo
            ) { call, self -> "${call.callId}|${self.status}" }
                .distinctUntilChanged()
                .collect { applyTranscriptionState() }
        }
    }

    private val sourceLanguage: SourceLanguage
        get() = when (CallKitConfig.shared.transcriptionTargetLanguage) {
            "zh" -> SourceLanguage.CHINESE
            "en" -> SourceLanguage.ENGLISH
            "ko" -> SourceLanguage.KOREAN
            "ja" -> SourceLanguage.JAPANESE
            else -> SourceLanguage.CHINESE_ENGLISH
        }

    private fun applyTranscriptionState() {
        val state = CallStore.shared.observerState
        val callId = state.activeCall.value.callId
        if (transcriber != null && runningCallId != callId) {
            releaseTranscriber()
        }
        if (isTranscriptionBusy) {
            return
        }
        val shouldRun = CallKitConfig.shared.enableAITranscriber
            && callId.isNotEmpty()
            && state.selfInfo.value.status == CallParticipantStatus.Accept

        if (!shouldRun) {
            if (transcriber != null) {
                stopTranscriber()
            }
            return
        }
        didRetryStopTranscription = false
        if (transcriber == null) {
            startTranscriber(callId)
        } else if (appliedLanguage != sourceLanguage) {
            updateTranscriberLanguages()
        }
    }

    private fun sendTranscriptionRequest(
        send: (AITranscriberStore, CompletionHandler) -> Unit,
        onResult: (error: String?) -> Unit
    ) {
        val store = transcriber ?: return
        isTranscriptionBusy = true
        val generation = transcriptionGeneration
        val wait = lastTranscriptionRequestTime + TRANSCRIPTION_REQUEST_INTERVAL_MS - SystemClock.elapsedRealtime()
        scope.launch {
            if (wait > 0) {
                delay(wait)
            }
            if (generation != transcriptionGeneration) {
                return@launch
            }
            lastTranscriptionRequestTime = SystemClock.elapsedRealtime()
            send(store, object : CompletionHandler {
                override fun onSuccess() = finish(null)

                override fun onFailure(code: Int, desc: String) = finish("code=$code desc=$desc")

                private fun finish(error: String?) {
                    scope.launch {
                        if (generation != transcriptionGeneration) {
                            return@launch
                        }
                        isTranscriptionBusy = false
                        onResult(error)
                        applyTranscriptionState()
                    }
                }
            })
        }
    }

    private fun startTranscriber(callId: String) {
        val language = sourceLanguage
        transcriber = AITranscriberStore.create(callId)
        runningCallId = callId
        appliedLanguage = language
        sendTranscriptionRequest({ store, done ->
            store.startTranscription(language, TranscriptionConfig(enableTranslation = true), done)
        }) { error ->
            if (error == null) {
                return@sendTranscriptionRequest
            }
            logger.error("startTranscription failed: $error")
            transcriber = null
            runningCallId = ""
            appliedLanguage = null
            if (!CallKitConfig.shared.enableAITranscriber) {
                return@sendTranscriptionRequest
            }
            val context = CallKitContext.requireContext().applicationContext
            CallKitToast.show(context.getString(R.string.tuicallkit_cc_start_failed))
            CallKitConfig.shared.updateCurrentCallAITranscriber(false)
        }
    }

    private fun updateTranscriberLanguages() {
        val language = sourceLanguage
        appliedLanguage = language
        sendTranscriptionRequest({ store, done ->
            store.updateTranscription(language, TranscriptionConfig(enableTranslation = true), done)
        }) { error ->
            if (error != null) {
                logger.error("updateTranscription failed: $error")
            }
        }
    }

    private fun stopTranscriber() {
        sendTranscriptionRequest({ store, done -> store.stopTranscription(done) }) { error ->
            if (error != null) {
                logger.warn("stopTranscription failed: $error")
                if (!didRetryStopTranscription) {
                    didRetryStopTranscription = true
                    return@sendTranscriptionRequest
                }
            }
            didRetryStopTranscription = false
            transcriber = null
            runningCallId = ""
            appliedLanguage = null
        }
    }

    private fun releaseTranscriber() {
        transcriptionGeneration += 1
        isTranscriptionBusy = false
        didRetryStopTranscription = false
        transcriber?.stopTranscription(object : CompletionHandler {
            override fun onSuccess() {}
            override fun onFailure(code: Int, desc: String) {
                logger.warn("stopTranscription failed: code=$code desc=$desc")
            }
        })
        transcriber = null
        runningCallId = ""
        appliedLanguage = null
    }

    /**
     * 主动拉起「正在呼叫」全屏界面（主叫方）。
     * 背景：某些机型/版本下 activeCall 状态流在进入 Waiting 时未触发 collect，
     * 导致点呼叫后主叫方自己不显示界面。这里在 calls() 成功后由 TUICallKit 主动调用，
     * 作为状态流之外的兜底，确保界面一定弹出。若当前已有通话界面则不重复拉起。
     */
    fun forceShowOutgoingUI(peerId: String = "", mediaType: CallMediaType = CallMediaType.Video) {
        pendingOutgoingPeerId = peerId
        pendingOutgoingMediaType = mediaType
        scope.launch {
            // 只做很短的整形等待（让 onSuccess 回调栈、权限回调退出，避免 View 初始化竞态），
            // 不再苦等 activeCall 写入：实测该机型上 activeCall 状态流在呼叫后根本不更新，
            // 等 3 秒也是空等，只会让用户觉得「点了半天没反应」。CallView 已有 pendingPeer
            // 兜底渲染，activeCall 为空也能显示「正在呼叫 XX」，所以立即拉起即可。
            delay(150)
            val state = CallStore.shared.observerState
            val callId = state.activeCall.value.callId
            val status = state.selfInfo.value.status
            CallKitDiag.log(
                "CallLauncher",
                "forceShowOutgoingUI: peer=$peerId media=$mediaType activeCall.callId=${callId.take(8)} " +
                    "status=$status 走兜底渲染=${callId.isEmpty()}"
            )
            try {
                showCallViewIfNeeded()
            } catch (t: Throwable) {
                CallKitDiag.log(
                    "CallLauncher",
                    "forceShowOutgoingUI 异常(已隔离): ${t.javaClass.simpleName} ${t.message}"
                )
            }
        }
    }

    fun join(callId: String, completion: CompletionHandler?) {
        joiningCallId = callId
        CallStore.shared.join(callId, object : CompletionHandler {
            override fun onSuccess() {
                completion?.onSuccess()
            }

            override fun onFailure(code: Int, desc: String) {
                if (joiningCallId == callId) {
                    joiningCallId = ""
                }
                completion?.onFailure(code, desc)
            }
        })
    }

    fun hangup() {
        val callId = CallStore.shared.observerState.activeCall.value.callId
        CallKitDiag.log(
            "CallLauncher",
            "hangup 点击: activeCall.callId=${callId.take(8)} " +
                "主叫兜底=${pendingOutgoingPeerId.isNotEmpty()} 来电兜底=${pendingIncomingCallId.isNotEmpty()} " +
                "isHangingUp=$isHangingUp"
        )
        if (isHangingUp) {
            return
        }
        // 关键修复：不再因 activeCall.callId 为空而 return。
        // 兜底渲染界面下状态流不更新、callId 恒为空，但底层 SDK 通话是真实存在的
        // （对方确实收到了来电），CallStore.shared.hangup() 挂断的是当前通话，
        // 不依赖这个 callId 参数。拦住它会导致「挂断按钮点了没反应」。
        isHangingUp = true
        CallStore.shared.hangup(object : CompletionHandler {
            override fun onSuccess() {
                CallKitDiag.log("CallLauncher", "hangup 成功，主动关闭通话界面")
                resetHangingUp()
                // 状态流不更新时 onCallEnded 可能不来，主动关界面，避免卡在呼叫页。
                scope.launch { dismissAllCallUI() }
            }
            override fun onFailure(code: Int, desc: String) {
                logger.error("hangup failed: code=$code desc=$desc")
                CallKitDiag.log("CallLauncher", "hangup 失败 code=$code desc=$desc，仍主动关闭界面")
                resetHangingUp()
                // 即便 SDK 报失败（如无活跃通话），也关掉界面，保证按钮一定有效果。
                scope.launch { dismissAllCallUI() }
            }
        })
    }

    fun acceptIncoming() {
        val call = CallStore.shared.observerState.activeCall.value
        val selfID = LoginStore.shared.loginState.loginUserInfo.value?.userID.orEmpty()
        val status = CallStore.shared.observerState.selfInfo.value.status
        val isIncomingWaiting = call.callId.isNotEmpty() && status == CallParticipantStatus.Waiting &&
            call.inviterId.isNotEmpty() && call.inviterId != selfID
        if (!isIncomingWaiting) {
            respondIncoming(accept = true)
            return
        }
        if (incomingPermissionInFlight) {
            return
        }
        incomingPermissionCallId = call.callId
        incomingPermissionInFlight = true
        val generation = permissionGeneration
        CallKitPermission.ensure(call.mediaType, "incoming-${call.callId}") { granted ->
            incomingPermissionInFlight = false
            val current = CallStore.shared.observerState.activeCall.value
            if (generation != permissionGeneration || current.callId != call.callId) {
                return@ensure
            }
            respondIncoming(accept = granted)
        }
    }

    fun rejectIncoming() {
        respondIncoming(accept = false)
    }

    private fun respondIncoming(accept: Boolean) {
        if (isAnswering) {
            return
        }
        isAnswering = true
        val handler = object : CompletionHandler {
            override fun onSuccess() = resetAnswering()
            override fun onFailure(code: Int, desc: String) {
                logger.error("respondIncoming(accept=$accept) failed: code=$code desc=$desc")
                resetAnswering()
            }
        }
        if (accept) {
            CallStore.shared.accept(handler)
        } else {
            CallStore.shared.reject(handler)
        }
    }

    private fun resetHangingUp() {
        scope.launch { isHangingUp = false }
    }

    private fun resetAnswering() {
        scope.launch { isAnswering = false }
    }

    private fun routeToCurrentState() {
        val call = CallStore.shared.observerState.activeCall.value
        val selfID = LoginStore.shared.loginState.loginUserInfo.value?.userID.orEmpty()
        val isOutgoing = call.inviterId.isNotEmpty() && call.inviterId == selfID
        val status = CallStore.shared.observerState.selfInfo.value.status
        CallKitDiag.log(
            "CallLauncher",
            "状态路由 callId=${call.callId.take(8)} status=$status isOutgoing=$isOutgoing " +
                "inviter=${call.inviterId.take(8)} media=${call.mediaType}"
        )

        if (call.callId.isEmpty()) {
            // 状态流不更新时机型上，呼叫/来电已通过兜底数据拉起了界面，
            // 此时 activeCall.callId 仍为空。若在这里直接 dismiss，会把刚弹出的
            // 来电/呼叫界面立刻关掉，表现为「被叫没有任何反应」。有兜底数据时保留界面。
            val hasFallbackUI = pendingOutgoingPeerId.isNotEmpty() || pendingIncomingCallId.isNotEmpty()
            CallKitDiag.log("CallLauncher", "状态路由 callId空 hasFallbackUI=$hasFallbackUI")
            if (!hasFallbackUI) {
                dismissAllCallUI()
            }
            return
        }
        if (call.callId == joiningCallId && joiningCallId.isNotEmpty() &&
            status == CallParticipantStatus.Waiting) {
            return
        }

        when {
            status == CallParticipantStatus.Waiting && isOutgoing -> {
                prepareCall(call.callId)
                showCallViewIfNeeded()
                Ringtone.startDialTone()
            }
            status == CallParticipantStatus.Waiting -> {
                Ringtone.startRinging()
                routeIncoming(call.callId)
            }
            status == CallParticipantStatus.Accept -> {
                joiningCallId = ""
                CallWindow.dismissBanner()
                prepareCall(call.callId)
                showCallViewIfNeeded()
                Ringtone.stopAll()
            }
            status == CallParticipantStatus.None -> CallWindow.dismissBanner()
            else -> {}
        }
    }

    private fun routeIncoming(callId: String) {
        if (expandedIncomingCallId == callId || CallWindow.isShowing) {
            showCallViewIfNeeded()
            return
        }
        val isBackground = !CallKitContext.isAppRunningForeground()
        val isLocked = CallKitContext.isScreenLocked()
        val bannerEnabled = CallKitConfig.shared.enableIncomingBanner
        logger.info("routeIncoming locked=$isLocked background=$isBackground bannerEnabled=$bannerEnabled")
        CallKitDiag.log(
            "CallLauncher",
            "来电分支 locked=$isLocked background=$isBackground banner=$bannerEnabled " +
                "uiShowing=${CallWindow.isShowing} bannerShowing=${CallWindow.isBannerShowing}"
        )
        when {
            isLocked -> { CallKitDiag.log("CallLauncher", "锁屏→全屏"); showCallViewIfNeeded() }
            isBackground && bannerEnabled -> CallKitDiag.log("CallLauncher", "后台+横幅→仅响铃,等回前台补弹")
            isBackground -> { CallKitDiag.log("CallLauncher", "后台无横幅→全屏"); showCallViewIfNeeded() }
            else -> { CallKitDiag.log("CallLauncher", "前台→全屏"); showForegroundIncoming() }
        }
    }

    private fun showForegroundIncoming() {
        // 老人桌面定制：前台来电一律直接全屏（大头像 + 88dp 接听/挂断大按钮），
        // 不走顶部小横幅——横幅按钮小、易被老人错过。后台/锁屏仍由 routeIncoming
        // 走响铃或全屏分支，回到前台时 restoreIncomingUIIfNeeded 也会走到这里补弹全屏。
        showCallViewIfNeeded()
    }

    private fun restoreIncomingUIIfNeeded() {
        val call = CallStore.shared.observerState.activeCall.value
        val selfID = LoginStore.shared.loginState.loginUserInfo.value?.userID.orEmpty()
        val status = CallStore.shared.observerState.selfInfo.value.status
        val isIncomingWaiting = call.callId.isNotEmpty() && status == CallParticipantStatus.Waiting &&
            call.inviterId.isNotEmpty() && call.inviterId != selfID
        if (!isIncomingWaiting || CallWindow.isShowing || CallWindow.isBannerShowing || CallKitContext.isScreenLocked()) {
            return
        }
        if (expandedIncomingCallId == call.callId) {
            showCallViewIfNeeded()
        } else {
            showForegroundIncoming()
        }
    }

    private fun showIncomingBanner() {
        if (CallWindow.isBannerShowing || CallWindow.isShowing) {
            return
        }
        val context = CallKitContext.topActivity() ?: CallKitContext.requireContext()
        val mediaType = CallStore.shared.observerState.activeCall.value.mediaType
        val banner = IncomingBannerView(context, mediaType)
        banner.reload()
        banner.onAccept = { acceptIncoming() }
        banner.onReject = { rejectIncoming() }
        banner.onExpand = {
            expandedIncomingCallId = CallStore.shared.observerState.activeCall.value.callId
            CallWindow.dismissBanner()
            showCallViewIfNeeded()
        }
        CallWindow.showBanner(banner)
    }

    /**
     * 被叫方主动拉起来电全屏界面（不依赖 activeCall 状态流）。
     * 由 onCallReceived 回调直接触发：写入 pendingIncoming* 兜底数据后立即拉起 CallActivity，
     * CallView 创建时若 activeCall 为空，会用 pending 数据渲染红绿接听/挂断大按钮。
     */
    private fun forceShowIncomingUI() {
        CallKitDiag.log(
            "CallLauncher",
            "forceShowIncomingUI: callId=${pendingIncomingCallId.take(8)} media=$pendingIncomingMediaType " +
                "uiShowing=${CallWindow.isShowing}"
        )
        if (CallWindow.isShowing) {
            return
        }
        try {
            CallWindow.showFullScreen()
        } catch (t: Throwable) {
            CallKitDiag.log(
                "CallLauncher",
                "forceShowIncomingUI 异常(已隔离): ${t.javaClass.simpleName} ${t.message}"
            )
        }
    }

    private fun showCallViewIfNeeded() {
        if (CallWindow.isShowing) {
            CallKitDiag.log("CallLauncher", "showCallView: 界面已在显示,跳过")
            return
        }
        CallKitDiag.log("CallLauncher", "showCallView: 拉起全屏 CallActivity")
        CallWindow.showFullScreen()
    }

    private fun dismissAllCallUI() {
        permissionGeneration += 1
        if (incomingPermissionCallId.isNotEmpty()) {
            CallKitPermission.reset("incoming-$incomingPermissionCallId")
        }
        incomingPermissionCallId = ""
        incomingPermissionInFlight = false
        Ringtone.stopAll()
        CallWindow.dismissBanner()
        CallWindow.dismissFloat()
        if (CallWindow.isShowing) {
            CallWindow.dismiss()
        }
        CallKeepAliveService.stop(CallKitContext.requireContext())
        CallKitConfig.shared.resetCurrentCallAITranscriber()
        teardownCall()
        expandedIncomingCallId = ""
    }

    private fun handleCallEnded(reason: CallEndReason, userId: String) {
        joiningCallId = ""
        val call = CallStore.shared.observerState.activeCall.value
        val isMulti = call.chatGroupId.isNotEmpty() || call.inviteeIds.size > 1
        val selfID = LoginStore.shared.loginState.loginUserInfo.value?.userID.orEmpty()
        if (selfID.isNotEmpty() && userId != selfID && (!isMulti || reason == CallEndReason.EndByServer)) {
            val textRes = when (reason) {
                CallEndReason.Hangup,
                CallEndReason.Unknown,
                CallEndReason.Offline,
                CallEndReason.EndByServer -> R.string.tuicallkit_call_call_ended
                CallEndReason.Reject -> R.string.tuicallkit_call_peer_rejected
                CallEndReason.NoResponse -> R.string.tuicallkit_call_peer_no_answer
                CallEndReason.LineBusy -> R.string.tuicallkit_call_peer_busy
                CallEndReason.Canceled -> R.string.tuicallkit_call_peer_canceled
                else -> null
            }
            if (textRes != null) {
                val context = CallKitContext.requireContext()
                CallKitToast.show(context.getString(textRes))
            }
        }
        dismissAllCallUI()
    }

    private fun prepareCall(callId: String) {
        if (preparedCallId == callId) {
            return
        }
        preparedCallId = callId
        val isVideo = CallStore.shared.observerState.activeCall.value.mediaType == CallMediaType.Video
        setDefaultAudioRoute(earpiece = !isVideo)
    }

    private fun teardownCall() {
        preparedCallId = ""
        setDefaultAudioRoute(earpiece = false)
    }

    private fun setDefaultAudioRoute(earpiece: Boolean) {
        DeviceStore.shared().setAudioRoute(if (earpiece) AudioRoute.EARPIECE else AudioRoute.SPEAKERPHONE)
    }
}
