package com.tyranor.next.core.updater

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateNotificationDeliveryTest {
    @Test
    fun createsTheChannelBeforePostingAndOnlyThenMarksTheVersion() {
        val operations = mutableListOf<String>()
        val posted = postUpdateNotification(
            ensureChannel = { operations += "channel" },
            post = {
                operations += "notify"
                true
            },
            markNotified = { operations += "remember version" },
        )

        assertTrue(posted)
        assertEquals(listOf("channel", "notify", "remember version"), operations)
    }

    @Test
    fun channelFailureSkipsPostingAndKeepsTheVersionEligible() {
        var attemptedPost = false
        var notifiedVersion: String? = null
        val version = "1.19"

        assertFalse(postUpdateNotification(
            ensureChannel = { error("channel unavailable") },
            post = {
                attemptedPost = true
                true
            },
            markNotified = { notifiedVersion = version },
        ))
        assertFalse(attemptedPost)
        assertNull(notifiedVersion)
        assertTrue(shouldNotifyUpdate(version, notifiedVersion))
    }

    @Test
    fun aFailedPostCanRetryAndACompletedPostDeduplicates() {
        var notifiedVersion: String? = null
        val version = "1.19"
        val markNotified: () -> Unit = { notifiedVersion = version }

        assertFalse(postUpdateNotification({}, { error("post failed") }, markNotified))
        assertNull(notifiedVersion)
        assertTrue(shouldNotifyUpdate(version, notifiedVersion))
        assertTrue(postUpdateNotification({}, { true }, markNotified))
        assertEquals(version, notifiedVersion)
        assertFalse(shouldNotifyUpdate(version, notifiedVersion))
    }

    @Test
    fun postingCancellationPropagatesUnchangedWithoutMarkingTheVersion() {
        val cancellation = CancellationException("posting cancelled")
        var marked = false

        val thrown = assertThrows(CancellationException::class.java) {
            postUpdateNotification({}, { throw cancellation }, { marked = true })
        }

        assertSame(cancellation, thrown)
        assertFalse(marked)
    }

    @Test
    fun permissionRevokedBeforePostingDoesNotMarkTheVersion() {
        var marked = false

        assertFalse(postUpdateNotification({}, { false }, { marked = true }))
        assertFalse(marked)
    }
}
