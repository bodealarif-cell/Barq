package sa.barq.app.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.journeyapps.barcodescanner.CaptureActivity

/**
 * ماسح رمز الاقتران بواجهة برق: طولي دايماً، وإطار مسح على شكل شعار برق (مربع بزاويتين مقصوصتين
 * وفي وسطه الصاعقة)، عشان المستخدم يعرف يحط الرمز فين بالظبط.
 */
class QrScanActivity : CaptureActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        // نطفي إطار المكتبة الافتراضي (وشعاع الليزر) عشان مايبقاش فيه إطارين فوق بعض
        hideDefaultViewfinder(findViewById(android.R.id.content))
        addContentView(ScanFrameView(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun hideDefaultViewfinder(v: View?) {
        if (v is com.journeyapps.barcodescanner.ViewfinderView) { v.visibility = View.GONE; return }
        if (v is ViewGroup) for (i in 0 until v.childCount) hideDefaultViewfinder(v.getChildAt(i))
    }
}

/** طبقة الرسم فوق الكاميرا: تعتيم حول الإطار، وإطار شعار برق، والصاعقة، وسطر إرشاد. */
private class ScanFrameView(ctx: Context) : View(ctx) {
    private val ink = Color.parseColor("#0C0D10")
    private val volt = Color.parseColor("#FFC21A")
    private val bone = Color.parseColor("#F2EFE6")

    private val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; alpha = 175 }
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = volt
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(10f)
        color = volt
        alpha = 45
        strokeJoin = Paint.Join.ROUND
    }
    private val bolt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
        color = bone
        alpha = 150
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bone
        textSize = dp(14f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    /** مربع بزاويتين مقصوصتين (أعلى-يسار وأسفل-يمين) — نفس شكل شعار برق. */
    private fun slashPath(r: RectF, cut: Float): Path = Path().apply {
        moveTo(r.left + cut, r.top)
        lineTo(r.right, r.top)
        lineTo(r.right, r.bottom - cut)
        lineTo(r.right - cut, r.bottom)
        lineTo(r.left, r.bottom)
        lineTo(r.left, r.top + cut)
        close()
    }

    /** مسار الصاعقة (شعار برق) بإحداثيات أندرويد — نفس نسب الشعار في الواجهة. */
    private fun boltPath(height: Float, left: Float, top: Float): Path {
        val s = height / 96f
        val pts = floatArrayOf(36f, 0f, 0f, 54f, 24f, 54f, 18f, 96f, 56f, 38f, 32f, 38f)
        return Path().apply {
            moveTo(left + pts[0] * s, top + pts[1] * s)
            var i = 2
            while (i < pts.size) {
                lineTo(left + pts[i] * s, top + pts[i + 1] * s)
                i += 2
            }
            close()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val side = minOf(width, height) * 0.68f
        val left = (width - side) / 2f
        // الإطار أعلى شوية من النص، ووسط الشاشة رأسياً
        val top = (height - side) / 2f - dp(28f)
        val box = RectF(left, top, left + side, top + side)
        val cut = side * 0.16f

        // تعتيم كل الشاشة ما عدا مربع المسح (قاعدة even-odd)
        val hole = slashPath(box, cut)
        val mask = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            addPath(hole)
        }
        canvas.drawPath(mask, scrim)

        canvas.drawPath(hole, glow)
        canvas.drawPath(hole, frame)

        // صاعقة برق مفرّغة في النص — نفس شعار الديسكتوب
        val h = side * 0.42f
        val p = boltPath(h, box.centerX() - h * 56f / 96f / 2f, box.centerY() - h / 2f)
        canvas.drawPath(p, bolt)

        val hint = "حط رمز الحاسوب جوّه الإطار"
        canvas.drawText(hint, box.centerX(), box.bottom + dp(46f), text)
        val sub = "الرمز بيوصّل الجهازين — والشبكة هي الطريق"
        text.textSize = dp(11f)
        text.alpha = 150
        canvas.drawText(sub, box.centerX(), box.bottom + dp(66f), text)
        text.alpha = 255
        text.textSize = dp(14f)
    }
}
