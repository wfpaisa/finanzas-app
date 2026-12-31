package app.finanzas.capture

enum class Source { NOTIFICATION, SMS }

data class CapturedNotice(
    val source: Source,
    val packageName: String?,
    val sender: String,
    val text: String,
    val postedAt: Long,
    val notificationKey: String? = null,
    val title: String? = null,
) {
    val fullText: String
        get() = title?.takeIf(String::isNotBlank)?.let {
            if (text.startsWith(it)) text else "$it\n$text"
        } ?: text
}
