package com.barokey.keyboard.capture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View

/** Shows the capture and lets a finger draw on it. Strokes live in image coordinates. */
@SuppressLint("ViewConstructor")
class SketchView(context: Context, private val source: Bitmap) : View(context) {

    private class Stroke(val path: Path, val color: Int)

    var penColor: Int = Color.rgb(255, 59, 48)
    var onStrokesChanged: (() -> Unit)? = null
    val hasStrokes: Boolean get() = strokes.isNotEmpty()

    private val strokes = mutableListOf<Stroke>()
    private val imageMatrix = Matrix()
    private val inverse = Matrix()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = minOf(source.width, source.height) * 0.009f
    }
    private val point = FloatArray(2)
    private var lastX = 0f
    private var lastY = 0f
    private var drawing = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val scale = minOf(w.toFloat() / source.width, h.toFloat() / source.height)
        imageMatrix.setScale(scale, scale)
        imageMatrix.postTranslate((w - source.width * scale) / 2f, (h - source.height * scale) / 2f)
        imageMatrix.invert(inverse)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.concat(imageMatrix)
        canvas.clipRect(0, 0, source.width, source.height)
        drawContent(canvas)
        canvas.restore()
    }

    private fun drawContent(canvas: Canvas) {
        canvas.drawBitmap(source, 0f, 0f, bitmapPaint)
        for (stroke in strokes) {
            pen.color = stroke.color
            canvas.drawPath(stroke.path, pen)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                toImage(event.x, event.y)
                val path = Path().apply {
                    moveTo(point[0], point[1])
                    lineTo(point[0] + 0.1f, point[1]) // a tap leaves a dot
                }
                strokes += Stroke(path, penColor)
                lastX = point[0]
                lastY = point[1]
                drawing = true
                onStrokesChanged?.invoke()
            }
            MotionEvent.ACTION_MOVE -> if (drawing) {
                for (i in 0 until event.historySize) extend(event.getHistoricalX(i), event.getHistoricalY(i))
                extend(event.x, event.y)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP -> drawing = false
            MotionEvent.ACTION_CANCEL -> if (drawing) {
                drawing = false
                undo()
            }
        }
        invalidate()
        return true
    }

    private fun extend(x: Float, y: Float) {
        toImage(x, y)
        strokes.last().path.quadTo(lastX, lastY, (lastX + point[0]) / 2f, (lastY + point[1]) / 2f)
        lastX = point[0]
        lastY = point[1]
    }

    private fun toImage(x: Float, y: Float) {
        point[0] = x
        point[1] = y
        inverse.mapPoints(point)
    }

    fun undo() {
        if (strokes.isEmpty()) return
        strokes.removeAt(strokes.size - 1)
        drawing = false
        onStrokesChanged?.invoke()
        invalidate()
    }

    fun render(): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        drawContent(Canvas(out))
        return out
    }
}
