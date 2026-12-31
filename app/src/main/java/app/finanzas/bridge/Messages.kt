package app.finanzas.bridge

import org.json.*

open class UserMessage(override val message: String) : Exception(message)
fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply {
    pairs.forEach { (key, value) -> put(key, value) }
}
fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
fun cancelled() = obj("cancelado" to true)
