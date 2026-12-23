package com.quickcall.manager.accessibility

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout

/**
 * 설정 화면(배너·LED 탭) 내부에 직접 임베드되는 실시간 8모듈 광학 LED 바 미리보기 뷰.
 * attach/detach 생명주기에 맞춰 ValueAnimator를 자동 시작·정지하여 메모리 누수를 방지한다.
 */
class LiveOpticalPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val lightbarView = BannerSpecRenderer.OpticalLightbarView(
        context,
        BannerSpecRenderer.UrgentVisualConfig(),
        false
    )
    private var animator: ValueAnimator? = null

    init {
        clipChildren = false
        clipToPadding = false
        addView(
            lightbarView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    fun updateConfig(config: BannerSpecRenderer.UrgentVisualConfig, calm: Boolean = config.calmMode) {
        lightbarView.updateConfig(config, calm)
        if (calm) {
            animator?.cancel()
            animator = null
        } else if (isAttachedToWindow && animator == null) {
            startAnim()
        }
    }

    private fun startAnim() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 100f).apply {
            duration = 60_000L
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { va ->
                lightbarView.updatePhase(va.animatedValue as Float)
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnim()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}
