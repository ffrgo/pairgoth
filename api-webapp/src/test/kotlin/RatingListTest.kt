package org.jeudego.pairgoth.test

import com.republicate.kson.Json
import org.jeudego.pairgoth.store.MemoryStore
import org.jeudego.pairgoth.test.BasicTests.Companion.aTournament
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

// The reference rating list: the national one by default in France, EGF elsewhere, and the organizer's choice
// once made (an international tournament in France may want EGF ratings).
class RatingListTest: TestBase() {

    private fun create(vararg fields: Pair<String, Any>) = TestAPI.post("/api/tour",
        Json.MutableObject(aTournament).also { t -> fields.forEach { (k, v) -> t[k] = v } })
        .asObject().getInt("id") ?: fail("no tournament id")
    private fun ratings(id: Int) = TestAPI.get("/api/tour/$id").asObject().getString("ratings")

    @Test
    fun `the default follows the country`() {
        MemoryStore.reset()
        assertEquals("ffg", ratings(create("country" to "fr")))
        assertEquals("egf", ratings(create("country" to "de")))
    }

    @Test
    fun `an explicit choice is kept across edits`() {
        MemoryStore.reset()
        val id = create("country" to "fr", "ratings" to "egf")
        assertEquals("egf", ratings(id))
        TestAPI.put("/api/tour/$id", Json.Object("rounds" to 3))
        assertEquals("egf", ratings(id), "a settings edit without the field keeps it")
        TestAPI.put("/api/tour/$id", Json.Object("ratings" to "FFG"))
        assertEquals("ffg", ratings(id))
    }

    @Test
    fun `an unknown list is refused`() {
        MemoryStore.reset()
        val id = create("country" to "fr")
        assertTrue(TestAPI.put("/api/tour/$id", Json.Object("ratings" to "aga")).asObject().getBoolean("success") == false)
        assertEquals("ffg", ratings(id))
    }
}
