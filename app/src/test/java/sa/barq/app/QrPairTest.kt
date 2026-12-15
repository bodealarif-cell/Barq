package sa.barq.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sa.barq.app.lan.QrPair

/** رمز الاقتران الذي يبنيه برنامج الحاسوب (src/pairing.js → buildPairUri). */
class QrPairTest {

    @Test
    fun readsDesktopQr() {
        val t = QrPair.parse("barq://c?v=1&i=ab12cd34ef56ab78&h=192.168.1.10,192.168.137.1&p=8990")
        assertNotNull(t)
        assertEquals("ab12cd34ef56ab78", t!!.id)
        assertEquals(listOf("192.168.1.10", "192.168.137.1"), t.hosts)
        assertEquals(8990, t.port)
    }

    @Test
    fun readsQrWithSpacesAndNewline() {
        val t = QrPair.parse("  barq://c?v=1&i=aa&h=10.0.0.5&p=8990\n")
        assertNotNull(t)
        assertEquals(listOf("10.0.0.5"), t!!.hosts)
    }

    @Test
    fun rejectsOtherLinks() {
        assertNull(QrPair.parse("https://example.com/?h=192.168.1.5&p=8990"))
        assertNull(QrPair.parse("barq://c"))
        assertNull(QrPair.parse("barq://c?h=192.168.1.5"))
        assertNull(QrPair.parse(""))
        assertNull(QrPair.parse("لست رمزاً"))
    }

    @Test
    fun rejectsBadPortAndVersion() {
        assertNull(QrPair.parse("barq://c?v=1&h=192.168.1.5&p=0"))
        assertNull(QrPair.parse("barq://c?v=1&h=192.168.1.5&p=70000"))
        assertNull(QrPair.parse("barq://c?v=3&h=192.168.1.5&p=8990"))
        // الإصدار 2 مقبول (بيه حقول شبكة اختيارية)
        assertNotNull(QrPair.parse("barq://c?v=2&h=192.168.1.5&p=8990"))
        // غياب v يعني الإصدار 1
        assertNotNull(QrPair.parse("barq://c?h=192.168.1.5&p=8990"))
    }

    @Test
    fun keepsOnlyUsableHosts() {
        val t = QrPair.parse("barq://c?v=1&i=x&h=0.0.0.0,192.168.1.7,255.255.255.255,300.1.1.1,10.0.0.2,192.168.1.7&p=8990")
        assertNotNull(t)
        assertEquals(listOf("192.168.1.7", "10.0.0.2"), t!!.hosts)
    }

    @Test
    fun ipv4Validation() {
        assertTrue(QrPair.isIPv4("192.168.1.10"))
        assertTrue(QrPair.isIPv4("10.0.0.1"))
        assertFalse(QrPair.isIPv4("192.168.1"))
        assertFalse(QrPair.isIPv4("192.168.1.256"))
        assertFalse(QrPair.isIPv4("192.168.1.a"))
        assertFalse(QrPair.isIPv4(""))
    }

    @Test
    fun readsWifiQr() {
        val t = QrPair.parse("barq://c?v=2&i=ab12cd34ef56ab78&h=192.168.137.1&p=8990&w=Barq-PC&k=Secret123")
        assertNotNull(t)
        assertEquals(listOf("192.168.137.1"), t!!.hosts)
        assertEquals("Barq-PC", t.ssid)
        assertEquals("Secret123", t.pass)
        assertTrue(t.hasWifi)
    }

    @Test
    fun v2WithoutWifiIsStillValid() {
        val t = QrPair.parse("barq://c?v=2&i=aa&h=10.0.0.5&p=8990")
        assertNotNull(t)
        assertFalse(t!!.hasWifi)
    }

    @Test
    fun oldV1HasNoWifi() {
        val t = QrPair.parse("barq://c?v=1&i=aa&h=10.0.0.5&p=8990")
        assertNotNull(t)
        assertFalse(t!!.hasWifi)
    }

    @Test
    fun rejectsUnknownVersion() {
        assertNull(QrPair.parse("barq://c?v=3&i=aa&h=10.0.0.5&p=8990"))
    }
}
