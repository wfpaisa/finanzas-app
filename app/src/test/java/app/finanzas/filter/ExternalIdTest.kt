package app.finanzas.filter

import app.finanzas.capture.*
import org.junit.Assert.*
import org.junit.Test

class ExternalIdTest {
    private val notice = CapturedNotice(Source.SMS, null, "85432", "Banco Demo: Compra $50.000", 60_000)
    @Test fun estableYNormalizado() {
        assertEquals(ExternalId.of(notice), ExternalId.of(notice.copy(text = " BÁNCO DEMO:   COMPRA $50.000 ", postedAt = 119_999)))
        assertTrue(ExternalId.of(notice).matches(Regex("notif:[a-f0-9]{64}")))
    }
    @Test fun cambiaConTextoMinutoYOrigen() {
        assertNotEquals(ExternalId.of(notice), ExternalId.of(notice.copy(text = "Banco Demo: Compra $60.000")))
        assertNotEquals(ExternalId.of(notice), ExternalId.of(notice.copy(postedAt = 120_000)))
        assertNotEquals(ExternalId.of(notice), ExternalId.of(notice.copy(sender = "85433")))
    }
    @Test fun smsYRcsCompartenOrigen() {
        assertEquals(ExternalId.of(notice), ExternalId.of(notice.copy(source = Source.NOTIFICATION, packageName = "com.google.android.apps.messaging")))
    }
    @Test fun appsUsanPaquete() {
        val app = notice.copy(source = Source.NOTIFICATION, packageName = "com.bancodemo.app")
        assertEquals(ExternalId.of(app), ExternalId.of(app.copy(sender = "Otro título")))
        assertNotEquals(ExternalId.of(app), ExternalId.of(app.copy(packageName = "com.tiendademo.app")))
    }
}
