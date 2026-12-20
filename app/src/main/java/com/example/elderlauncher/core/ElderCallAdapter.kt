package com.example.elderlauncher.core

import android.view.ViewGroup
import android.widget.FrameLayout
import com.tencent.cloud.tuikit.engine.call.TUICallDefine
import com.tencent.qcloud.tuikit.tuicallkit.manager.CallManager
import com.tencent.qcloud.tuikit.tuicallkit.view.CallAdapter

/**
 * 官方 CallAdapter 定制入口：适老化全屏上下红绿大按钮。
 *
 * 关键：被叫等待时【不把官方 view 加到窗口】——官方 SingleCallView 内含
 * TUIVideoView(SurfaceView)，会盖在普通 View 之上导致覆盖层看不见。
 * 因此被叫等待只显示 ElderIncomingOverlay；接通时由它把官方 view 换上。
 */
class ElderCallAdapter : CallAdapter() {
    override fun onCreateMainView(view: ViewGroup): ViewGroup {
        val selfUser = CallManager.instance.userState.selfUser.get()
        val isIncomingWaiting = selfUser.callRole == TUICallDefine.Role.Called &&
            selfUser.callStatus.get() == TUICallDefine.Status.Waiting
        CrashLogger.trace("适老化覆盖层: onCreateMainView isIncomingWaiting=$isIncomingWaiting role=${selfUser.callRole} status=${selfUser.callStatus.get()}")

        val wrapper = FrameLayout(view.context)
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        if (isIncomingWaiting) {
            // 被叫等待：官方 view 先不 attach（避免其视频层 SurfaceView 遮挡覆盖层），
            // 只显示适老化全屏红绿；接通时由覆盖层把官方 view 换上。
            wrapper.addView(ElderIncomingOverlay(view.context, view, wrapper), lp)
        } else {
            // 主叫 / 已接通：照常用官方界面，不加覆盖层
            wrapper.addView(view, lp)
        }
        return wrapper
    }
}
