package com.quickcall.manager.accessibility

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * 렌즈·광원 16종 선택 타일 내부에 실제 Canvas 광학 기호 아이콘을 그리는 전용 뷰.
 */
class OpticalLensIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var lensStyle: String = "triangle"
    private var tintColor: Int = Color.parseColor("#94A3B8")
    private val path = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xEE050811.toInt()
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    fun setLens(style: String, color: Int) {
        lensStyle = style
        tintColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = min(w, h) * 0.40f
        fillPaint.color = tintColor
        strokePaint.strokeWidth = (resources.displayMetrics.density * 0.9f).coerceAtLeast(1.0f)
        BannerSpecRenderer.drawOpticalLensGlyph(
            canvas = canvas,
            style = lensStyle,
            cx = w * 0.5f,
            cy = h * 0.5f,
            s = s,
            fillPaint = fillPaint,
            strokePaint = strokePaint,
            path = path,
            modIdx = 0,
            cutoutColor = 0xFF070D19.toInt(),
            triFlashPhase = -1f
        )
    }
}
