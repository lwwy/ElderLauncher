package com.example.elderlauncher.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.widget.CompoundButton

/**
 * 设置页用的「静态开关」：外观是开关，但点击后瞬间切换到位——没有滑块位移动画、
 * 没有按压水波纹，彻底静态。配色黑白灰：未选中=灰轨道+灰边白滑块，选中=近黑轨道+白滑块。
 *
 * 直接继承 [CompoundButton]：它的 setChecked 本身不带动画（动画是 SwitchCompat 加的），
 * 且天然支持 setOnCheckedChangeListener { _, v -> ... } 与 isChecked，语义完整。
 * 注意绑定处需用 findViewById<StaticSwitch> 而非 SwitchCompat。
 */
class StaticSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : CompoundButton(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = context.resources.displayMetrics.density

    private val trackOff = Color.parseColor("#BDBDC2")
    private val trackOn = Color.parseColor("#3A3A3C")
    private val thumbFill = Color.WHITE
    private val thumbStrokeOff = Color.parseColor("#757575")
    private val thumbStrokeOn = Color.parseColor("#3A3A3C")

    private fun dp(v: Float) = (v * density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 轨道 46x26dp，滑块略超出，左右留出滑块半径余量
        val w = resolveSize(dp(52f), widthMeasureSpec)
        val h = resolveSize(dp(32f), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val trackH = h * 0.54f
        val top = (h - trackH) / 2f
        val bottom = top + trackH
        val radius = trackH / 2f

        // 轨道
        paint.style = Paint.Style.FILL
        paint.color = if (isChecked) trackOn else trackOff
        canvas.drawRoundRect(RectF(0f, top, w, bottom), radius, radius, paint)

        // 滑块：关闭靠左、开启靠右，位置瞬间切换（无动画）
        val thumbR = radius - dp(1f)
        val cx = if (isChecked) w - radius else radius
        val cy = h / 2f
        paint.style = Paint.Style.FILL
        paint.color = thumbFill
        canvas.drawCircle(cx, cy, thumbR, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.5f).toFloat()
        paint.color = if (isChecked) thumbStrokeOn else thumbStrokeOff
        canvas.drawCircle(cx, cy, thumbR, paint)
        paint.style = Paint.Style.FILL
    }

    override fun toggle() {
        isChecked = !isChecked
    }
}
