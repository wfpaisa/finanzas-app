package app.finanzas.capture

import org.junit.Assert.*
import org.junit.Test

class CaptureRulesTest {
    private fun notice(source: Source = Source.SMS, sender: String = "85432", text: String = "Banco Demo: Compraste $50.000", pkg: String? = null) =
        CapturedNotice(source, pkg, sender, text, 1000)

    @Test fun amountFormats() {
        listOf("$90,500.00", "$300,000", "$1000000", "$ 1000000", "$72.310,25", "$7,45",
            "$640.500", "$25.300,00", "10USD", "10 USD", "COP 50.000", "50.000 COP", "USD 10", "usd 10",
            "Compra por $50.000 en Tienda Demo", "10COP").forEach {
            assertTrue(it, AmountDetector.hasAmount(it))
        }
    }

    @Test fun detectsAmountInTitleOrBody() {
        val notice = notice(Source.NOTIFICATION,
            text = "Le enviaste a ANA****** PER**** en su cuenta de Banco Demo.")
            .copy(title = "Enviaste $25.300,00")
        assertFalse(AmountDetector.hasAmount(notice.text))
        assertTrue(AmountDetector.hasAmount(notice.fullText))
        assertEquals("${notice.title}\n${notice.text}", notice.fullText)
        assertTrue(AmountDetector.hasAmount(notice.copy(title = "Banco Demo", text = "Compra por $25.300,00").fullText))
    }

    @Test fun fullTextAvoidsRepeatingTitleAndPreservesSms() {
        val notice = notice(text = "Banco Demo: Compraste $50.000")
        assertNull(notice.title)
        assertEquals(notice.text, notice.fullText)
        assertEquals(notice.text, notice.copy(title = "Banco Demo:").fullText)
        assertEquals(notice.text, notice.copy(title = "").fullText)
        assertEquals(notice.text, notice.copy(title = "   ").fullText)
        assertEquals("Enviaste $25.300,00\n", notice.copy(title = "Enviaste $25.300,00", text = "").fullText)
    }

    @Test fun dedupIncludesTitleAndNormalizesFullText() {
        val dedup = NoticeDeduplicator(clock = { 0 })
        val notice = notice(Source.NOTIFICATION, text = "Transferencia a cuenta de Banco Demo")
            .copy(title = "Enviaste $25.300,00")
        assertFalse(dedup.isDuplicate(notice))
        assertTrue(dedup.isDuplicate(notice.copy(title = "ENVIASTE  $25.300,00")))
        assertFalse(dedup.isDuplicate(notice.copy(title = "Enviaste $50.000,00")))
        assertFalse(dedup.isDuplicate(notice.copy(title = null)))
        assertTrue(dedup.isDuplicate(notice.copy(text = notice.fullText)))
    }

    @Test fun selectsRecentMessagesIncludingExactTwoMinuteBoundary() {
        val postedAt = 1_000_000L
        val messages = listOf(postedAt - 600_001, postedAt - 120_001,
            postedAt - 120_000, postedAt - 1, postedAt, postedAt + 1)
        assertEquals(messages.drop(2), MessagingSelection.recentMessages(messages, postedAt) { it })
        // Una nueva publicación no recupera mensajes antiguos al vencer la deduplicación.
        assertEquals(listOf(postedAt + 700_000), MessagingSelection.recentMessages(
            messages + (postedAt + 700_000), postedAt + 700_000) { it })
    }

    @Test fun selectsOnlyLastMessageWhenAllAreOld() {
        val messages = listOf(100L, 200L, 150L)
        assertEquals(listOf(150L), MessagingSelection.recentMessages(messages, 1_000_000) { it })
        assertEquals(listOf(100L), MessagingSelection.recentMessages(listOf(100L), 1_000_000) { it })
        assertTrue(MessagingSelection.recentMessages(emptyList<Long>(), 1_000_000) { it }.isEmpty())
    }

    @Test fun noAmount() {
        listOf("", "$", "$   ", "\$sin monto", "$ COP", "USD", "copia", "10 USDT", "USDT 10",
            "10USDToken", "COPIA 50", "copia 50.000", "USDdiez", "50.000", "85432", "Ana Perez",
            "ABC10USD", "10 COPia").forEach { assertFalse(it, AmountDetector.hasAmount(it)) }
    }

    @Test fun shortCodes() {
        listOf("85432", "854321", " 85 432 ", "85\t432").forEach { assertTrue(ShortCode.isShortCode(it)) }
        listOf("", "8543", "8543210", "+85432", "Banco Demo", "85-432").forEach { assertFalse(ShortCode.isShortCode(it)) }
    }

    @Test fun excludesPrivateAppsAndOwnVariants() {
        val own = "app.finanzas"
        (ExplorationPolicy.excludedPackages + own + "$own.debug").forEach { pkg ->
            assertFalse(pkg, ExplorationPolicy.shouldStore(notice(Source.NOTIFICATION, pkg = pkg), own))
            assertFalse(pkg, ExplorationPolicy.shouldStore(notice(Source.NOTIFICATION, pkg = pkg), "$own.debug"))
        }
        assertTrue(ExplorationPolicy.shouldStore(notice(Source.NOTIFICATION, pkg = "com.bancodemo.app"), own))
        assertTrue(ExplorationPolicy.shouldStore(notice(Source.NOTIFICATION, sender = "Ana Perez", pkg = "com.bancodemo.app"), own))
    }

    @Test fun excludesPersonalSmsAndMessagingNotifications() {
        val own = "app.finanzas"
        assertFalse(ExplorationPolicy.shouldStore(notice(sender = "0000000000"), own))
        assertFalse(ExplorationPolicy.shouldStore(notice(sender = "Banco Demo"), own))
        assertTrue(ExplorationPolicy.shouldStore(notice(), own))
        ExplorationPolicy.smsPackages.forEach { pkg ->
            assertFalse(pkg, ExplorationPolicy.shouldStore(notice(Source.NOTIFICATION, sender = "Ana Perez", pkg = pkg), own))
            assertFalse(pkg, ExplorationPolicy.shouldStore(notice(Source.NOTIFICATION, sender = "0000000000", pkg = pkg), own))
            assertTrue(pkg, ExplorationPolicy.shouldStore(notice(Source.NOTIFICATION, pkg = pkg), own))
        }
    }

    @Test fun deduplicatesAcrossSourcesAndNotificationUpdates() {
        var now = 1000L
        val dedup = NoticeDeduplicator(clock = { now })
        assertFalse(dedup.isDuplicate(notice()))
        val notification = notice(Source.NOTIFICATION, sender = "85 432", text = "  BANCO DEMO:  Compraste\n$50.000  ", pkg = "com.google.android.apps.messaging")
        assertTrue(dedup.isDuplicate(notification))
        now += 599999
        assertTrue(dedup.isDuplicate(notification.copy(notificationKey = "new")))
        now++
        assertFalse(dedup.isDuplicate(notification))
        assertTrue(dedup.isDuplicate(notice()))
    }

    @Test fun dedupNormalizesNamesButKeepsDifferentContent() {
        val dedup = NoticeDeduplicator(clock = { 0 })
        assertFalse(dedup.isDuplicate(notice(sender = "Banco Demo")))
        assertTrue(dedup.isDuplicate(notice(sender = "BANCO DEMO")))
        assertFalse(dedup.isDuplicate(notice(sender = "Banco Demo", text = "Otro aviso $10")))
        assertFalse(dedup.isDuplicate(notice(sender = "Banco Principal")))
    }

    @Test fun dedupKeepsAtMost500KeysAndPurgesExpired() {
        var now = 0L
        val dedup = NoticeDeduplicator(windowMs = 100, clock = { now })
        repeat(501) { assertFalse(dedup.isDuplicate(notice(text = "Aviso $it"))) }
        assertTrue(dedup.isDuplicate(notice(text = "Aviso 500")))
        assertFalse(dedup.isDuplicate(notice(text = "Aviso 0")))
        now = 100
        assertFalse(dedup.isDuplicate(notice(text = "Aviso 500")))
        dedup.clear()
        assertFalse(dedup.isDuplicate(notice(text = "Aviso 500")))
    }

    @Test fun joinsMultipartSmsBySenderInOrder() {
        assertEquals(listOf("85432" to "Banco Demo: Compraste $50.000 en Tienda Demo", "854321" to "Banco Principal: Recibiste $10"),
            SmsAssembler.join(listOf("85432" to "Banco Demo: Compraste ", "854321" to "Banco Principal: ",
                "85432" to "$50.000 en ", "85432" to "Tienda Demo", "854321" to "Recibiste $10")))
        assertTrue(SmsAssembler.join(emptyList()).isEmpty())
    }

    @Test fun suggestsOnlyEarlyNonemptyPrefixes() {
        assertEquals("Banco Demo:", PrefixSuggestion.from(" Banco Demo : Compraste $10"))
        assertEquals("Banco Principal:", PrefixSuggestion.from("Banco Principal: Recibiste $10"))
        assertNotNull(PrefixSuggestion.from("A".repeat(29) + ": monto"))
        assertNull(PrefixSuggestion.from("A".repeat(30) + ": monto"))
        listOf("", ":", "   : monto", "Banco Demo sin separador").forEach { assertNull(PrefixSuggestion.from(it)) }
    }

    @Test fun windowExpiresAtExactEndForAllDurations() {
        listOf(3, 7, 14).forEach { days ->
            val window = ExplorationWindow.starting(1000, days)
            assertEquals(1000L + days * 86400000L, window.endsAt)
            assertFalse(window.isExpired(window.endsAt - 1))
            assertTrue(window.isExpired(window.endsAt))
            assertTrue(window.isExpired(window.endsAt + 1))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedDuration() { ExplorationWindow.starting(0, 4) }
}
