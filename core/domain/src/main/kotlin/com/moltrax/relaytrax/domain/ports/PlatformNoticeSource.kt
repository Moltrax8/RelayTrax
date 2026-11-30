package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SourceApproval

/**
 * Opens a source of new-event metadata. P04 ships only a test fake; the real Android adapter
 * arrives in P08. No root, scraping, default-SMS-role tricks or historical import.
 */
interface PlatformNoticeSource {
    fun open(approval: SourceApproval): Outcome<NoticeSession>
}
