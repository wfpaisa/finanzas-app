package app.finanzas.filter

import app.finanzas.capture.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class NoticeFilterTest {
    private val rules = FilterRules(setOf("com.bancodemo.app"), listOf("Banco Demo:", "Banco Principal:"), false)
    @Test fun saldoDespuesDeUnaOperacion() {
        val saldo = "Tienes $90.000 disponibles."
        assertTrue(AdvertisingDetector.isStrong(saldo))
        for (verb in listOf("Compraste", "Pagaste", "Transferiste", "Enviaste", "Retiraste")) {
            assertFalse(AdvertisingDetector.isStrong("$verb por $20.000. $saldo"))
        }
        for (ad in listOf("preaprobado", "tyc", "aplican condiciones")) {
            assertTrue(AdvertisingDetector.isStrong("Compraste $20.000. $saldo $ad"))
        }
    }
    @Test fun archivoDeCasos() {
        val json = checkNotNull(javaClass.getResource("/avisos.json")).readText()
        val cases = Json.parseToJsonElement(json).jsonArray
        cases.forEach { entry ->
            val obj = entry.jsonObject
            fun value(key: String) = obj.getValue(key).jsonPrimitive.content
            val notice = CapturedNotice(if (value("fuente") == "sms") Source.SMS else Source.NOTIFICATION,
                value("paquete"), value("remitente"), value("texto"), 60_000, title = value("titulo"))
            assertEquals(value("nombre"), Decision.valueOf(value("esperado")), NoticeFilter(rules).evaluate(notice).decision)
        }
    }
    private fun app(text: String, pkg: String = "com.bancodemo.app") = CapturedNotice(Source.NOTIFICATION, pkg, "Banco Demo", text, 60_000)
    @Test fun shellSoloConPermisoExplicito() {
        assertEquals(Decision.APP_NOT_ALLOWED, NoticeFilter(rules).evaluate(app("Compra $50.000", "com.android.shell")).decision)
        assertEquals(Decision.ACCEPTED, NoticeFilter(rules.copy(allowShell = true)).evaluate(app("Compra $50.000", "com.android.shell")).decision)
    }
    @Test fun alertaPorPatronSoloSinPermitir() {
        val alerts = rules.copy(alertPatterns = listOf("Pagaste"))
        val sms = { text: String, sender: String -> CapturedNotice(Source.SMS, null, sender, text, 60_000) }
        assertEquals(Decision.ALERT_MATCH, NoticeFilter(alerts).evaluate(sms("Banco Nuevo: Pagaste $20.000 en Tienda Demo", "85432")).decision)
        assertEquals(Decision.ALERT_MATCH, NoticeFilter(alerts).evaluate(app("Pagaste $20.000", "com.bancootro.app")).decision)
        assertEquals(Decision.ACCEPTED, NoticeFilter(alerts).evaluate(sms("Banco Demo: Pagaste $20.000", "85432")).decision)
        assertEquals(Decision.SENDER_NOT_ALLOWED, NoticeFilter(alerts).evaluate(sms("Pagaste $20.000", "3001234567")).decision)
        assertEquals(Decision.APP_NOT_ALLOWED, NoticeFilter(alerts).evaluate(app("Pagaste $20.000", "com.whatsapp")).decision)
        assertEquals(Decision.PREFIX_NOT_ALLOWED, NoticeFilter(alerts).evaluate(sms("Banco Nuevo: pagaste con codigo 123456", "85432")).decision)
        assertEquals(Decision.PREFIX_NOT_ALLOWED, NoticeFilter(rules).evaluate(sms("Banco Nuevo: Pagaste $20.000", "85432")).decision)
    }
    @Test fun señalesLevesNoDescartan() {
        val result = NoticeFilter(rules).evaluate(app("Compra $50.000 con descuento en tienda.com"))
        assertEquals(Decision.ACCEPTED, result.decision)
        assertEquals(setOf(Flag.ADVERTISING_SIGNAL), result.flags)
    }
    @Test fun smsIgnoraMontoDelTitulo() {
        val notice = CapturedNotice(Source.NOTIFICATION, "com.google.android.apps.messaging", "85432", "Banco Demo: movimiento", 0, title = "$50.000")
        assertEquals(Decision.NO_AMOUNT, NoticeFilter(rules).evaluate(notice).decision)
    }
    @Test fun fuentesNoPermitidasNoSeEvaluanComoCodigos() {
        assertEquals(Decision.APP_NOT_ALLOWED, NoticeFilter(rules).evaluate(app("Código 482913", "com.tiendademo.app")).decision)
    }
}
