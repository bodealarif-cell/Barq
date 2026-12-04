package sa.barq.app.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Build
import sa.barq.app.MainActivity
import sa.barq.app.R
import java.util.concurrent.atomic.AtomicInteger

/**
 * كل إشعارات برق. تستخدم واجهات أندرويد الأصلية مباشرة، وتبقى بسيطة وواضحة:
 *  - إشعار دائم (خفيف) أثناء النقل أو عمل برق في الخلفية، فيه نسبة التقدم وزر إلغاء/إيقاف.
 *  - تنبيهات منبثقة (Heads-up) عند اكتمال الاستلام أو الإرسال أو فشله أو وصول طلب إرسال.
 * ملاحظة: شكل الإشعار الخارجي (شفافية/تغبيش) يرسمه نظام أندرويد نفسه ولا يتحكم فيه التطبيق.
 */
object Notifier {
    const val CH_SERVICE = "barq_service"
    const val CH_EVENTS = "barq_events"
    const val ID_FG = 1001
    const val ID_INCOMING = 1999
    const val EXTRA_OPEN = "barq_open"

    const val OPEN_HOME = "home"
    const val OPEN_TRANSFER = "transfer"
    const val OPEN_RECEIVED = "received"
    const val OPEN_PC = "pc"

    const val VOLT = 0xFFFFC21A.toInt()
    const val ARC = 0xFF6FE3D0.toInt()
    const val OK = 0xFF6BE39A.toInt()
    const val DANGER = 0xFFFF6B5B.toInt()

    private val nextEventId = AtomicInteger(2000)
    @Volatile private var largeIcon: Bitmap? = null

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "النقل الجاري", NotificationManager.IMPORTANCE_LOW).apply {
                description = "يظهر أثناء النقل وعندما يعمل برق في الخلفية"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_EVENTS, "تنبيهات برق", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "اكتمال النقل أو فشله، وطلبات الإرسال الواردة"
                setShowBadge(true)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    /** هل يستطيع برق إظهار الإشعارات الآن؟ */
    fun canNotify(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return ctx.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: false
    }

    // ───── مساعدات ─────
    /** أيقونة التطبيق كبيرة داخل الإشعار (مثل أيقونة التطبيق في إشعارات آيفون). */
    private fun appIcon(ctx: Context): Bitmap? {
        largeIcon?.let { return it }
        return try {
            val d = ctx.getDrawable(R.mipmap.ic_launcher) ?: return null
            val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 128, 128)
            d.draw(Canvas(bmp))
            largeIcon = bmp
            bmp
        } catch (_: Exception) { null }
    }

    private fun openIntent(ctx: Context, target: String): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .setAction("sa.barq.app.OPEN")
            .putExtra(EXTRA_OPEN, target)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(ctx, target.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun serviceAction(ctx: Context, action: String, label: String): Notification.Action {
        val i = Intent(ctx, BarqService::class.java).setAction(action)
        val pi = PendingIntent.getService(ctx, action.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stat_barq), label, pi).build()
    }

    fun formatSize(n: Long): String = when {
        n < 0 -> "حجم غير معروف"
        n < 1024L -> "$n بايت"
        n < 1024L * 1024L -> "%.1f كيلوبايت".format(n / 1024.0)
        n < 1024L * 1024L * 1024L -> "%.1f ميجابايت".format(n / (1024.0 * 1024.0))
        else -> "%.2f جيجابايت".format(n / (1024.0 * 1024.0 * 1024.0))
    }

    private fun base(ctx: Context, channel: String, title: String, text: String, accent: Int, open: String): Notification.Builder {
        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_barq)
            .setColor(accent)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSubText("برق")
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openIntent(ctx, open))
        appIcon(ctx)?.let { b.setLargeIcon(it) }
        return b
    }

    // ───── الإشعار الدائم (الخدمة) ─────
    /**
     * [progress] من 0 إلى 100 أو null بلا شريط. [withCancel] يظهر "إلغاء" أثناء النقل.
     */
    fun foreground(
        ctx: Context, title: String, text: String, accent: Int,
        progress: Int?, indeterminate: Boolean, withCancel: Boolean, open: String
    ): Notification {
        val b = base(ctx, CH_SERVICE, title, text, accent, open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setShowWhen(false)
        if (progress != null || indeterminate) b.setProgress(100, progress ?: 0, indeterminate)
        if (withCancel) b.addAction(serviceAction(ctx, BarqService.ACTION_CANCEL, "إلغاء النقل"))
        b.addAction(serviceAction(ctx, BarqService.ACTION_STOP, "إيقاف برق"))
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    // ───── تنبيهات الأحداث ─────
    /** تنبيه منبثق (اكتمل/فشل). يرجع رقم التنبيه. */
    fun event(ctx: Context, title: String, text: String, accent: Int, open: String) {
        if (!canNotify(ctx)) return
        val n = base(ctx, CH_EVENTS, title, text, accent, open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setShowWhen(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java)?.notify(nextEventId.getAndIncrement(), n)
    }

    /** طلب إرسال وارد من الحاسوب أو جوال آخر: قبول / رفض من الإشعار نفسه. */
    fun incoming(ctx: Context, title: String, text: String) {
        if (!canNotify(ctx)) return
        val n = base(ctx, CH_EVENTS, title, text, ARC, OPEN_PC)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setTimeoutAfter(60_000L)
            .addAction(serviceAction(ctx, BarqService.ACTION_ACCEPT, "قبول"))
            .addAction(serviceAction(ctx, BarqService.ACTION_REJECT, "رفض"))
            .build()
        ctx.getSystemService(NotificationManager::class.java)?.notify(ID_INCOMING, n)
    }

    fun clearIncoming(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(ID_INCOMING)
    }

    fun clearAll(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.apply { cancel(ID_FG); cancel(ID_INCOMING) }
    }
}
