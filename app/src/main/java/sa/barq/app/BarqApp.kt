package sa.barq.app

import android.app.Application
import androidx.core.content.ContextCompat
import sa.barq.app.background.Notifier
import sa.barq.app.lan.LanEngine

/**
 * محرّكا النقل يعيشان هنا (على مستوى التطبيق) لا داخل الشاشة، فيستمر النقل
 * حين تغلق الشاشة أو تخرج من التطبيق أو تُدار الشاشة.
 */
class BarqApp : Application() {
    lateinit var engine: BarqEngine
        private set
    lateinit var lan: LanEngine
        private set

    override fun onCreate() {
        super.onCreate()
        engine = BarqEngine(this)
        lan = LanEngine(this)
        ContextCompat.registerReceiver(this, engine.receiver, engine.filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        Notifier.createChannels(this)
    }
}
