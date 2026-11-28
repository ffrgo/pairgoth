package org.jeudego.pairgoth.test

import com.republicate.kson.Json
import org.jeudego.pairgoth.model.Tournament
import org.jeudego.pairgoth.model.fromJson
import org.jeudego.pairgoth.model.toFullJson
import org.jeudego.pairgoth.model.toJson
import org.jeudego.pairgoth.store.MemoryStore
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.fail

/**
 * A tournament's own website (url + secret): saved with the main form, kept by other edits,
 * shown to whoever reads the tournament, but never in the event stream nor in an export file.
 */
class TournamentWebhookTest : TestBase() {

    private val site = Json.Object("url" to "https://example.org/wp-json/pairgoth/v1/", "secret" to "s3cr3t")

    private fun webhook(tid: Int) = TestAPI.get("/api/tour/$tid").asObject().getObject("webhook")

    @Test
    fun `own website round trip`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", BasicTests.aMMTournament).asObject().getInt("id") ?: fail("no tournament id")
        assertNull(webhook(tid), "none by default")

        TestAPI.put("/api/tour/$tid", Json.Object("webhook" to site))
        assertEquals("https://example.org/wp-json/pairgoth/v1", webhook(tid)?.getString("url"), "trailing slash dropped")
        assertEquals("s3cr3t", webhook(tid)?.getString("secret"))

        TestAPI.put("/api/tour/$tid", Json.Object("name" to "Renamed"))
        assertEquals("s3cr3t", webhook(tid)?.getString("secret"), "an edit without it keeps it")

        assertFalse(TestAPI.getJson("/api/tour/$tid").contains("s3cr3t"), "no secret in an export file")

        TestAPI.put("/api/tour/$tid", Json.Object("webhook" to Json.Object("url" to " ", "secret" to "s3cr3t")))
        assertNull(webhook(tid), "a blank url clears it")
    }

    @Test
    fun `only https, and with a secret`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", BasicTests.aMMTournament).asObject().getInt("id") ?: fail("no tournament id")
        val http = TestAPI.put("/api/tour/$tid", Json.Object("webhook" to Json.Object("url" to "http://example.org", "secret" to "x"))).asObject()
        assertEquals(false, http.getBoolean("success"))
        val noSecret = TestAPI.put("/api/tour/$tid", Json.Object("webhook" to Json.Object("url" to "https://example.org"))).asObject()
        assertEquals(false, noSecret.getBoolean("success"))
        assertNull(webhook(tid))
    }

    @Test
    fun `the event payload has no website`() {
        val tour = Tournament.fromJson(Json.MutableObject(BasicTests.aMMTournament).set("webhook", site))
        assertEquals("s3cr3t", tour.toFullJson().getObject("webhook")?.getString("secret"), "persisted")
        assertFalse(tour.toJson().containsKey("webhook"), "toJson feeds the instance-wide event stream")
    }
}
