package app.finanzas.capture

import app.finanzas.filter.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureOutcomeTest {
    @Test fun acceptedNoticeIsQueued() {
        assertEquals(CaptureOutcome.QUEUED, CaptureOutcome.from(Decision.ACCEPTED))
    }
    @Test fun rejectedContentIsDiscarded() {
        listOf(Decision.NO_AMOUNT, Decision.HAS_LINK, Decision.ADVERTISING, Decision.VERIFICATION_CODE, Decision.MANUAL).forEach {
            assertEquals(CaptureOutcome.DISCARDED, CaptureOutcome.from(it))
        }
    }
    @Test fun sourcesOutsideTheRulesAreIgnored() {
        listOf(Decision.APP_NOT_ALLOWED, Decision.SENDER_NOT_ALLOWED, Decision.PREFIX_NOT_ALLOWED).forEach {
            assertEquals(CaptureOutcome.IGNORED_NOT_ALLOWED, CaptureOutcome.from(it))
        }
    }
    @Test fun duplicatesTakePrecedenceOverEveryFilterDecision() {
        Decision.entries.forEach { assertEquals(CaptureOutcome.DUPLICATE, CaptureOutcome.from(it, duplicate = true)) }
    }
}
