package com.example.elderlauncher.core

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.tencent.cloud.tuikit.engine.call.TUICallDefine
import com.tencent.qcloud.tuikit.tuicallkit.R
import com.tencent.qcloud.tuikit.tuicallkit.manager.CallManager
import com.trtc.tuikit.common.livedata.Observer

/**
 * 适老化来电界面：全屏上下两个大色块，各占 50% 高度。
 * 上半红色「挂断」，下半绿色「接听」，来电人姓名叠在红块顶部。
 *
 * 被叫等待时由 [ElderCallAdapter] 单独挂在窗口（官方 view 暂不 attach，避免视频层遮挡）；
 * 接通(Accept)后把官方 view 换上、自己隐藏；结束(None)后仅隐藏。
 * 主叫场景 [ElderCallAdapter] 不会创建此覆盖层。
 */
internal class ElderIncomingOverlay(
    context: Context,
    private val officialView: ViewGroup,
    private val wrapper: FrameLayout
) : FrameLayout(context) {

    private val rejectBlock = FrameLayout(context)
    private val acceptBlock = FrameLayout(context)
    private val nameLabel = TextView(context)
    private var switched = false

    private val statusObserver = Observer<TUICallDefine.Status> { status ->
        when (status) {
            TUICallDefine.Status.Accept -> switchToOfficial()
            TUICallDefine.Status.None -> hideSelf()
            else -> Unit
        }
    }

    init {
        // 用 MATCH_PARENT 直接 addView + onSizeChanged 手动 layout，避免 weight 测量为 0
        configureBlock(rejectBlock, COLOR_RED, topRounded = true) {
            CallManager.instance.reject(null)
        }
        configureBlock(acceptBlock, COLOR_GREEN, topRounded = false) {
            CallManager.instance.accept(null)
        }
        addView(rejectBlock, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(acceptBlock, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        rejectBlock.id = 1001
        acceptBlock.id = 1002
        nameLabel.id = 1003

        // 来电人姓名叠在红块顶部，白字大号
        nameLabel.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        val nameParam = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        nameParam.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        nameParam.topMargin = dp(64)
        addView(nameLabel, nameParam)

        applyCallerName()
        isClickable = true
    }

    /** 完全接管子 view 布局：红块上半屏、绿块下半屏、姓名叠在顶部。 */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val half = h / 2
        rejectBlock.layout(0, 0, w, half)
        acceptBlock.layout(0, half, w, h)
        val nw = nameLabel.measuredWidth
        val nh = nameLabel.measuredHeight
        val top = dp(64)
        nameLabel.layout((w - nw) / 2, top, (w + nw) / 2, top + nh)
        if (changed) {
            CrashLogger.trace("适老化覆盖层: onLayout w=$w h=$h half=$half nameW=$nw nameH=$nh")
        }
    }

    /** 姓名优先用本地通讯录解析（与 TTS 播报一致），再兜底 SDK 昵称/id。 */
    private fun applyCallerName() {
        val fromContacts = VideoCallManager.lastIncomingName
        if (fromContacts.isNotBlank()) {
            nameLabel.text = fromContacts
            return
        }
        val remote = CallManager.instance.userState.remoteUserList.get().firstOrNull()
        val remoteId = remote?.id.orEmpty().ifEmpty { VideoCallManager.lastIncomingUserId }
        val resolved = VideoCallManager.resolveNameForUser(context, remoteId)
        nameLabel.text = resolved.ifBlank { remote?.nickname?.get().orEmpty() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyCallerName()
        CrashLogger.trace("适老化覆盖层: onAttached name=${nameLabel.text} w=$width h=$height")
        CallManager.instance.userState.selfUser.get().callStatus.observe(statusObserver)
    }

    override fun onDetachedFromWindow() {
        CallManager.instance.userState.selfUser.get().callStatus.removeObserver(statusObserver)
        super.onDetachedFromWindow()
    }

    /** 接通：把官方界面换上（此时视频层可正常显示），自己移除。 */
    private fun switchToOfficial() {
        if (switched) return
        switched = true
        CrashLogger.trace("适老化覆盖层: 接通,切回官方界面")
        if (officialView.parent == null) {
            wrapper.addView(
                officialView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
        visibility = GONE
    }

    private fun hideSelf() {
        visibility = GONE
    }

    /** 配置一个全宽色块：纯色、顶部/底部圆角、按压缩放反馈、点击回调。 */
    private fun configureBlock(block: FrameLayout, color: Int, topRounded: Boolean, action: () -> Unit) {
        val r = dp(28).toFloat()
        block.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadii = if (topRounded) {
                floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            } else {
                floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
        }
        val label = TextView(context).apply {
            text = context.getString(
                if (topRounded) R.string.tuicallkit_elder_hangup else R.string.tuicallkit_elder_answer
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        block.addView(label, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        block.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
        block.setOnClickListener { action() }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val COLOR_RED = 0xFFED4651.toInt()
        private const val COLOR_GREEN = 0xFF51C271.toInt()
    }
}
