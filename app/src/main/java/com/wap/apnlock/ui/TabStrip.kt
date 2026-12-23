package com.wap.apnlock.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.annotation.RequiresApi
import androidx.core.view.ViewCompat
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.wap.apnlock.R

/**
 * 导航栏标签条。静止时是灰色选中块；按住或滑动时变成放大镜：
 * 超出导航栏、放大内容，边缘带折射和色散（Android 13+）。
 */
class TabStrip(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val d = resources.displayMetrics.density
    private val tabs = mutableListOf<Pair<Drawable, String>>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11 * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val lens = RectF()
    private val path = Path()
    private var selected = 0
    private var position = 0f // 选中块所在位置，以标签序号计
    private var lift = 0f // 0 静止，1 放大镜
    private var content: Bitmap? = null
    private var glass: Any? = null
    var onSelect: (Int) -> Unit = {}

    private fun spring(stiffness: Float, damping: Float, step: Float, set: (Float) -> Unit) =
        SpringAnimation(FloatValueHolder()).apply {
            spring = SpringForce().setStiffness(stiffness).setDampingRatio(damping)
            minimumVisibleChange = step
            addUpdateListener { _, v, _ -> set(v); invalidate() }
        }

    private val move = spring(420f, 0.72f, 0.002f) { position = it }
    private val rise = spring(600f, 0.6f, 0.005f) { lift = it }
    private val settle = Runnable { rise.animateToFinalPosition(0f) }

    init {
        isClickable = true
        isFocusable = true
    }

    fun setTabs(items: List<Pair<Int, String>>) {
        tabs.clear()
        items.forEachIndexed { i, (icon, label) ->
            tabs += context.getDrawable(icon)!!.mutate() to label
            ViewCompat.addAccessibilityAction(this, label) { _, _ -> select(i); true }
        }
        describe()
        invalidate()
    }

    private fun describe() {
        contentDescription = tabs.getOrNull(selected)?.let { "导航栏，当前：${it.second}" }
    }

    private val inset get() = 5 * d
    private val tabWidth get() = (width - 2 * inset) / tabs.size.coerceAtLeast(1)

    private fun go(to: Float) {
        move.setStartValue(position)
        move.animateToFinalPosition(to)
    }

    fun select(index: Int) {
        val changed = index != selected
        selected = index
        go(index.toFloat())
        describe()
        if (changed) onSelect(index)
    }

    private fun drawTabs(c: Canvas, color: Int) {
        text.color = color
        tabs.forEachIndexed { i, (icon, label) ->
            val x = inset + tabWidth * (i + 0.5f)
            val top = height / 2f - 21 * d
            icon.setTint(color)
            icon.setBounds((x - 12 * d).toInt(), top.toInt(), (x + 12 * d).toInt(), (top + 24 * d).toInt())
            icon.draw(c)
            c.drawText(label, x, top + 39 * d, text)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        content = null
    }

    override fun onDraw(c: Canvas) {
        if (tabs.isEmpty() || width == 0) return
        val blue = context.getColor(R.color.blue)
        val label = context.getColor(R.color.label)
        val up = lift.coerceIn(0f, 1.2f)
        val grow = 11 * d * up
        val left = inset + position * tabWidth
        lens.set(left - grow, inset - grow, left + tabWidth + grow, height - inset + grow)
        val radius = lens.height() / 2
        path.rewind()
        path.addRoundRect(lens, radius, radius, Path.Direction.CW)

        c.save()
        c.clipOutPath(path)
        drawTabs(c, label)
        c.restore()

        // 静止状态：灰色选中块 + 蓝色内容
        val rest = (1 - up).coerceIn(0f, 1f)
        if (rest > 0) {
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.color = context.getColor(R.color.pill)
            paint.alpha = (paint.alpha * rest).toInt()
            c.drawRoundRect(lens, radius, radius, paint)
            c.save()
            c.clipPath(path)
            drawTabs(c, blue)
            c.restore()
        }
        if (up > 0.01f) drawLens(c, up.coerceAtMost(1f), radius, blue)
    }

    private fun drawLens(c: Canvas, amount: Float, radius: Float, blue: Int) {
        val alpha = (255 * (amount * 2).coerceAtMost(1f)).toInt()
        val card = context.getColor(R.color.card)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = card
        paint.alpha = alpha
        paint.setShadowLayer(10 * d, 0f, 3 * d, 0x30000000)
        c.drawRoundRect(lens, radius, radius, paint)
        paint.clearShadowLayer()

        if (Build.VERSION.SDK_INT >= 33 && c.isHardwareAccelerated) {
            refract(c, amount, alpha, card, blue)
        } else {
            c.save()
            c.clipPath(path)
            c.scale(1 + 0.15f * amount, 1 + 0.15f * amount, lens.centerX(), lens.centerY())
            drawTabs(c, blue)
            c.restore()
        }
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = d
        paint.color = context.getColor(R.color.glassEdge)
        paint.alpha = (paint.alpha * amount).toInt()
        c.drawRoundRect(lens, radius, radius, paint)
    }

    @RequiresApi(33)
    private fun refract(c: Canvas, amount: Float, alpha: Int, card: Int, blue: Int) {
        val image = content ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            canvas.drawColor(card)
            drawTabs(canvas, blue)
            content = it
        }
        val shader = glass as RuntimeShader? ?: RuntimeShader(LENS).also { glass = it }
        shader.setInputShader("content", BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        shader.setFloatUniform("origin", lens.left, lens.top)
        shader.setFloatUniform("size", lens.width(), lens.height())
        shader.setFloatUniform("amount", amount)
        paint.style = Paint.Style.FILL
        paint.color = -1
        paint.alpha = alpha
        paint.shader = shader
        c.save()
        c.translate(lens.left, lens.top)
        c.drawRect(0f, 0f, lens.width(), lens.height(), paint)
        c.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (tabs.isEmpty() || width == 0) return false
        val index = ((e.x - inset) / tabWidth).toInt().coerceIn(tabs.indices)
        val at = ((e.x - inset) / tabWidth - 0.5f).coerceIn(0f, tabs.size - 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(settle)
                rise.animateToFinalPosition(1f)
                go(index.toFloat())
            }
            MotionEvent.ACTION_MOVE -> go(at)
            MotionEvent.ACTION_UP -> {
                select(index)
                postDelayed(settle, 220)
            }
            MotionEvent.ACTION_CANCEL -> {
                go(selected.toFloat())
                postDelayed(settle, 100)
            }
        }
        return true
    }

    private companion object {
        const val LENS = """
            uniform shader content;
            uniform float2 origin;
            uniform float2 size;
            uniform float amount;

            half4 main(float2 xy) {
                float2 c = size * 0.5;
                float r = c.y;
                float2 p = xy - c;
                float2 q = p - float2(clamp(p.x, r - c.x, c.x - r), 0.0);
                float len = length(q);
                float d = len - r;
                if (d > 0.0) return half4(0.0);
                float2 n = q / max(len, 0.001);
                float edge = clamp(1.0 + d / (r * 0.6), 0.0, 1.0);
                float2 bend = n * edge * edge * edge * r * 0.6 * amount;
                float2 base = origin + c + p / (1.0 + 0.16 * amount) + bend;
                float2 split = bend * 0.22;
                half4 color = content.eval(base);
                color.r = content.eval(base + split).r;
                color.b = content.eval(base - split).b;
                color.rgb += half3(pow(edge, 8.0) * 0.12);
                return color * clamp(-d, 0.0, 1.0);
            }
        """
    }
}
