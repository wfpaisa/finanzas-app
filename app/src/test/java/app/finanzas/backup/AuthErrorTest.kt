package app.finanzas.backup

import org.junit.Assert.assertTrue
import org.junit.Test

class AuthErrorTest {
    @Test fun explainsEveryFailure() {
        assertTrue("no reconoce" in authError(10).message)
        assertTrue("no reconoce" in authError(16, "16: [28444] Developer console is not set up correctly.").message)
        assertTrue("cerraste la ventana" in authError(16).message)
        assertTrue("internet" in authError(7).message)
        assertTrue("Código de Google: 8" in authError(8, "8: null").message)
    }
}
