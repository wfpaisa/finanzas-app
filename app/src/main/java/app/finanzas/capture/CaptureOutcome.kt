package app.finanzas.capture

import app.finanzas.filter.Decision

enum class CaptureOutcome {
    QUEUED, DISCARDED, DUPLICATE, IGNORED_NOT_ALLOWED;

    companion object {
        fun from(decision: Decision, duplicate: Boolean = false): CaptureOutcome = when {
            duplicate -> DUPLICATE
            decision == Decision.ACCEPTED -> QUEUED
            decision in setOf(Decision.APP_NOT_ALLOWED, Decision.SENDER_NOT_ALLOWED, Decision.PREFIX_NOT_ALLOWED) -> IGNORED_NOT_ALLOWED
            else -> DISCARDED
        }
    }
}
