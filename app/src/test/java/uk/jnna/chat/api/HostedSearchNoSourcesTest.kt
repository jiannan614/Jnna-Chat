package uk.jnna.chat.api

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The terminal diagnostic only fires for the case it can describe: search really was requested and
 * answered, yet not one source came back. Firing for a failed or empty generation would make the
 * log line noise and hide the real signal.
 */
class HostedSearchNoSourcesTest {

    @Test
    fun firesOnlyWhenSearchWasEffectiveAndTheReplyHasNoSource() {
        assertTrue(
            hostedSearchReturnedNoSources(
                searchEffective = true,
                replyHasText = true,
                citationCount = 0,
            ),
        )
    }

    @Test
    fun staysSilentWhenAnySourceArrived() {
        assertFalse(
            hostedSearchReturnedNoSources(
                searchEffective = true,
                replyHasText = true,
                citationCount = 1,
            ),
        )
    }

    @Test
    fun staysSilentWhenSearchNeverMadeItOntoTheRequest() {
        assertFalse(
            hostedSearchReturnedNoSources(
                searchEffective = false,
                replyHasText = true,
                citationCount = 0,
            ),
        )
    }

    @Test
    fun staysSilentForAnEmptyOrFailedReply() {
        // An empty reply means "the model said nothing", which is reported elsewhere; a search
        // diagnostic on top of it would blame the wrong subsystem.
        assertFalse(
            hostedSearchReturnedNoSources(
                searchEffective = true,
                replyHasText = false,
                citationCount = 0,
            ),
        )
    }
}
