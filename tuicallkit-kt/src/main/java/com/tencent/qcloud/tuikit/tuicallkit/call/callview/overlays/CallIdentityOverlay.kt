package com.tencent.qcloud.tuikit.tuicallkit.call.callview.overlays

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.tencent.qcloud.tuikit.tuicallkit.R
import com.tencent.qcloud.tuikit.tuicallkit.call.CallKitConfig
import com.tencent.qcloud.tuikit.tuicallkit.common.CallKitContactLoader
import com.tencent.qcloud.tuikit.tuicallkit.common.IOS_BOTTOM_SAFE_AREA_DP
import com.tencent.qcloud.tuikit.tuicallkit.common.dp
import io.trtc.tuikit.atomicxcore.api.call.CallMediaType
import io.trtc.tuikit.atomicxcore.api.call.CallStore
import io.trtc.tuikit.atomicxcore.api.login.LoginStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class CallIdentityOverlay(
    context: Context,
    private val mode: Mode,
) : FrameLayout(context) {

    enum class Mode { Calling, Ringing }

    var onAccept: (() -> Unit)? = null
    var onReject: (() -> Unit)? = null

    private val avatarRing = View(context)
    private val avatarImage = ImageView(context)
    private val nameLabel = TextView(context)
    private val statusLabel = TextView(context)
    private val kickerLabel = TextView(context)
    private val othersStack = LinearLayout(context)
    private val othersColumn = LinearLayout(context)
    private val centerColumn = LinearLayout(context)
    private val identitySlot = View(context)
    // 全屏大色块来电界面（上挂断 / 下接听），替代原底部圆钮
    private val ringingBlocks = mutableListOf<View>()
    private val rejectBlock = FrameLayout(context)
    private val acceptBlock = FrameLayout(context)
    private val incomingNameLabel = TextView(context)
    private var avatarRadiusDp = AVATAR_RADIUS_DP
    private var avatarSize = 0
    private var nameOffsetDp = 0f
    private var transitionFromAnchor: Float? = null
    private var transitionProgress = 0f
    private var pulseAnimator: ObjectAnimator? = null
    private var subscribeJob: Job? = null
    private var hasConnected = false
    private var othersLoadToken = 0
    private var bottomInset = IOS_BOTTOM_SAFE_AREA_DP.dp(context)

    init {
        clipChildren = false
        clipToPadding = false
        setupIdentity()
        if (mode == Mode.Calling) {
            setupCalling()
        } else {
            setupRinging()
            startPulse()
        }
    }

    fun setName(name: String) {
        nameLabel.text = name
        incomingNameLabel.text = name
    }

    fun setAvatar(bitmap: Bitmap) {
        avatarImage.setImageBitmap(bitmap)
    }

    fun enterMultiMode() {
        stopPulse()
        if (mode == Mode.Calling) {
            isVisible = false
        } else {
            listOf(avatarRing, avatarImage, nameLabel, incomingNameLabel).forEach { it.isVisible = false }
            ringingBlocks.forEach { it.isVisible = false }
        }
    }

    fun transitionToConnected(audioOneToOne: Boolean) {
        hasConnected = true
        stopPulse()
        if (!audioOneToOne) {
            animate().alpha(0f).setDuration(TRANSITION_MS).withEndAction {
                isVisible = false
                alpha = 1f
            }.start()
            return
        }

        val chrome = if (mode == Mode.Calling) {
            listOf(statusLabel)
        } else {
            listOf(kickerLabel, othersColumn, incomingNameLabel) + ringingBlocks
        }
        chrome.forEach { view ->
            view.animate().alpha(0f).setDuration(TRANSITION_MS).withEndAction {
                view.isVisible = false
                view.alpha = 1f
            }.start()
        }
        avatarRing.animate().alpha(1f).setDuration(TRANSITION_MS).start()

        transitionFromAnchor = restingAnchorY()
        val fromSize = avatarSize
        val toSize = CONNECTED_AVATAR_DP.dp(context)
        val fromNameOffset = nameOffsetDp
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = TRANSITION_MS
            addUpdateListener {
                val fraction = it.animatedValue as Float
                transitionProgress = fraction
                nameOffsetDp = fromNameOffset + (CALLING_NAME_OFFSET_DP - fromNameOffset) * fraction
                avatarRadiusDp = AVATAR_RADIUS_DP + (CONNECTED_RADIUS_DP - AVATAR_RADIUS_DP) * fraction
                applyAvatarSize((fromSize + (toSize - fromSize) * fraction).toInt())
                avatarImage.invalidateOutline()
            }
            start()
        }
    }

    fun reload() {
        if (mode != Mode.Ringing || hasConnected) {
            return
        }
        val state = CallStore.shared.observerState
        val call = state.activeCall.value
        val inviterID = call.inviterId
        if (inviterID.isEmpty()) {
            return
        }
        val base = context.getString(
            if (call.mediaType == CallMediaType.Video) R.string.tuicallkit_incoming_video
            else R.string.tuicallkit_incoming_audio
        )
        kickerLabel.text = if (CallKitConfig.shared.enableMuteMode) {
            base + context.getString(R.string.tuicallkit_incoming_muted_suffix)
        } else {
            base
        }

        val selfID = LoginStore.shared.loginState.loginUserInfo.value?.userID.orEmpty()
            .ifEmpty { state.selfInfo.value.id }
        val participantIds = LinkedHashSet<String>().apply {
            state.allParticipants.value.forEach { add(it.id) }
            addAll(call.inviteeIds)
        }
        val others = participantIds.filter { it.isNotEmpty() && it != selfID && it != inviterID }
        val isMulti = call.chatGroupId.isNotEmpty() || call.inviteeIds.size > 1
        val showOthers = isMulti && others.isNotEmpty()
        kickerLabel.isVisible = !showOthers
        othersColumn.isVisible = showOthers
        val loadToken = ++othersLoadToken
        if (showOthers) {
            loadOthers(others, loadToken)
        }
        centerColumn.post { centerRingingColumn() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (mode != Mode.Ringing) {
            return
        }
        subscribeJob?.cancel()
        subscribeJob = CoroutineScope(Dispatchers.Main + SupervisorJob()).launch {
            launch {
                CallStore.shared.observerState.allParticipants
                    .map { list -> list.map { it.id } }
                    .distinctUntilChanged()
                    .collect { reload() }
            }
            launch {
                CallStore.shared.observerState.activeCall.collect { reload() }
            }
        }
    }

    override fun onDetachedFromWindow() {
        subscribeJob?.cancel()
        subscribeJob = null
        othersLoadToken++
        stopPulse()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (mode == Mode.Ringing) {
            centerRingingColumn()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        layoutIdentity()
        layoutRingingBlocks()
    }

    /** 把上下两个大色块铺满全屏，各占 50% 高度。 */
    private fun layoutRingingBlocks() {
        if (mode != Mode.Ringing || ringingBlocks.isEmpty()) return
        val half = height / 2
        rejectBlock.layout(0, 0, width, half)
        acceptBlock.layout(0, half, width, height)
        // 姓名横幅叠在红色块顶部内侧
        val nameH = incomingNameLabel.measuredHeight
        incomingNameLabel.layout(
            (width - incomingNameLabel.measuredWidth) / 2,
            NAME_TOP_DP.dp(context),
            (width + incomingNameLabel.measuredWidth) / 2,
            NAME_TOP_DP.dp(context) + nameH
        )
    }

    private fun restingAnchorY(): Float {
        return if (mode == Mode.Calling) {
            height / 2f - CONNECTED_ANCHOR_OFFSET_DP.dp(context)
        } else {
            centerColumn.top + identitySlot.top + identitySlot.height / 2f
        }
    }

    private fun currentAnchorY(): Float {
        val from = transitionFromAnchor ?: return restingAnchorY()
        val to = height / 2f - CONNECTED_ANCHOR_OFFSET_DP.dp(context)
        return from + (to - from) * transitionProgress
    }

    private fun layoutIdentity() {
        val centerX = width / 2
        val anchorY = currentAnchorY()
        val avatarCenterY = anchorY - AVATAR_ABOVE_ANCHOR_DP.dp(context)

        val avatarTop = (avatarCenterY - avatarImage.measuredHeight / 2f).toInt()
        val avatarLeft = centerX - avatarImage.measuredWidth / 2
        avatarImage.layout(avatarLeft, avatarTop, avatarLeft + avatarImage.measuredWidth, avatarTop + avatarImage.measuredHeight)

        val ringTop = (avatarCenterY - avatarRing.measuredHeight / 2f).toInt()
        val ringLeft = centerX - avatarRing.measuredWidth / 2
        avatarRing.layout(ringLeft, ringTop, ringLeft + avatarRing.measuredWidth, ringTop + avatarRing.measuredHeight)

        val density = resources.displayMetrics.density
        val nameTop = (anchorY + nameOffsetDp * density - nameLabel.measuredHeight / 2f).toInt()
        val nameLeft = centerX - nameLabel.measuredWidth / 2
        nameLabel.layout(nameLeft, nameTop, nameLeft + nameLabel.measuredWidth, nameTop + nameLabel.measuredHeight)

        if (mode == Mode.Calling) {
            val statusTop = nameLabel.bottom + STATUS_GAP_DP.dp(context)
            val statusLeft = centerX - statusLabel.measuredWidth / 2
            statusLabel.layout(statusLeft, statusTop, statusLeft + statusLabel.measuredWidth, statusTop + statusLabel.measuredHeight)
        }
    }

    private fun setupIdentity() {
        avatarRing.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(RING_COLOR)
        }
        avatarRing.alpha = 0f

        avatarImage.scaleType = ImageView.ScaleType.CENTER_CROP
        avatarImage.setImageResource(R.drawable.tuicallkit_default_avatar)
        avatarImage.clipToOutline = true
        avatarImage.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, avatarRadiusDp * view.resources.displayMetrics.density)
            }
        }

        nameLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
        nameLabel.setTextColor(ContextCompat.getColor(context, android.R.color.white))
        nameLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        nameLabel.gravity = Gravity.CENTER
        nameLabel.maxLines = 1
        nameLabel.ellipsize = TextUtils.TruncateAt.END
    }

    private fun installIdentity(avatarSizeDp: Int, nameOffset: Float) {
        addView(avatarRing, LayoutParams(0, 0))
        addView(avatarImage, LayoutParams(0, 0))
        val nameParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        nameParams.marginStart = NAME_SIDE_MARGIN_DP.dp(context)
        nameParams.marginEnd = NAME_SIDE_MARGIN_DP.dp(context)
        addView(nameLabel, nameParams)
        nameOffsetDp = nameOffset
        applyAvatarSize(avatarSizeDp.dp(context))
    }

    private fun applyAvatarSize(size: Int) {
        avatarSize = size
        val ring = size + RING_EXTRA_DP.dp(context)
        avatarImage.layoutParams = avatarImage.layoutParams.apply {
            width = size
            height = size
        }
        avatarRing.layoutParams = avatarRing.layoutParams.apply {
            width = ring
            height = ring
        }
    }

    private fun setupCalling() {
        statusLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        statusLabel.setTextColor(ContextCompat.getColor(context, R.color.tuicallkit_audio_state_text))
        statusLabel.gravity = Gravity.CENTER
        statusLabel.setText(R.string.tuicallkit_call_calling)

        installIdentity(CALLING_AVATAR_DP, CALLING_NAME_OFFSET_DP)
        addView(statusLabel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    private fun setupRinging() {
        val isVideo = CallStore.shared.observerState.activeCall.value.mediaType == CallMediaType.Video
        if (isVideo) {
            addView(PreviewShadeView(context), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }

        // 保留原有身份区（头像/姓名/类型/多人），用于 reload 数据绑定与接通动画；
        // 它们会被随后添加的全屏大色块覆盖，因此不会出现在来电主界面上。
        kickerLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        kickerLabel.setTextColor(ContextCompat.getColor(context, R.color.tuicallkit_text_on_dark_secondary))
        kickerLabel.gravity = Gravity.CENTER

        val othersTitleLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ContextCompat.getColor(context, R.color.tuicallkit_text_on_dark_secondary))
            gravity = Gravity.CENTER
            maxLines = 1
            text = context.getString(R.string.tuicallkit_incoming_others_title)
        }
        othersStack.orientation = LinearLayout.HORIZONTAL
        othersStack.gravity = Gravity.CENTER_VERTICAL
        othersColumn.orientation = LinearLayout.VERTICAL
        othersColumn.gravity = Gravity.CENTER_HORIZONTAL
        othersColumn.isVisible = false
        othersColumn.addView(othersTitleLabel, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        val stackParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        stackParams.topMargin = 12.dp(context)
        othersColumn.addView(othersStack, stackParams)

        val slotParams = LinearLayout.LayoutParams(RINGING_AVATAR_DP.dp(context), RINGING_SLOT_DP.dp(context))
        val kickerParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        kickerParams.topMargin = 12.dp(context)
        val othersParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        othersParams.topMargin = 12.dp(context)
        centerColumn.orientation = LinearLayout.VERTICAL
        centerColumn.gravity = Gravity.CENTER_HORIZONTAL
        centerColumn.addView(identitySlot, slotParams)
        centerColumn.addView(kickerLabel, kickerParams)
        centerColumn.addView(othersColumn, othersParams)
        val centerParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)
        centerParams.marginStart = 28.dp(context)
        centerParams.marginEnd = 28.dp(context)
        addView(centerColumn, centerParams)

        installIdentity(RINGING_AVATAR_DP, RINGING_NAME_OFFSET_DP)

        // —— 全屏大色块来电界面（最后添加，覆盖上面的身份区）——
        // 上半红色「挂断」、下半绿色「接听」，各占 50% 高度，与截图一致。
        // 圆角：整个卡片外缘圆角，上下两块之间用一条细缝分隔。
        configureBlock(
            rejectBlock,
            ContextCompat.getColor(context, R.color.tuicallkit_call_red),
            topRounded = true,
            labelDropDp = REJECT_LABEL_DROP_DP
        ) { onReject?.invoke() }
        configureBlock(
            acceptBlock,
            ContextCompat.getColor(context, R.color.tuicallkit_call_green),
            topRounded = false,
            labelDropDp = 0f
        ) { onAccept?.invoke() }
        addView(rejectBlock, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(acceptBlock, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // 来电人姓名：叠在红色块顶部，白字大号；来电时 setName 会写入
        incomingNameLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
        incomingNameLabel.setTextColor(ContextCompat.getColor(context, android.R.color.white))
        incomingNameLabel.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        incomingNameLabel.gravity = Gravity.CENTER
        incomingNameLabel.maxLines = 1
        incomingNameLabel.ellipsize = TextUtils.TruncateAt.END
        addView(incomingNameLabel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        ringingBlocks.add(rejectBlock)
        ringingBlocks.add(acceptBlock)
    }

    /** 配置一个全宽大色块：纯色背景、顶部/底部圆角、按压缩放动效、点击回调。
     *  [labelDropDp] 让文字从色块正中向下偏移，红块用来和顶部姓名拉开距离。 */
    private fun configureBlock(block: FrameLayout, color: Int, topRounded: Boolean, labelDropDp: Float, action: () -> Unit) {
        val r = RADIUS.dp(context).toFloat()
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
                if (topRounded) R.string.tuicallkit_incoming_reject else R.string.tuicallkit_incoming_accept
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            setTextColor(ContextCompat.getColor(context, android.R.color.white))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        // 红块文字下移，与顶部姓名拉开距离；绿块保持正中。
        label.translationY = labelDropDp.dp(context).toFloat()
        block.addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        // 按压动效：按下缩小、抬起恢复，给出明确触摸反馈
        block.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
            }
            false
        }
        block.setOnClickListener { action() }
    }

    private fun centerRingingColumn() {
        if (height <= 0 || hasConnected) {
            return
        }
        val params = centerColumn.layoutParams as LayoutParams
        val target = (height * 0.84f / 2f - centerColumn.measuredHeight / 2f).toInt().coerceAtLeast(0)
        if (params.topMargin != target) {
            params.topMargin = target
            centerColumn.layoutParams = params
        }
    }

    private fun startPulse() {
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            avatarImage,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.05f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.05f)
        ).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        avatarImage.scaleX = 1f
        avatarImage.scaleY = 1f
    }

    private fun loadOthers(userIDs: List<String>, loadToken: Int) {
        othersStack.removeAllViews()
        for (index in userIDs.indices) {
            val imageView = ImageView(context).apply {
                setImageResource(R.drawable.tuicallkit_default_avatar)
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, 10f.dp(context).toFloat())
                    }
                }
            }
            val container = FrameLayout(context).apply {
                elevation = 5f.dp(context).toFloat()
            }
            container.addView(imageView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val size = 36.dp(context)
            val params = LinearLayout.LayoutParams(size, size)
            params.marginEnd = if (index < userIDs.size - 1) 8.dp(context) else 0
            othersStack.addView(container, params)
        }
        CallKitContactLoader.load(userIDs) { userID, _, _, bitmap ->
            if (loadToken != othersLoadToken) {
                return@load
            }
            val index = userIDs.indexOf(userID)
            if (bitmap == null || index < 0 || index >= othersStack.childCount) {
                return@load
            }
            val container = othersStack.getChildAt(index) as? FrameLayout
            (container?.getChildAt(0) as? ImageView)?.setImageBitmap(bitmap)
        }
    }

    private class PreviewShadeView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            paint.shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf(0x6B000000, 0x2E000000, 0xCC000000.toInt()),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }

    private companion object {
        const val CALLING_AVATAR_DP = 100
        const val RINGING_AVATAR_DP = 120
        const val CONNECTED_AVATAR_DP = 96
        const val RING_EXTRA_DP = 20
        const val RINGING_SLOT_DP = 156
        const val CONNECTED_ANCHOR_OFFSET_DP = 82
        const val AVATAR_ABOVE_ANCHOR_DP = 18
        const val CALLING_NAME_OFFSET_DP = 56f
        const val RINGING_NAME_OFFSET_DP = 54f
        const val NAME_SIDE_MARGIN_DP = 24
        const val STATUS_GAP_DP = 12
        const val AVATAR_RADIUS_DP = 16f
        const val CONNECTED_RADIUS_DP = 48f
        const val ACTION_OFFSET_DP = 88
        const val ACTION_BOTTOM_DP = 28
        const val RING_COLOR = 0x0AFFFFFF
        const val TRANSITION_MS = 250L
        // 全屏大色块：卡片圆角半径与姓名横幅顶部距离
        const val RADIUS = 40f
        const val NAME_TOP_DP = 120
        const val REJECT_LABEL_DROP_DP = 72f // 红块「拒绝」文字下移，与顶部姓名拉开距离
    }
}
