package sa.barq.app.background

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import sa.barq.app.BarqApp
import sa.barq.app.BarqEngine
import sa.barq.app.Mode
import sa.barq.app.lan.LanEngine
import sa.barq.app.lan.LanPhase

/**
 * خدمة أمامية تُبقي برق شغّالاً عند الخروج منه: النقل يكمل، والاستقبال يبقى مفتوحاً، وتصدر إشعارات
 * الاكتمال والفشل والطلبات الواردة. تتوقف وحدها حين لا يبقى شيء شغّال.
 */
class BarqService : Service() {
    companion object {
        const val ACTION_STOP = "sa.barq.app.action.STOP"
        const val ACTION_CANCEL = "sa.barq.app.action.CANCEL"
        const val ACTION_ACCEPT = "sa.barq.app.action.ACCEPT"
        const val ACTION_REJECT = "sa.barq.app.action.REJECT"

        /** يُستدعى من الشاشة (والتطبيق ظاهر) عند بدء نقل أو استقبال. */
        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, BarqService::class.java)) } catch (_: Exception) { }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val app: BarqApp get() = application as BarqApp
    private var alive = false
    private var first = true
    private var idleTicks = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    // الحالة السابقة لرصد التحولات (انتهى؟ فشل؟ وصل طلب؟)
    private var pWdDone = false
    private var pWdFailed = false
    private var pLan = LanPhase.IDLE
    private var pIncoming: String? = null

    private val tick = object : Runnable {
        override fun run() {
            if (!alive) return
            try { step() } catch (_: Exception) { }
            if (alive) handler.postDelayed(this, 700)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promote(buildForeground())
        when (intent?.action) {
            ACTION_STOP -> { stopEverything(); return START_NOT_STICKY }
            ACTION_CANCEL -> {
                app.lan.cancel()
                if (app.engine.isActive && app.engine.connected) app.engine.stop()
            }
            ACTION_ACCEPT -> { app.lan.respond(true); Notifier.clearIncoming(this) }
            ACTION_REJECT -> { app.lan.respond(false); Notifier.clearIncoming(this) }
        }
        if (!alive) { alive = true; handler.post(tick) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        alive = false
        handler.removeCallbacks(tick)
        setLocks(false)
        super.onDestroy()
    }

    /** يجب أن نصبح "أمامية" خلال ثوانٍ من بدء الخدمة وإلا أغلقها النظام. */
    private fun promote(n: Notification) {
        try {
            startForeground(Notifier.ID_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (_: Exception) {
            try {
                startForeground(Notifier.ID_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } catch (_: Exception) {
                stopSelf()
            }
        }
    }

    private fun stopEverything() {
        alive = false
        handler.removeCallbacks(tick)
        app.engine.stop()
        app.lan.stop()
        setLocks(false)
        Notifier.clearAll(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun step() {
        val e = app.engine
        val lan = app.lan
        val wdWorking = e.isActive && !e.done && !e.failed
        val wdTransferring = wdWorking && e.connected
        val lanTransferring = lan.running && lan.phase == LanPhase.ACTIVE

        if (first) {
            pWdDone = e.done; pWdFailed = e.failed; pLan = lan.phase; pIncoming = incomingKey(lan)
            first = false
        } else {
            detectEvents(e, lan)
        }

        setLocks(wdTransferring || lanTransferring)
        getSystemService(NotificationManager::class.java)?.notify(Notifier.ID_FG, buildForeground())

        if (wdWorking || lan.running) {
            idleTicks = 0
        } else if (++idleTicks >= 12) {
            // لا شيء شغّال: نترك الإشعارات الأخيرة (اكتمل/فشل) ونغلق الخدمة
            alive = false
            handler.removeCallbacks(tick)
            setLocks(false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    // ───── الإشعار الدائم ─────
    private fun buildForeground(): Notification {
        val e = app.engine
        val lan = app.lan
        if (lan.running && lan.phase == LanPhase.ACTIVE) {
            val known = lan.totalBytes > 0
            val pct = if (known) (lan.doneBytes * 100 / lan.totalBytes).toInt().coerceIn(0, 100) else null
            val parts = listOfNotNull(
                pct?.let { "$it%" },
                if (lan.speed > 0) "%.1f ميجابت/ث".format(lan.speed * 8 / 1e6) else null,
                lan.fileName.ifBlank { null }
            )
            return Notifier.foreground(
                this,
                (if (lan.sending) "يرسل إلى " else "يستقبل من ") + lan.peerName,
                parts.joinToString(" • ").ifEmpty { "جارٍ النقل…" },
                if (lan.sending) Notifier.VOLT else Notifier.ARC,
                pct, !known, true, Notifier.OPEN_PC
            )
        }
        if (e.isActive && e.connected && !e.done && !e.failed) {
            val sending = e.mode == Mode.SEND
            val pct = if (e.progressIndeterminate) null else (e.progress * 100).toInt().coerceIn(0, 100)
            val parts = listOfNotNull(
                pct?.let { "$it%" },
                e.speed.ifBlank { null },
                e.currentFile.ifBlank { null }
            )
            val who = if (sending) e.peerName else e.senderName
            return Notifier.foreground(
                this,
                (if (sending) "يرسل" else "يستقبل") + (if (who.isNotBlank()) (if (sending) " إلى " else " من ") + who else ""),
                parts.joinToString(" • ").ifEmpty { "جارٍ النقل…" },
                if (sending) Notifier.VOLT else Notifier.ARC,
                pct, pct == null, true, Notifier.OPEN_TRANSFER
            )
        }
        if (e.isActive && !e.done && !e.failed) {
            val receiving = e.mode == Mode.RECEIVE
            return Notifier.foreground(
                this, "برق يعمل في الخلفية",
                if (receiving) "جاهز للاستقبال — خلّ المرسل يختارك" else "نبحث عن الأجهزة القريبة…",
                if (receiving) Notifier.ARC else Notifier.VOLT,
                null, false, false, Notifier.OPEN_TRANSFER
            )
        }
        if (lan.running) {
            return Notifier.foreground(
                this, "برق ظاهر للحاسوب", "جوالك ظاهر باسم ${lan.selfName}",
                Notifier.VOLT, null, false, false, Notifier.OPEN_PC
            )
        }
        return Notifier.foreground(this, "برق", "انتهى النقل", Notifier.VOLT, null, false, false, Notifier.OPEN_HOME)
    }

    // ───── رصد الأحداث وإصدار التنبيهات ─────
    private fun filesWord(n: Int) = when {
        n == 1 -> "ملف واحد"
        n == 2 -> "ملفان"
        n in 3..10 -> "$n ملفات"
        else -> "$n ملفاً"
    }

    private fun incomingKey(lan: LanEngine): String? =
        lan.incoming?.let { "${it.peerId}:${it.files.size}:${it.totalBytes}" }

    private fun detectEvents(e: BarqEngine, lan: LanEngine) {
        // Wi-Fi Direct (بين جوالين)
        if (e.done && !pWdDone) {
            if (e.mode == Mode.SEND) {
                Notifier.event(
                    this, "تم الإرسال",
                    filesWord(e.filesCount) + (if (e.peerName.isNotBlank()) " إلى ${e.peerName}" else ""),
                    Notifier.OK, Notifier.OPEN_TRANSFER
                )
            } else {
                val total = e.transferItems.sumOf { it.size.coerceAtLeast(0L) }
                Notifier.event(
                    this, "تم الاستلام",
                    filesWord(e.transferItems.size) +
                        (if (e.senderName.isNotBlank()) " من ${e.senderName}" else "") + " • " + Notifier.formatSize(total),
                    Notifier.OK, Notifier.OPEN_RECEIVED
                )
            }
        }
        if (e.failed && !pWdFailed) {
            Notifier.event(
                this,
                if (e.mode == Mode.SEND) "فشل الإرسال" else "فشل الاستقبال",
                "ما كمل النقل. افتح برق وحاول مرة ثانية",
                Notifier.DANGER, Notifier.OPEN_TRANSFER
            )
        }
        pWdDone = e.done
        pWdFailed = e.failed

        // الشبكة المحلية (الحاسوب)
        if (lan.phase != pLan) {
            when (lan.phase) {
                LanPhase.DONE -> {
                    if (lan.sending) {
                        Notifier.event(
                            this, "تم الإرسال",
                            filesWord(lan.fileCount) + " إلى ${lan.peerName}", Notifier.OK, Notifier.OPEN_PC
                        )
                    } else {
                        Notifier.event(
                            this, "تم الاستلام",
                            filesWord(lan.fileCount) + " من ${lan.peerName} • " + Notifier.formatSize(lan.doneBytes),
                            Notifier.OK, Notifier.OPEN_RECEIVED
                        )
                    }
                }
                LanPhase.FAILED -> {
                    Notifier.event(
                        this, if (lan.sending) "فشل الإرسال" else "فشل الاستقبال",
                        lan.error.ifBlank { "ما كمل النقل" }, Notifier.DANGER, Notifier.OPEN_PC
                    )
                }
                else -> {}
            }
            pLan = lan.phase
        }

        // طلب إرسال وارد
        val key = incomingKey(lan)
        if (key != pIncoming) {
            val offer = lan.incoming
            if (offer != null) {
                Notifier.incoming(
                    this, "${offer.peerName} يبي يرسل لك",
                    filesWord(offer.files.size) + " • " + Notifier.formatSize(offer.totalBytes)
                )
            } else {
                Notifier.clearIncoming(this)
            }
            pIncoming = key
        }
    }

    // ───── منع النوم أثناء النقل فقط ─────
    private fun setLocks(on: Boolean) {
        if (on) {
            if (wakeLock == null) {
                wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "barq:transfer")
                    .apply { setReferenceCounted(false) }
            }
            wakeLock?.acquire(10 * 60 * 1000L) // يتجدد كل نبضة، وينتهي وحده إن ماتت الخدمة
            if (wifiLock == null) {
                wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                    .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "barq:transfer")
                    .apply { setReferenceCounted(false) }
            }
            if (wifiLock?.isHeld == false) wifiLock?.acquire()
        } else {
            try { wakeLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) { }
            try { wifiLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) { }
        }
    }
}
