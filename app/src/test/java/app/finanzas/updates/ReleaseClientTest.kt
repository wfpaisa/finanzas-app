package app.finanzas.updates

import app.finanzas.bridge.UserMessage
import app.finanzas.updates.ReleaseClient.Companion.hex
import java.io.File
import java.security.MessageDigest
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class ReleaseClientTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val client by lazy { ReleaseClient(server.url("/").toString()) }
    private val apk = "contenido"
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk.toByteArray()).hex()
    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    private fun publish(url: String = server.url("/f.apk").toString(), digest: String = "sha256:$sha", size: Int = apk.length) =
        server.enqueue(MockResponse().setBody("""{"tag_name":"v1.2.0","body":"Novedades","assets":[
            {"name":"notas.txt","size":1,"browser_download_url":"$url"},
            {"name":"F.apk","size":$size,"digest":"$digest","browser_download_url":"$url"}]}"""))

    @Test fun comparesVersions() {
        assertTrue(newer("1.10.0", "1.9.9"))
        assertTrue(newer("1.1", "1.0.9"))
        assertFalse(newer("1.0", "1.0.0"))
        assertFalse(newer("1.0.0", "1.1.0"))
        assertFalse(newer("2.0-beta", "1.0.0"))
    }
    @Test fun findsAndDownloads() {
        publish()
        server.enqueue(MockResponse().setBody(apk))
        val release = client.latest()!!
        assertEquals("1.2.0", release.version)
        assertEquals("/repos/${ReleaseClient.REPO}/releases/latest", server.takeRequest().path)
        val file = File(tmp.root, "a.apk")
        client.download(Release.from(release.json()), file)
        assertEquals(apk, file.readText())
    }
    @Test fun rejectsDamagedFile() {
        publish()
        server.enqueue(MockResponse().setBody("CONTENIDO"))
        val file = File(tmp.root, "a.apk")
        assertThrows(UserMessage::class.java) { client.download(client.latest()!!, file) }
        assertEquals(0, tmp.root.list()!!.size)
    }
    @Test fun ignoresUnverifiableReleases() {
        publish(digest = "")
        assertNull(client.latest())
        publish(url = "https://ejemplo.com/f.apk")
        assertNull(client.latest())
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(client.latest())
    }
}
