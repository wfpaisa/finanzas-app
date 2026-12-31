package app.finanzas.backup

import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class DriveClientTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val client by lazy { DriveClient("demo", server.url("/").toString()) }
    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()
    private fun enqueue(json: String) = server.enqueue(MockResponse().setBody(json))
    private fun folder() = enqueue("""{"files":[{"id":"folder"}]}""")
    private fun session() = server.enqueue(MockResponse().setHeader("Location",server.url("/session")))
    @Test fun unauthorized() {
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(401, assertThrows(DriveError::class.java) { client.list() }.code)
    }
    @Test fun paginated() {
        folder()
        enqueue("""{"files":[{"id":"1","name":"finanzas-2026.zip"}],"nextPageToken":"next"}""")
        enqueue("""{"files":[{"id":"2","name":"finanzas-2025.finz"}]}""")
        assertEquals(2, client.list().size)
        repeat(2) { server.takeRequest() }
        assertEquals("next", server.takeRequest().requestUrl!!.queryParameter("pageToken"))
    }
    @Test fun resumeAfterInterruption() {
        folder()
        session()
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(308).setHeader("Range","bytes=0-2"))
        enqueue("{}")
        enqueue("""{"files":[]}""")
        client.upload(tmp.newFile().apply { writeText("abcdef") }, "finanzas-2026.zip")
        repeat(3) { server.takeRequest() }
        assertEquals("bytes */6", server.takeRequest().getHeader("Content-Range"))
        val last = server.takeRequest()
        assertEquals("bytes 3-5/6", last.getHeader("Content-Range"))
        assertEquals("def", last.body.readUtf8())
    }
    @Test fun retainThirty() {
        folder()
        session()
        enqueue("{}")
        enqueue((1..31).joinToString(",", """{"files":[""", "]}") { """{"name":"finanzas-$it.zip","id":"$it"}""" })
        server.enqueue(MockResponse().setResponseCode(204))
        client.upload(tmp.newFile().apply { writeText("demo") }, "finanzas-2026.zip")
        repeat(4) { server.takeRequest() }
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/drive/v3/files/31", request.path)
    }
}
