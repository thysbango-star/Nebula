package com.nebula.assistant.rovian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroqLimitsTest {
    @Test fun readsGroqWaitTimes() {
        val tpm = "Rate limit reached for model `openai/gpt-oss-120b` on tokens per minute (TPM): Limit 8000, Used 7000, Requested 2400. Please try again in 10.5s. Need more tokens? Upgrade at https://console.groq.com/settings/billing"
        assertEquals(10.5, Stream.waitHint(tpm)!!, 0.001)
        assertEquals(0.45, Stream.waitHint("Please try again in 450ms.")!!, 0.001)
        assertEquals(63.5, Stream.waitHint("Please try again in 1m3.5s.")!!, 0.001)
        assertNull(Stream.waitHint("Invalid API Key"))
    }
}

class GroqReasonTest {
    @Test fun saysWhyBriefly() {
        val tpd = Stream.Failed(429, "Rate limit reached for model `openai/gpt-oss-120b` on tokens per day (TPD): Limit 200000, Used 199000, Requested 5200. Please try again in 31m2.5s.", 1862.5)
        assertEquals("today's free token allowance is used up (back in about 31 min)", Stream.reason(tpd))
        val big = Stream.Failed(413, "Request too large for model `openai/gpt-oss-120b` on tokens per minute (TPM): Limit 8000, Requested 9100")
        assertEquals("the request is too big for the free plan", Stream.reason(big))
        val tpm = Stream.Failed(429, "Rate limit reached on tokens per minute (TPM): Limit 8000. Please try again in 24.1s.", 24.1)
        assertEquals("at the free plan's limit for this minute (back in 24 s)", Stream.reason(tpm))
    }
}
