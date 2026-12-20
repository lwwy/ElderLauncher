package com.example.elderlauncher.core

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.tencent.cloud.tuikit.engine.call.TUICallDefine
import com.tencent.qcloud.tuikit.tuicallkit.R
import com.tencent.qcloud.tuikit.tuicallkit.manager.CallManager
import com.trtc.tuikit.common.livedata.Observer

/**
 * 适老化来电界面：全屏上下两个大色块，各占 50% 高度。
 * 上半红色「挂断」，下半绿色「接听」，来电人姓名叠在红块顶部。
 *
 * 仅在「被叫 + Waiting」时显示；接通(Accept)/结束(None)后自动隐藏，
 * 露出官方通话界面，不影响任何通话逻辑。
 */
internal class ElderIncomingOverlay(context: Context) : FrameLayout(context) {

    private val rejectBlock = FrameLayout(context)
    private val acceptBlock = FrameLayout(context)
    private val nameLabel = TextView(context)

    private val statusObserver = Observer<TUICallDefine.Status> { status ->
        val role = CallManager.instance.userState.selfUser.get().callRole
        if (status == TUICallDefine.Status.Accept || status == TUICallDefine.Status.None ||
            role == TUICallDefine.Role.Caller
        ) {
            hide()
        } else if (status == TUICallDefine.Status.Waiting) {
            visibility = VISIBLE
            applyCallerName()
        }
    }

    init {
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val half = LinearLayout.LayoutParams(0, 0, 1f)
        configureBlock(rejectBlock, COLOR_RED, topRounded = true) {
            CallManager.instance.reject(null)
        }
        configureBlock(acceptBlock, COLOR_GREEN, topRounded = false) {
            CallManager.instance.accept(null)
        }
        root.addView(rejectBlock, half)
        root.addView(acceptBlock, LinearLayout.LayoutParams(0, 0, 1f))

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
    }

    /** 姓名优先用本地通讯录解析结果（与 TTS 播报一致），再兜底 SDK 昵称/id。 */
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
        // role 判断放到 attach 时再做一次，防止 onCreateMainView 时状态尚未就绪
        val role = CallManager.instance.userState.selfUser.get().callRole
        val status = CallManager.instance.userState.selfUser.get().callStatus.get()
        CrashLogger.trace("适老化覆盖层: onAttached role=$role status=$status name=${nameLabel.text}")
        if (role == TUICallDefine.Role.Caller) {
            visibility = GONE
        } else {
            visibility = VISIBLE
            applyCallerName()
        }
        CallManager.instance.userState.selfUser.get().callStatus.observe(statusObserver)
    }

    override fun onDetachedFromWindow() {
        CallManager.instance.userState.selfUser.get().callStatus.removeObserver(statusObserver)
        super.onDetachedFromWindow()
    }

    private fun hide() {
        animate().alpha(0f).setDuration(200).withEndAction {
            visibility = GONE
            alpha = 1f
        }.start()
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
