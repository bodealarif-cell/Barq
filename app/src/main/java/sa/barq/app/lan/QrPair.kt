package sa.barq.app.lan

import java.net.URLDecoder

/**
 * صيغة رمز اقتران الحاسوب — نفس ما يبنيه برنامج الحاسوب (src/pairing.js → buildPairUri):
 *   barq://c?v=1&i=<id>&h=<ip1,ip2>&p=<port>
 * [id] معرّف الحاسوب، [hosts] عناوينه على الشبكة المحلية، [port] منفذ النقل.
 */
data class PairTarget(
    val id: String,
    val hosts: List<String>,
    val port: Int,
    /** شبكة الحاسوب (اختيارية، من إصدار الصيغة 2): اسم الشبكة وباسوردها. */
    val ssid: String = "",
    val pass: String = ""
) {
    val hasWifi: Boolean get() = ssid.isNotBlank()
}

/** نتيجة محاولة الاقتران — بتفصيل يكفي لتظهر للمستخدم سبب الفشل بدقة بدل رسالة واحدة مبهمة. */
sealed class PairResult {
    /** [confirmed] = الجهاز أكّد نفسه ببروتوكول برق، لا مجرد منفذ مفتوح على العنوان. */
    data class Ok(val peer: Peer, val confirmed: Boolean) : PairResult()

    data class Failed(val reason: Reason) : PairResult()

    enum class Reason {
        /** الرمز ليس رابط اقتران صالحاً من برنامج برق. */
        BAD_CODE,

        /** الرمز صحيح لكن لا منفذ ولا جهاز برق ردّ على العنوان. */
        UNREACHABLE
    }
}

/** قراءة رمز QR الخاص بالاقتران. Kotlin صرف (JDK فقط) ليُختبر على الحاسوب بدون أندرويد. */
object QrPair {
    private const val SCHEME = "barq"

    /** هل هذا النص رابط اقتران صالح؟ (يُستعمل لتمييز الروابط الواردة من كاميرا الجوال) */
    fun isPairLink(text: String): Boolean = parse(text) != null

    fun parse(text: String): PairTarget? {
        val t = text.trim()
        val prefix = "$SCHEME://"
        if (t.length <= prefix.length || !t.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true)) return null
        val rest = t.substring(prefix.length)
        val q = rest.indexOf('?')
        if (q < 0) return null
        // الجزء قبل '?' هو مسار الرمز: "c" (أو فراغ)
        val path = rest.substring(0, q).trim().trim('/')
        if (path.isNotEmpty() && path != "c") return null
        val query = rest.substring(q + 1)
        if (query.isEmpty()) return null

        val params = HashMap<String, String>()
        for (kv in query.split('&')) {
            val i = kv.indexOf('=')
            if (i <= 0) continue
            val value = kv.substring(i + 1)
            params[kv.substring(0, i)] = try {
                URLDecoder.decode(value, "UTF-8")
            } catch (_: Exception) {
                value
            }
        }

        // إصدار الصيغة: 1 (القديم) و2 (بيه حقول شبكة). الغياب يعني 1، وأي إصدار تاني نرفضه.
        val version = params["v"] ?: "1"
        if (version != "1" && version != "2") return null

        val hosts = (params["h"] ?: "").split(',')
            .map { it.trim() }
            .filter { isIPv4(it) }
            .distinct()
        val port = params["p"]?.trim()?.toIntOrNull() ?: 0
        if (hosts.isEmpty() || port !in 1..65535) return null

        return PairTarget(
            id = (params["i"] ?: "").take(64),
            hosts = hosts,
            port = port,
            ssid = (params["w"] ?: "").take(32).trim(),
            pass = (params["k"] ?: "").take(63)
        )
    }

    /** عنوان IPv4 يمكن الاتصال به فعلاً (لا 0.x ولا بث/محجوز). */
    fun isIPv4(raw: String): Boolean {
        val parts = raw.split('.')
        if (parts.size != 4) return false
        val nums = IntArray(4)
        for (k in 0 until 4) {
            val p = parts[k]
            if (p.isEmpty() || p.length > 3) return false
            var n = 0
            for (ch in p) {
                if (ch < '0' || ch > '9') return false
                n = n * 10 + (ch - '0')
            }
            if (n > 255) return false
            nums[k] = n
        }
        if (nums[0] == 0 || nums[0] >= 224) return false
        if (nums[0] == 255 && nums[1] == 255 && nums[2] == 255 && nums[3] == 255) return false
        return true
    }
}
