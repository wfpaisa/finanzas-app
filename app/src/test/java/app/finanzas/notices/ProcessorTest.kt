package app.finanzas.notices

import app.finanzas.bridge.obj
import app.finanzas.capture.Source
import app.finanzas.data.*
import app.finanzas.filter.Decision
import app.finanzas.server.privateUrls
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProcessorTest {
    private val item = OutboxNotice(externalId = "demo", source = Source.NOTIFICATION, packageName = "app.demo",
        sender = "Banco Demo", title = null, text = "Compraste $100", receivedAt = 1)
    @Test fun waitsForSession() = runBlocking {
        assertEquals(item, process(item, "") { error("unexpected") }.item)
    }
    @Test fun retry() = runBlocking {
        val failed = process(item, "demo") { throw java.io.IOException() }.item
        assertEquals(OutboxStatus.ERROR, failed.status)
        assertEquals(OutboxStatus.REVIEW, process(failed,"demo") {
            obj("status" to "review", "reason" to "account", "parsed" to obj("amount" to 100))
        }.item.status)
    }
    @Test fun createdAndDuplicate() = runBlocking {
        for (status in listOf("created","duplicate")) {
            val result = process(item, "demo") {
                if (it.optBoolean("dry_run")) obj("parsed" to obj("amount" to 100, "description" to "Tienda Demo"))
                else obj("status" to status, "transaction" to "demo")
            }
            assertEquals(status == "created", result.created)
            assertEquals(OutboxStatus.REGISTERED, result.item.status)
            assertEquals("demo", result.item.transactionId)
            assertEquals(100.0, result.item.amount)
        }
    }
    @Test fun ignored() = runBlocking {
        for (reason in listOf("declined","deleted","informative"))
            assertEquals(Decision.valueOf(reason.uppercase()), process(item,"demo") {
                obj("status" to "ignored", "reason" to reason)
            }.discard)
    }
    @Test fun importsOnlyAllowedFields() {
        val imported = importRules("app: app.demo\nprefijo: Banco Demo:\nalerta: Pagaste\nexcluir: app.other\nextra: ignorar\napp: app.demo")
        assertEquals(listOf("app.demo","Banco Demo:","Pagaste","app.other"), imported.map { it.value })
    }
    @Test fun privateOnly() {
        val input = listOf("127.0.0.1","192.0.2.1","10.0.0.2","172.16.1.2","192.168.1.2","::1","10.0.0.2")
        assertEquals(input.subList(2,5).map { "http://$it:3434" }, privateUrls(input.map(InetAddress::getByName)))
    }
}
