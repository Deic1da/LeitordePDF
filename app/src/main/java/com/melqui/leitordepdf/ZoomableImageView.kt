package com.melqui.leitordepdf

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.view.VelocityTracker
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.GestureDetectorCompat
import kotlin.math.min

class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {

    private val baseMatrix = Matrix()
    private val userMatrix = Matrix()
    private val drawMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    private val scaleDetector = ScaleGestureDetector(context, ScaleListener())
    private val gestureDetector = GestureDetectorCompat(context, GestureListener())
    private val scroller = OverScroller(context, DecelerateInterpolator())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var normalizedScale = 1f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false
    private var hasMovedEnough = false
    private var velocityTracker: VelocityTracker? = null
    private var zoomAnimator: ValueAnimator? = null
    private var flingLastX = 0
    private var flingLastY = 0

    private val minScale = 1f
    private val maxScale = 6f
    private val doubleTapScale = 2.2f

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
        isFocusable = true
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        resetZoomState()
        post { fitImageToView() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitImageToView()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawable == null) return super.onTouchEvent(event)

        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        velocityTracker = (velocityTracker ?: VelocityTracker.obtain()).also { tracker ->
            tracker.addMovement(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopFling()
                zoomAnimator?.cancel()
                parent?.requestDisallowInterceptTouchEvent(false)
                lastTouchX = event.x
                lastTouchY = event.y
                isDragging = true
                hasMovedEnough = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Multi-touch must stay in this view so pinch zoom is always captured.
                stopFling()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (scaleDetector.isInProgress) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                if (isDragging) {
                    val deltaX = event.x - lastTouchX
                    val deltaY = event.y - lastTouchY
                    if (!hasMovedEnough) {
                        hasMovedEnough = (kotlin.math.abs(deltaX) > touchSlop || kotlin.math.abs(deltaY) > touchSlop)
                    }
                    if (normalizedScale > minScale) {
                        userMatrix.postTranslate(deltaX, deltaY)
                        fixTranslation()
                        applyCurrentMatrix()
                        parent?.requestDisallowInterceptTouchEvent(true)
                    } else {
                        // Let RecyclerView scroll when image is not zoomed.
                        parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                if (event.actionMasked == MotionEvent.ACTION_UP && normalizedScale > minScale) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val vy = velocityTracker?.yVelocity ?: 0f
                    if (kotlin.math.abs(vx) > MIN_FLING_VELOCITY || kotlin.math.abs(vy) > MIN_FLING_VELOCITY) {
                        startFling(vx, vy)
                    }
                }
                if (normalizedScale <= minScale) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                if (!hasMovedEnough) {
                    performClick()
                }
                recycleVelocityTracker()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2 && normalizedScale <= minScale) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    private fun startFling(velocityX: Float, velocityY: Float) {
        stopFling()
        val startX = getUserTranslationX().toInt()
        val startY = getUserTranslationY().toInt()
        scroller.fling(
            startX,
            startY,
            velocityX.toInt(),
            velocityY.toInt(),
            Int.MIN_VALUE / 4,
            Int.MAX_VALUE / 4,
            Int.MIN_VALUE / 4,
            Int.MAX_VALUE / 4
        )
        flingLastX = startX
        flingLastY = startY
        postOnAnimation(flingRunnable)
    }

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (!scroller.computeScrollOffset()) return
            val currX = scroller.currX
            val currY = scroller.currY
            val deltaX = (currX - flingLastX).toFloat()
            val deltaY = (currY - flingLastY).toFloat()
            flingLastX = currX
            flingLastY = currY

            userMatrix.postTranslate(deltaX, deltaY)
            fixTranslation()
            applyCurrentMatrix()
            postOnAnimation(this)
        }
    }

    private fun stopFling() {
        if (!scroller.isFinished) {
            scroller.forceFinished(true)
        }
        removeCallbacks(flingRunnable)
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun fitImageToView() {
        val d = drawable ?: return
        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()
        if (viewWidth <= 0f || viewHeight <= 0f) return

        val drawableWidth = d.intrinsicWidth.toFloat()
        val drawableHeight = d.intrinsicHeight.toFloat()
        if (drawableWidth <= 0f || drawableHeight <= 0f) return

        baseMatrix.reset()
        val scale = min(viewWidth / drawableWidth, viewHeight / drawableHeight)
        val dx = (viewWidth - drawableWidth * scale) * 0.5f
        val dy = (viewHeight - drawableHeight * scale) * 0.5f
        baseMatrix.postScale(scale, scale)
        baseMatrix.postTranslate(dx, dy)

        if (normalizedScale <= minScale) {
            userMatrix.reset()
            normalizedScale = minScale
        } else {
            fixTranslation()
        }
        applyCurrentMatrix()
    }

    private fun applyCurrentMatrix() {
        drawMatrix.set(baseMatrix)
        drawMatrix.postConcat(userMatrix)
        imageMatrix = drawMatrix
    }

    private fun fixTranslation() {
        val rect = getImageRect()
        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()

        var deltaX = 0f
        var deltaY = 0f

        if (rect.width() <= viewWidth) {
            deltaX = (viewWidth - rect.width()) * 0.5f - rect.left
        } else {
            if (rect.left > 0f) deltaX = -rect.left
            if (rect.right < viewWidth) deltaX = viewWidth - rect.right
        }

        if (rect.height() <= viewHeight) {
            deltaY = (viewHeight - rect.height()) * 0.5f - rect.top
        } else {
            if (rect.top > 0f) deltaY = -rect.top
            if (rect.bottom < viewHeight) deltaY = viewHeight - rect.bottom
        }

        userMatrix.postTranslate(deltaX, deltaY)
    }

    private fun getImageRect(): RectF {
        val d = drawable ?: return RectF()
        val rect = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        drawMatrix.set(baseMatrix)
        drawMatrix.postConcat(userMatrix)
        drawMatrix.mapRect(rect)
        return rect
    }

    private fun resetZoomState() {
        stopFling()
        zoomAnimator?.cancel()
        normalizedScale = minScale
        userMatrix.reset()
        applyCurrentMatrix()
    }

    private fun getUserTranslationX(): Float {
        userMatrix.getValues(matrixValues)
        return matrixValues[Matrix.MTRANS_X]
    }

    private fun getUserTranslationY(): Float {
        userMatrix.getValues(matrixValues)
        return matrixValues[Matrix.MTRANS_Y]
    }

    private fun animateToScale(targetScale: Float, focusX: Float, focusY: Float) {
        val clampedTarget = targetScale.coerceIn(minScale, maxScale)
        if (kotlin.math.abs(clampedTarget - normalizedScale) < 0.01f) return

        stopFling()
        zoomAnimator?.cancel()
        val startScale = normalizedScale
        zoomAnimator = ValueAnimator.ofFloat(startScale, clampedTarget).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                val newScale = animator.animatedValue as Float
                val delta = newScale / normalizedScale
                normalizedScale = newScale
                userMatrix.postScale(delta, delta, focusX, focusY)
                fixTranslation()
                applyCurrentMatrix()
            }
            start()
        }
    }

    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onDoubleTap(e: MotionEvent): Boolean {
            val target = if (normalizedScale <= minScale + 0.05f) {
                doubleTapScale
            } else {
                minScale
            }
            animateToScale(target, e.x, e.y)
            parent?.requestDisallowInterceptTouchEvent(target > minScale)
            return true
        }
    }

    private inner class ScaleListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (drawable == null) return false
            val scaleFactor = detector.scaleFactor
            val targetScale = (normalizedScale * scaleFactor).coerceIn(minScale, maxScale)
            val deltaScale = targetScale / normalizedScale
            normalizedScale = targetScale

            userMatrix.postScale(deltaScale, deltaScale, detector.focusX, detector.focusY)
            fixTranslation()
            applyCurrentMatrix()

            parent?.requestDisallowInterceptTouchEvent(normalizedScale > minScale)
            return true
        }
    }

    companion object {
        private const val MIN_FLING_VELOCITY = 350f
    }
}
