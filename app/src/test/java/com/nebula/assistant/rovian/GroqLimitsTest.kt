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
