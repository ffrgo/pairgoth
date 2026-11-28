package org.jeudego.pairgoth.test

import org.jeudego.pairgoth.web.Webhook
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.regex.PatternSyntaxException
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebhookAllowTest: TestBase() {

    @Test
    fun `unset or blank lets every tournament through`() {
        assertTrue(Webhook.allowRegex(null).matches("CoupeLIM2026"))
        assertTrue(Webhook.allowRegex("  ").matches("anything"))
    }

    @Test
    fun `the regex must match the whole short name`() {
        val exact = Webhook.allowRegex("CoupeLIM2026")
        assertTrue(exact.matches("CoupeLIM2026"))
        assertFalse(exact.matches("CoupeLIM2026-bis"), "a prefix match is not enough")
        assertFalse(exact.matches("XCoupeLIM2026"))
        val several = Webhook.allowRegex(" CoupeLIM.*|20261205-.* ")
        assertTrue(several.matches("CoupeLIM2027"))
        assertTrue(several.matches("20261205-Toulouse"))
        assertFalse(several.matches("20261113-TournoiSpeedy"))
    }

    @Test
    fun `an invalid regex is an error, not a silent refusal`() {
        assertThrows<PatternSyntaxException> { Webhook.allowRegex("Coupe(") }
    }
}
