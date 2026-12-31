package app.finanzas.filter

import app.finanzas.capture.*
import java.text.Normalizer
import java.util.Locale
import java.security.MessageDigest

internal fun normalized(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")

fun CapturedNotice.isSms() = source == Source.SMS || packageName in ExplorationPolicy.smsPackages

data class FilterRules(val allowedApps: Set<String>, val smsPrefixes: List<String>, val allowShell: Boolean,
    val alertPatterns: List<String> = emptyList())
enum class Decision { ACCEPTED, NO_AMOUNT, HAS_LINK, VERIFICATION_CODE, ADVERTISING, SENDER_NOT_ALLOWED, PREFIX_NOT_ALLOWED, APP_NOT_ALLOWED, MANUAL, DECLINED, INFORMATIVE, DELETED, ALERT_MATCH }
enum class Flag { ADVERTISING_SIGNAL }
data class FilterResult(val decision: Decision, val flags: Set<Flag> = emptySet())

object LinkDetector {
    private val links = Regex("""https?://|www\.|(?<![\p{L}\p{N}_])\p{L}[\p{L}\p{N}-]*\.(?:com|co|ly|link|me|net|org|io|app|info|xyz|gl|to|cl)(?![\p{L}\p{N}_])""", RegexOption.IGNORE_CASE)
    fun hasLink(text: String) = links.containsMatchIn(text)
}

object VerificationCodeDetector {
    private val keyword = Regex("""\b(?:codigo|clave|otp|token|contrasena|pin)\b|no lo compartas""")
    private val number = Regex("""(?<![\p{L}\p{N}.,])\d{4,8}(?![\p{L}\p{N}]|[.,]\d)""")
    fun hasCode(text: String): Boolean {
        val value = normalized(text)
        return number.findAll(value).any { digits ->
            val before = value.substring(0, digits.range.first)
            !Regex("""(?:[$*]|cop|usd)\s*$""").containsMatchIn(before) &&
                keyword.findAll(value).any { key ->
                    val distance = maxOf(0, digits.range.first - key.range.last - 1, key.range.first - digits.range.last - 1)
                    distance <= 40
                }
        }
    }
}

object AdvertisingDetector {
    private val available = Regex("""\btienes\s+\$[\d.,\s]+disponibles\b""")
    private val confirmed = Regex("""\b(?:compraste|pagaste|transferiste|enviaste|retiraste) (?:por )?(?:cop *\$?|\$) *\d""")
    private val strong = Regex("""\bpre[- ]?aprobado\b|\btyc\b|\baplican (?:condiciones|terminos)\b""")
    private val mild = Regex("""\b(?:oferta|promocion|descuento|gana)\b""")
    fun isStrong(text: String): Boolean {
        val value = normalized(text)
        return strong.containsMatchIn(value) || (available.containsMatchIn(value) && !confirmed.containsMatchIn(value))
    }
    fun hasSignal(text: String) = mild.containsMatchIn(normalized(text))
}

/** Frases que delatan un aviso de banco que llega desde un prefijo o una app que aún no está permitida. */
object AlertPatterns {
    fun matches(text: String, patterns: List<String>): Boolean {
        val value = normalized(text)
        return patterns.any { normalized(it).let { pattern -> pattern.isNotEmpty() && value.contains(pattern) } }
    }
}

object SmsPrefix {
    fun clean(value: String): String? = value.trim().trimEnd(':').trim()
        .takeIf(String::isNotEmpty)?.plus(":")
}

class NoticeFilter(private val rules: FilterRules) {
    fun evaluate(notice: CapturedNotice): FilterResult {
        val sms = notice.isSms()
        val text = if (sms) notice.text else notice.fullText
        val flags = if (AdvertisingDetector.hasSignal(text) || (!sms && LinkDetector.hasLink(text)))
            setOf(Flag.ADVERTISING_SIGNAL) else emptySet()
        val decision = when {
            sms && !ShortCode.isShortCode(notice.sender) -> Decision.SENDER_NOT_ALLOWED
            sms && rules.smsPrefixes.none { normalized(text).startsWith(normalized(it)) } -> Decision.PREFIX_NOT_ALLOWED
            !sms && notice.packageName !in rules.allowedApps && !(rules.allowShell && notice.packageName == "com.android.shell") -> Decision.APP_NOT_ALLOWED
            VerificationCodeDetector.hasCode(text) -> Decision.VERIFICATION_CODE
            sms && LinkDetector.hasLink(text) -> Decision.HAS_LINK
            AdvertisingDetector.isStrong(text) -> Decision.ADVERTISING
            !AmountDetector.hasAmount(text) -> Decision.NO_AMOUNT
            else -> Decision.ACCEPTED
        }
        // Solo alerta por números cortos o apps que no son de mensajería personal ni correo, y nunca guarda códigos.
        val alert = (decision == Decision.PREFIX_NOT_ALLOWED || (decision == Decision.APP_NOT_ALLOWED &&
            notice.packageName !in ExplorationPolicy.excludedPackages)) &&
            AlertPatterns.matches(text, rules.alertPatterns) && !VerificationCodeDetector.hasCode(text)
        return FilterResult(if (alert) Decision.ALERT_MATCH else decision, flags)
    }
}

object ExternalId {
    fun of(notice: CapturedNotice): String {
        val origin = if (notice.isSms()) notice.sender.filter(Char::isDigit) else notice.packageName.orEmpty()
        val payload = "$origin\u0000${normalized(notice.fullText)}\u0000${notice.postedAt / 60000}"
        return "notif:" + MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
