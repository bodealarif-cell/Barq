package sa.barq.app.lan

import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build

/**
 * اقتراح شبكة الحاسوب على النظام (WifiNetworkSuggestion).
 *
 * أندرويد (10+) مش بيسمح لتطبيق يدخل شبكة بنفسه؛ المسموح إنه «يقترح» الشبكة، والنظام بيطلع موافقة
 * واحدة للمستخدم، وبعدها بيدخل عليها تلقائياً كل ما تظهر. الشغل هنا هو الاقتراح + رسالة تقول
 * للمستخدم يعمل إيه لو النظام رفض.
 */
object WifiSuggest {
    data class Result(val ok: Boolean, val message: String)

    fun suggest(ctx: Context, ssid: String, pass: String): Result {
        if (ssid.isBlank()) return Result(false, "")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result(false, "اقتراح الشبكة تلقائياً محتاج أندرويد 10 أو أحدث — وصّل الجوال على «$ssid» بإيدك.")
        }
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return Result(false, "مش لاقيين خدمة الواي فاي على الجهاز ده.")
        return try {
            val builder = WifiNetworkSuggestion.Builder().setSsid(ssid)
            if (pass.isNotBlank()) builder.setWpa2Passphrase(pass)
            val status = wifi.addNetworkSuggestions(listOf(builder.build()))
            if (status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) {
                Result(true, "طلبنا من النظام يدخل على شبكة «$ssid» — وافق على الطلب، وبعد ما يتصل اضغط «مسح» تاني.")
            } else {
                Result(
                    false,
                    "النظام رفض اقتراح شبكة «$ssid» (رمز $status). " +
                        "تقدر تسمح لبرق من إعدادات الواي فاي ← «شبكات برق المقترحة»، أو توصّلها بإيدك."
                )
            }
        } catch (_: SecurityException) {
            Result(false, "محتاجين إذن الموقع عشان نقترح الشبكة — اسمح بيه من إعدادات التطبيق، أو وصّل الجوال على «$ssid» بإيدك.")
        } catch (e: Exception) {
            Result(false, "تعذّر اقتراح شبكة «$ssid»: ${e.localizedMessage ?: "خطأ غير متوقع"}")
        }
    }
}
