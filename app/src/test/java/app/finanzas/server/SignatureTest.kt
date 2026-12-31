package app.finanzas.server

import org.junit.Assert.assertEquals
import org.junit.Test

class SignatureTest {
    @Test fun usesHexTextAsUtf8Key() {
        assertEquals("89cb3567611cf5bb1b3f25d52126fbd3359dfcb7d6b866fbfc6d2e630a69f890",
            signature("01".repeat(32), "nonce"))
    }
}
