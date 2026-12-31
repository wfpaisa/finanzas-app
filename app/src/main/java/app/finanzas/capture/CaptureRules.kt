package app.finanzas.capture

import java.security.MessageDigest
import java.util.Locale

object AmountDetector {
    private val amount = Regex("""\$\s*\d|(?<![\p{L}\p{N}_])(?:COP|USD)\s*\d|(?<![\p{L}\p{N}_])\d[\d.,]*\s*(?:COP|USD)(?![\p{L}\p{N}_])""", RegexOption.IGNORE_CASE)
    fun hasAmount(text: String) = amount.containsMatchIn(text)
}

object ShortCode {
    fun isShortCode(sender: String) = sender.filterNot(Char::isWhitespace).matches(Regex("[0-9]{5,6}"))
}

object ExplorationPolicy {
    val excludedPackages = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web",
        "org.thunderdog.challegram", "org.thoughtcrime.securesms", "com.google.android.gm",
        "com.microsoft.office.outlook", "com.samsung.android.email.provider", "com.android.email",
        "ch.protonmail.android", "com.yahoo.mobile.client.android.mail",
    )
    val smsPackages = setOf("com.google.android.apps.messaging", "com.android.mms",
        "com.samsung.android.messaging", "com.miui.smsextra")

    fun isOwnPackage(candidate: String?, ownPackage: String): Boolean {
        val base = ownPackage.removeSuffix(".debug")
        return candidate == base || candidate == "$base.debug"
    }

    fun shouldStore(notice: CapturedNotice, ownPackage: String): Boolean =
        !isOwnPackage(notice.packageName, ownPackage) && notice.packageName !in excludedPackages &&
            ((notice.source != Source.SMS && notice.packageName !in smsPackages) || ShortCode.isShortCode(notice.sender))
}

class NoticeDeduplicator(
    private val windowMs: Long = 10 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val seen = LinkedHashMap<String, Long>()
    init { require(windowMs > 0) }

    @Synchronized
    fun isDuplicate(notice: CapturedNotice): Boolean {
        val now = clock()
        seen.entries.removeAll { now - it.value >= windowMs }
        val sender = notice.sender.filter(Char::isDigit).ifEmpty { notice.sender.lowercase(Locale.ROOT) }
        val text = notice.fullText.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
        // El separador evita colisiones entre el final del remitente y el inicio del texto.
        val key = MessageDigest.getInstance("SHA-256").digest("$sender\u0000$text".toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (key in seen) return true
        if (seen.size >= 500) seen.remove(seen.keys.first())
        seen[key] = now
        return false
    }

    @Synchronized
    fun clear() = seen.clear()
}

object SmsAssembler {
    fun join(parts: List<Pair<String, String>>): List<Pair<String, String>> =
        parts.groupBy({ it.first }, { it.second }).map { (address, bodies) -> address to bodies.joinToString("") }
}

object PrefixSuggestion {
    fun from(text: String): String? = text.indexOf(':').takeIf { it in 1..29 }
        ?.let { text.substring(0, it).trim().takeIf(String::isNotEmpty)?.plus(":") }
}

data class ExplorationWindow(val startedAt: Long, val endsAt: Long) {
    init { require(endsAt > startedAt) }
    fun isExpired(now: Long) = now >= endsAt

    companion object {
        fun starting(now: Long, days: Int): ExplorationWindow {
            require(days in listOf(3, 7, 14))
            return ExplorationWindow(now, now + days * 24 * 60 * 60 * 1000L)
        }
    }
}

object MessagingSelection {
    fun <T> recentMessages(messages: List<T>, postedAt: Long, timestamp: (T) -> Long): List<T> {
        val recent = messages.filter { timestamp(it) >= postedAt - 2 * 60 * 1000L }
        return recent.ifEmpty { messages.takeLast(1) }
    }
}
