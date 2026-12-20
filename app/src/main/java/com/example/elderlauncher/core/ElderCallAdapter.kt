package com.example.elderlauncher.core

import android.view.ViewGroup
import android.widget.FrameLayout
import com.tencent.qcloud.tuikit.tuicallkit.view.CallAdapter

/**
 * 官方 CallAdapter 定制入口：在官方通话主视图之上叠加适老化来电界面。
 * 官方 CallMainActivity.onCreate 会调用 onCreateMainView 并把返回值铺满全屏。
 *
 * 覆盖层只在「被叫 + Waiting」时可见（见 [ElderIncomingOverlay]），
 * 接通后自动隐藏，露出官方通话界面，因此不影响拨号、接通、视频、挂断任何流程。
 */
class ElderCallAdapter : CallAdapter() {
    override fun onCreateMainView(view: ViewGroup): ViewGroup {
        CrashLogger.trace("适老化覆盖层: onCreateMainView被调用,注入全屏上下大按钮")
        val wrapper = FrameLayout(view.context)
        wrapper.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        wrapper.addView(
            ElderIncomingOverlay(view.context),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        return wrapper
    }
}
