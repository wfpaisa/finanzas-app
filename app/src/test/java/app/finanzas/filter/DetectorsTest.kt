package app.finanzas.filter

import org.junit.Assert.*
import org.junit.Test

class DetectorsTest {
    @Test fun prefijos() {
        assertEquals("Banco Demo:", SmsPrefix.clean(" Banco Demo "))
        assertEquals("Banco Demo:", SmsPrefix.clean(" Banco Demo: "))
        listOf("", " ", ":", " :: ").forEach { assertNull(SmsPrefix.clean(it)) }
    }
    @Test fun enlaces() {
        listOf("http://banco.co", "HTTPS://banco.co", "www.banco.co", "bit.ly/x", "banco.co/abc", "tienda.com",
            "demo.link", "demo.me", "demo.net", "demo.org", "demo.io", "demo.app", "demo.info", "demo.xyz", "demo.gl", "demo.to", "demo.cl")
            .forEach { assertTrue(it, LinkDetector.hasLink(it)) }
        listOf("$1.000.000", "Banco Demo S.A.", "Cta. *1234", "tienda.compras", "50.000", "*1234", "demo.invalid")
            .forEach { assertFalse(it, LinkDetector.hasLink(it)) }
    }
    @Test fun codigos() {
        listOf("Tu clave dinámica es 482913", "CÓDIGO: 482913", "OTP 482913", "482913 es tu token",
            "Contraseña 482913", "PIN 4829", "482913, no lo compartas", "Código 12345678")
            .forEach { assertTrue(it, VerificationCodeDetector.hasCode(it)) }
        listOf("Compra por $50.000 con tarjeta *1234", "Clave de tarjeta *1234", "Código COP 50000",
            "Clave USD 50000", "Clave $ 50000", "Clave * 1234", "Código 50.000", "Código 90,500.00", "Código 123",
            "Código 123456789", "Código ABC482913", "Código 482913ABC", "482913", "Código " + "x".repeat(45) + " 482913")
            .forEach { assertFalse(it, VerificationCodeDetector.hasCode(it)) }
    }
    @Test fun publicidad() {
        listOf("Tienes $5.000.000 disponibles", "pre-aprobado", "preaprobado", "TyC", "Aplican condiciones", "APLICAN TÉRMINOS")
            .forEach { assertTrue(it, AdvertisingDetector.isStrong(it)) }
        listOf("Oferta", "promoción", "descuento", "Gana")
            .forEach { assertTrue(it, AdvertisingDetector.hasSignal(it)); assertFalse(it, AdvertisingDetector.isStrong(it)) }
        assertFalse(AdvertisingDetector.hasSignal("Transferencia enviada"))
    }
}
