package com.quickcall.manager.ocr

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowMetricsCalculator
import com.quickcall.manager.model.DisplayGeometry
import com.quickcall.manager.model.FoldDisplayMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

/**
 * 삼성 갤럭시 Z 폴드5의 접은 화면(커버), 펼친 화면(메인), 화면 회전, 해상도/DPI 변경을 감지한다.
 */
class FoldDisplayMonitor(
    private val context: Context,
    private val onGeometryChanged: (DisplayGeometry) -> Unit
) {
    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var foldingJob: Job? = null
    private var lastFoldingFeature: FoldingFeature? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = emitCurrentGeometry(null)
        override fun onDisplayRemoved(displayId: Int) = emitCurrentGeometry(null)
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                emitCurrentGeometry(null)
            }
        }
    }

    fun startInActivity(activity: Activity, scope: CoroutineScope) {
        displayManager.registerDisplayListener(displayListener, null)
        emitCurrentGeometry(activity)

        foldingJob?.cancel()
        foldingJob = scope.launch {
            WindowInfoTracker.getOrCreate(activity)
                .windowLayoutInfo(activity)
                .collectLatest { layoutInfo ->
                    lastFoldingFeature = layoutInfo.displayFeatures
                        .filterIsInstance<FoldingFeature>()
                        .firstOrNull()
                    emitCurrentGeometry(activity)
                }
        }
    }

    fun stop() {
        foldingJob?.cancel()
        foldingJob = null
        try {
            displayManager.unregisterDisplayListener(displayListener)
        } catch (_: IllegalArgumentException) {
        }
    }

    fun readCurrentDisplayGeometry(activity: Activity? = null): DisplayGeometry {
        val metrics = context.resources.displayMetrics
        val densityDpi = metrics.densityDpi

        val (widthPx, heightPx) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else if (activity != null) {
            val bounds = WindowMetricsCalculator.getOrCreate()
                .computeCurrentWindowMetrics(activity)
                .bounds
            bounds.width() to bounds.height()
        } else {
            metrics.widthPixels to metrics.heightPixels
        }

        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }

        val rotationDegrees = when (display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

        val shortSidePx = min(widthPx, heightPx)
        val longSidePx = max(widthPx, heightPx)
        val aspectRatio = if (longSidePx > 0) shortSidePx.toFloat() / longSidePx.toFloat() else 0f

        // Z 폴드5: 커버 화면은 약 23.1:9(단변/장변 비율 < 0.55), 펼친 메인 화면은 약 21.6:18(비율 >= 0.65)
        val foldMode = when {
            lastFoldingFeature != null -> FoldDisplayMode.UNFOLDED_MAIN
            aspectRatio >= 0.65f -> FoldDisplayMode.UNFOLDED_MAIN
            aspectRatio > 0f -> FoldDisplayMode.COVER_SCREEN
            else -> FoldDisplayMode.UNKNOWN
        }

        return DisplayGeometry(
            widthPx = widthPx,
            heightPx = heightPx,
            densityDpi = densityDpi,
            rotationDegrees = rotationDegrees,
            foldMode = foldMode,
            isLandscape = widthPx > heightPx
        )
    }

    fun emitCurrentGeometry(activity: Activity?) {
        onGeometryChanged(readCurrentDisplayGeometry(activity))
    }
}
