package org.jeudego.pairgoth.test

import com.republicate.kson.Json
import org.jeudego.pairgoth.model.Tournament
import org.jeudego.pairgoth.model.fromJson
import org.jeudego.pairgoth.model.toFullJson
import org.jeudego.pairgoth.store.MemoryStore
import org.jeudego.pairgoth.store._nextGameId
import org.jeudego.pairgoth.test.BasicTests.Companion.aPlayer
import org.jeudego.pairgoth.test.BasicTests.Companion.aRengoTournament
import org.jeudego.pairgoth.test.BasicTests.Companion.aTeamTournament
import org.jeudego.pairgoth.test.BasicTests.Companion.anotherPlayer
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class TeamTest {
    @Test
    fun `team tournament, MacMahon`() {
        var resp = TestAPI.post("/api/tour", aRengoTournament).asObject()
        assertTrue(resp.getBoolean("success") == true, "expecting success")
        val aTeamTournamentID = resp.getInt("id")
        resp = TestAPI.post("/api/tour/$aTeamTournamentID/part", aPlayer).asObject()
        assertTrue(resp.getBoolean("success") == true, "expecting success")
        val aTeamPlayerID = resp.getInt("id") ?: fail("id cannot be null")
        resp = TestAPI.post("/api/tour/$aTeamTournamentID/part", anotherPlayer).asObject()
        assertTrue(resp.getBoolean("success") == true, "expecting success")
        val anotherTeamPlayerID = resp.getInt("id") ?: fail("id cannot be null")
        var arr = TestAPI.get("/api/tour/$aTeamTournamentID/pair/1").asObject().getArray("pairables")
        assertEquals("[]", arr.toString(), "expecting an empty array")
        resp = TestAPI.post("/api/tour/$aTeamTournamentID/team", Json.parse("""{ "name":"The Buffallos", "players":[$aTeamPlayerID, $anotherTeamPlayerID], "final":true }""")?.asObject() ?: fail("no null allowed here")).asObject()
        assertTrue(resp.getBoolean("success") == true, "expecting success")
        val aTeamID = resp.getInt("id") ?: error("no null allowed here")
        resp = TestAPI.get("/api/tour/$aTeamTournamentID/team/$aTeamID").asObject()
        assertEquals("""{"id":$aTeamID,"name":"The Buffallos","players":[$aTeamPlayerID,$anotherTeamPlayerID],"rating":1750,"rank":-3,"country":"FR","names":["Burma Nestor","Poirot Hercule"],"ranks":[-5,-1],"members":[{"id":$anotherTeamPlayerID,"name":"Poirot Hercule","rank":-1,"pro":0,"rating":1950},{"id":$aTeamPlayerID,"name":"Burma Nestor","rank":-5,"pro":0,"rating":1550}]}""", resp.toString(), "expecting team description, members in board order")
        arr = TestAPI.get("/api/tour/$aTeamTournamentID/pair/1").asObject().getArray("pairables")
        assertEquals("[$aTeamID]", arr.toString(), "expecting a singleton array")
        // a player belongs to at most one team: reusing them must be refused
        resp = TestAPI.post("/api/tour/$aTeamTournamentID/team", Json.parse("""{ "name":"The Billies", "players":[$aTeamPlayerID, $anotherTeamPlayerID], "final":true }""")?.asObject() ?: fail("no null here")).asObject()
        assertTrue(resp.getBoolean("success") == false, "expecting failure")
        resp = TestAPI.post("/api/tour/$aTeamTournamentID/part", Json.Object("name" to "Maigret", "firstname" to "Jules", "rating" to 1500, "rank" to -6, "country" to "FR", "club" to "75Op", "final" to true)).asObject()
        val aThirdPlayerID = resp.getInt("id") ?: fail("id cannot be null")
        resp = TestAPI.post("/api/tour/$aTeamTournamentID/part", Json.Object("name" to "Holmes", "firstname" to "Sherlock", "rating" to 1700, "rank" to -4, "country" to "GB", "club" to "Lond", "final" to true)).asObject()
        val aFourthPlayerID = resp.getInt("id") ?: fail("id cannot be null")
        resp = TestAPI.post("/api/tour/$aTeamTournamentID/team", Json.parse("""{ "name":"The Billies", "players":[$aThirdPlayerID, $aFourthPlayerID], "final":true }""")?.asObject() ?: fail("no null here")).asObject()
        assertTrue(resp.getBoolean("success") == true, "expecting success")
        val anotherTeamID = resp.getInt("id") ?: fail("no null here")
        arr = TestAPI.get("/api/tour/$aTeamTournamentID/pair/1").asObject().getArray("pairables")
        assertEquals("[$aTeamID,$anotherTeamID]", arr.toString(), "expecting two pairables")
        arr = TestAPI.post("/api/tour/$aTeamTournamentID/pair/1", Json.parse("""["all"]""")).asArray()
        assertTrue(resp.getBoolean("success") == true, "expecting success")
        // TODO check pairing
        // val expected = """"["id":1,"w":5,"b":6,"h":3,"r":"?"]"""
    }

    // Operator reports (LRA 2026, tournaments 280/231): deleting a player who belongs to a team left a
    // dangling member id in the team. The team silently shrank in memory (fewer individual boards, lost
    // results), and on the next reload teamFromJson() rejected the missing id with "invalid player id",
    // making the whole tournament unloadable ("tout est HS").
    @Test
    fun `deleting a team member must not corrupt the tournament`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        val p1 = TestAPI.post("/api/tour/$tid/part", aPlayer).asObject().getInt("id") ?: fail("no player id")
        val p2 = TestAPI.post("/api/tour/$tid/part", anotherPlayer).asObject().getInt("id") ?: fail("no player id")
        TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"The Buffallos", "players":[$p1, $p2], "final":true }""")?.asObject() ?: fail("no null here"))
        // delete a player belonging to a (still unpaired) team
        try { TestAPI.delete("/api/tour/$tid/part/$p1", Json.Object()) }
        catch (e: Throwable) { /* refusing the deletion is an acceptable fix; corrupting the tournament is not */ }
        // the tournament must still load: a serialize → reload round-trip is the exact path that crashes
        // for the operator (FileStore persists toFullJson() and reparses it via Tournament.fromJson())
        val tournament = MemoryStore.getTournament(tid) ?: fail("tournament vanished")
        Tournament.fromJson(tournament.toFullJson())
    }

    // Operator report (EGC 2026 Nations Cup): a create-team response lost on venue wifi → the operator
    // resubmitted the same selection 10s later → two identical teams sharing all seven players, both
    // pairable. The server now enforces "a player belongs to at most one team" on team POST and PUT.
    @Test
    fun `a player must not land in two teams`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to 1800, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        val p1 = addPlayer("Aaa")
        val p2 = addPlayer("Bbb")
        val p3 = addPlayer("Ccc")
        val p4 = addPlayer("Ddd")
        TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"Duo", "players":[$p1,$p2] }""")?.asObject() ?: fail("no null here"))
        // the exact prod scenario: identical resubmission
        val dup = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"Duo", "players":[$p1,$p2] }""")?.asObject() ?: fail("no null here")).asObject()
        assertTrue(dup.getBoolean("success") == false, "duplicate team must be refused")
        assertTrue(dup.getString("error")!!.contains("already in team"), "expecting the guard's message")
        val teamB = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"Other", "players":[$p3,$p4] }""")?.asObject() ?: fail("no null here"))
            .asObject().getInt("id") ?: fail("no team id")
        // a PUT must not steal another team's member...
        assertTrue(TestAPI.put("/api/tour/$tid/team/$teamB", Json.parse("""{ "players":[$p3,$p1] }"""))
            .asObject().getBoolean("success") == false, "member theft must be refused")
        // ...but reshuffling its own members stays legal (join/leave/rename path)
        assertTrue(TestAPI.put("/api/tour/$tid/team/$teamB", Json.parse("""{ "players":[$p4] }"""))
            .asObject().getBoolean("success") == true)
    }

    // A tournament-form edit rebuilds the TeamTournament but used to transplant the old inner-class
    // Team objects, still bound to the pre-edit instance: player edits made after the edit (e.g.
    // benching a substitute) were invisible to Team.canPlay, so a 3-player TEAM2 stayed unpairable
    // while the roster showed the skip. Teams must be re-parented onto the new instance.
    @Test
    fun `player edits after a tournament edit must be visible to teams`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        val p1 = addPlayer("Aaa", 1800)
        val p2 = addPlayer("Bbb", 1790)
        val sub = addPlayer("Ccc", 1780)
        val team = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"Trio", "players":[$p1,$p2,$sub], "final":true }""")?.asObject() ?: fail("no null here"))
            .asObject().getInt("id") ?: fail("no team id")
        // 3 active players on a 2-board team: not pairable yet
        assertEquals("[]", TestAPI.get("/api/tour/$tid/pair/1").asObject().getArray("pairables").toString())
        // edit the tournament form (rounds 2 → 4): rebuilds the tournament instance
        TestAPI.put("/api/tour/$tid", Json.Object("rounds" to 4)).asObject().also { assertTrue(it.getBoolean("success")!!) }
        // bench the substitute for round 1
        TestAPI.put("/api/tour/$tid/part/$sub", Json.Object("skip" to Json.Array(1))).asObject().also { assertTrue(it.getBoolean("success")!!) }
        // the team must now be pairable: exactly 2 active players
        assertEquals("[$team]", TestAPI.get("/api/tour/$tid/pair/1").asObject().getArray("pairables").toString())
    }

    // Team rating/rank are live means over the current members: a member's rating update or a
    // roster change must be reflected immediately (they feed pairing via effectiveRank), instead
    // of staying frozen at the value computed when the team was created.
    @Test
    fun `team rating follows member ratings and roster changes`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        val p1 = addPlayer("Aaa", 1900)
        val p2 = addPlayer("Bbb", 1700)
        val team = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"Duo", "players":[$p1,$p2], "final":true }""")?.asObject() ?: fail("no null here"))
            .asObject().getInt("id") ?: fail("no team id")
        fun teamRating() = TestAPI.get("/api/tour/$tid/team/$team").asObject().getInt("rating")
        assertEquals(1800, teamRating(), "team rating must be the members' mean")
        // a ratings refresh reaches the team
        TestAPI.put("/api/tour/$tid/part/$p1", Json.Object("rating" to 2100))
        assertEquals(1900, teamRating(), "a member's rating update must reach the team mean")
        // a roster change reaches the team
        val p3 = addPlayer("Ccc", 2100)
        TestAPI.put("/api/tour/$tid/team/$team", Json.parse("""{ "players":[$p1,$p3] }"""))
        assertEquals(2100, teamRating(), "a roster change must reach the team mean")
    }

    // Team final is live too: a team built around a preliminary registration becomes pairable
    // the moment that member is finalized (it used to stay frozen non-final until a team PUT).
    @Test
    fun `team final follows member finalization`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, final: Boolean) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to 1800, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to final)).asObject().getInt("id") ?: fail("no player id")
        val p1 = addPlayer("Aaa", true)
        val p2 = addPlayer("Bbb", false)
        val team = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"Duo", "players":[$p1,$p2] }""")?.asObject() ?: fail("no null here"))
            .asObject().getInt("id") ?: fail("no team id")
        fun pairables() = TestAPI.get("/api/tour/$tid/pair/1").asObject().getArray("pairables").toString()
        assertEquals("[]", pairables(), "a team with a preliminary member must not be pairable")
        TestAPI.put("/api/tour/$tid/part/$p2", Json.Object("final" to true))
        assertEquals("[$team]", pairables(), "finalizing the member must make the team pairable")
    }

    // A late arrival must be addable to an already paired team: they are auto-skipped for the
    // rounds the team already played (pairing untouched), instead of the PUT failing with
    // "team is playing round #N".
    @Test
    fun `a late arrival can join an already paired team`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        fun addTeam(name: String, p1: Int, p2: Int) = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"$name", "players":[$p1,$p2], "final":true }""")?.asObject() ?: fail("no null"))
            .asObject().getInt("id") ?: fail("no team id")
        val alpha = addPlayer("Alpha", 1900)
        val beta = addPlayer("Beta", 1800)
        val alphas = addTeam("Alphas", alpha, beta)
        addTeam("Gammas", addPlayer("Gamma", 1700), addPlayer("Delta", 1600))
        TestAPI.post("/api/tour/$tid/pair/1", Json.parse("""["all"]"""))
        val gameBefore = TestAPI.get("/api/tour/$tid/pair/1").asObject().getArray("games").toString()
        val late = addPlayer("Epsilon", 2000)
        val resp = TestAPI.put("/api/tour/$tid/team/$alphas",
            Json.parse("""{ "players":[$alpha,$beta,$late] }""")).asObject()
        assertTrue(resp.getBoolean("success") == true, "a late arrival must be accepted")
        assertEquals("[1]", TestAPI.get("/api/tour/$tid/part/$late").asObject().getArray("skip").toString(),
            "the late arrival must sit out the already paired round")
        assertEquals(gameBefore, TestAPI.get("/api/tour/$tid/pair/1").asObject().getArray("games").toString(),
            "the round 1 pairing must be untouched")
        // members already aboard must not get skipped
        assertTrue(TestAPI.get("/api/tour/$tid/part/$alpha").asObject().getArray("skip") == null)
    }

    // Builds a TEAM2 with two full teams, pairs round 1 (one match over two boards), and lets the
    // board-0 white team win EVERY board (whatever stones it holds). Returns (tournamentId, teamGame).
    private fun sweptTeamMatch(): Pair<Int, Json.Object> {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        fun addTeam(name: String, p1: Int, p2: Int) = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"$name", "players":[$p1,$p2], "final":true }""")?.asObject() ?: fail("no null"))
            .asObject().getInt("id") ?: fail("no team id")
        addTeam("Alphas", addPlayer("Alpha", 1900), addPlayer("Beta", 1800))
        addTeam("Gammas", addPlayer("Gamma", 1700), addPlayer("Delta", 1600))
        TestAPI.post("/api/tour/$tid/pair/1", Json.parse("""["all"]"""))
        val pairing = TestAPI.get("/api/tour/$tid/pair/1").asObject()
        val teamGame = pairing.getArray("games")?.getJson(0)?.asObject() ?: fail("no team game")
        val whiteTeamPlayers = TestAPI.get("/api/tour/$tid/team/${teamGame.getInt("w")}").asObject()
            .getArray("players")!!.map { (it as Number).toInt() }.toSet()
        pairing.getArray("individualGames")!!.forEach { obj ->
            val ig = obj as Json.Object
            val whiteTeamHoldsWhite = whiteTeamPlayers.contains(ig.getInt("w"))
            TestAPI.put("/api/tour/$tid/res/1",
                Json.parse("""{"id":${ig.getInt("id")},"result":"${if (whiteTeamHoldsWhite) "w" else "b"}"}"""))
        }
        return tid to teamGame
    }

    private fun teamGame(tid: Int, id: Int?) = TestAPI.get("/api/tour/$tid/pair/1").asObject()
        .getArray("games")!!.map { it as Json.Object }.first { it.getInt("id") == id }
    private fun boards(tid: Int) = TestAPI.get("/api/tour/$tid/pair/1").asObject()
        .getArray("individualGames")!!.map { it as Json.Object }

    // A team match result must reflect which TEAMS won their boards, not which stone colours won.
    // Boards alternate colours, so counting white stones turned a 2-0 sweep into a "draw".
    @Test
    fun `team result follows team wins, not stone colours`() {
        val (tid, tg) = sweptTeamMatch()
        assertEquals("w", teamGame(tid, tg.getInt("id")).getString("r"),
            "the white team swept both boards — the match must be a white win, not a draw")
    }

    // Equal board sums are a draw: half a point for each team (EGF tournament system rules). The
    // match used to stay "unknown", indistinguishable from a match still being played.
    @Test
    fun `a team match with equal board sums is a draw`() {
        val (tid, tg) = sweptTeamMatch()
        val board = boards(tid).first()
        // flip one of the two boards: 1-1
        TestAPI.put("/api/tour/$tid/res/1",
            Json.parse("""{"id":${board.getInt("id")},"result":"${if (board.getString("r") == "w") "b" else "w"}"}"""))
        assertEquals("=", teamGame(tid, tg.getInt("id")).getString("r"), "one board each is a draw")

        // scores are rounded down by default (EGF), so read them unrounded to see the half point
        TestAPI.put("/api/tour/$tid", Json.parse("""{"pairing":{"main":{"roundDownScore":false}}}"""))
        val standings = TestAPI.get("/api/tour/$tid/standings/1").asArray().map { it as Json.Object }
        assertEquals(2, standings.size)
        standings.forEach { assertEquals(0.5, it.getDouble("NBW"), "each team scores half a point") }
    }

    // "Number of Board Wins = Sum of a team's game results in all rounds. It can be applied only in
    // a team tournament. There it is highly meaningful and should be the first tiebreaker." (EGF)
    @Test
    fun `board wins are the first tie-break of a team tournament`() {
        val (tid, tg) = sweptTeamMatch()
        val placement = TestAPI.get("/api/tour/$tid").asObject().getObject("pairing")!!.getArray("placement")!!
        assertEquals("MMS", placement[0], "the main score comes first")
        assertEquals("BDW", placement[1], "board wins are the first tie-break")

        val standings = TestAPI.get("/api/tour/$tid/standings/1").asArray().map { it as Json.Object }
        val winner = standings.first { it.getInt("id") == tg.getInt("w") }
        val loser = standings.first { it.getInt("id") == tg.getInt("b") }
        assertEquals(2.0, winner.getDouble("BDW"), "the sweeping team won both boards")
        assertEquals(0.0, loser.getDouble("BDW"))
        assertEquals(1, winner.getInt("place"), "and is placed first")
    }

    // The team standings show the score of each match, "5+(4)"; the exported result string is unchanged.
    @Test
    fun `team standings carry the board wins of each match`() {
        val (tid, tg) = sweptTeamMatch()
        fun scores() = TestAPI.get("/api/tour/$tid/standings/2").asArray().map { it as Json.Object }
            .associate { it.getInt("id") to it.getArray("boardWins")?.toList() }
        val (white, black) = tg.getInt("w") to tg.getInt("b")
        assertEquals(mapOf(white to listOf(2.0, null), black to listOf(0.0, null)), scores())
        val (first, second) = boards(tid)
        TestAPI.put("/api/tour/$tid/res/1", Json.Object("id" to first.getInt("id"), "result" to "="))
        assertEquals(mapOf(white to listOf(1.5, null), black to listOf(0.5, null)), scores(), "a jigo is half a win")
        listOf(first, second).forEach {
            TestAPI.put("/api/tour/$tid/res/1", Json.Object("id" to it.getInt("id"), "result" to "?"))
        }
        assertEquals(mapOf(white to null, black to null), scores(), "no result, no score")
        val rows = TestAPI.get("/api/tour/$tid/standings/1").asArray().map { it as Json.Object }
        assertTrue(rows.all { (it.getArray("results")!![0] as String).matches(Regex("\\d\\?/[wb]\\d*")) })
        assertTrue(TestAPI.get("/api/tour/$tid/standings/1?individual_standings=true").asArray()
            .none { (it as Json.Object).containsKey("boardWins") }, "players have no match score")
    }

    // BDW3, BDW2, BDW1: board wins on the first boards only, boards being ordered by rating.
    @Test
    fun `upper board wins count the first boards only`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", Json.MutableObject(aTeamTournament).set("type", "TEAM3"))
            .asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        fun addTeam(name: String, players: List<Int>) = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"$name", "players":$players, "final":true }""")?.asObject() ?: fail("no null"))
            .asObject().getInt("id") ?: fail("no team id")
        // registered weakest first: the board order must come from the ratings
        val alphaPlayers = listOf(addPlayer("Ccc", 1700), addPlayer("Bbb", 1800), addPlayer("Aaa", 1900))
        val alphas = addTeam("Alphas", alphaPlayers)
        val gammas = addTeam("Gammas", listOf(addPlayer("Fff", 1400), addPlayer("Eee", 1500), addPlayer("Ddd", 1600)))
        TestAPI.put("/api/tour/$tid", Json.Object(
            "pairing" to Json.Object("placement" to Json.Array("MMS", "BDW3", "BDW2", "BDW1"))))
        TestAPI.post("/api/tour/$tid/pair/1", Json.parse("""["all"]"""))
        val boards = boards(tid)
        assertEquals(3, boards.size)
        assertTrue(alphaPlayers.last() in listOf(boards[0].getInt("w"), boards[0].getInt("b")),
            "the strongest player sits at the first board")
        // Alphas win boards 1 and 2, Gammas win board 3
        boards.forEachIndexed { i, board ->
            val alphasHoldWhite = alphaPlayers.contains(board.getInt("w"))
            val alphasWin = i < 2
            TestAPI.put("/api/tour/$tid/res/1",
                Json.parse("""{"id":${board.getInt("id")},"result":"${if (alphasHoldWhite == alphasWin) "w" else "b"}"}"""))
        }
        val standings = TestAPI.get("/api/tour/$tid/standings/1").asArray().map { it as Json.Object }
        fun wins(team: Int) = standings.first { it.getInt("id") == team }
            .let { row -> listOf("BDW3", "BDW2", "BDW1").map { row.getDouble(it) } }
        assertEquals(listOf(2.0, 2.0, 1.0), wins(alphas))
        assertEquals(listOf(1.0, 0.0, 0.0), wins(gammas), "a win on the third board counts for BDW3 only")
    }

    // Pairing an odd number of teams used to fail (500): boards were being built for the bye.
    @Test
    fun `an odd number of teams can be paired`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        listOf("A", "B", "C").forEachIndexed { i, team ->
            TestAPI.post("/api/tour/$tid/team", Json.Object("name" to team,
                "players" to Json.Array(addPlayer("${team}aa", 1900 - 100 * i), addPlayer("${team}bb", 1850 - 100 * i))))
        }
        val resp = TestAPI.post("/api/tour/$tid/pair/1", Json.parse("""["all"]"""))
        assertTrue(resp.isArray, "pairing must succeed: $resp")
        val pairing = TestAPI.get("/api/tour/$tid/pair/1").asObject()
        assertEquals(2, pairing.getArray("games")!!.size, "one match and one bye")
        assertEquals(2, pairing.getArray("individualGames")!!.size, "boards for the match only")
    }

    // ... but only once every board is in: a half-entered match is pending, not tied.
    @Test
    fun `a half entered team match stays pending`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        fun addTeam(name: String, p1: Int, p2: Int) = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"$name", "players":[$p1,$p2], "final":true }""")?.asObject() ?: fail("no null"))
            .asObject().getInt("id") ?: fail("no team id")
        addTeam("Alphas", addPlayer("Alpha", 1900), addPlayer("Beta", 1800))
        addTeam("Gammas", addPlayer("Gamma", 1700), addPlayer("Delta", 1600))
        TestAPI.post("/api/tour/$tid/pair/1", Json.parse("""["all"]"""))
        val tg = TestAPI.get("/api/tour/$tid/pair/1").asObject().getArray("games")!!.getObject(0)!!
        assertEquals("?", teamGame(tid, tg.getInt("id")).getString("r"), "no board entered yet")
        val board = boards(tid).first()
        TestAPI.put("/api/tour/$tid/res/1", Json.parse("""{"id":${board.getInt("id")},"result":"w"}"""))
        assertTrue(teamGame(tid, tg.getInt("id")).getString("r") != "=",
            "one board in, one to go: the match is not a draw yet")
    }

    // A table move keeps the same two teams: results must survive, boards must follow to the new table.
    @Test
    fun `editing a team game's table keeps its results`() {
        val (tid, tg) = sweptTeamMatch()
        val (w, b, id) = Triple(tg.getInt("w"), tg.getInt("b"), tg.getInt("id"))
        TestAPI.put("/api/tour/$tid/pair/1", Json.parse("""{"id":$id,"w":$w,"b":$b,"h":"0","t":"7"}"""))
        assertEquals("w", teamGame(tid, id).getString("r"), "team result must survive a table move")
        assertTrue(boards(tid).all { it.getString("r") != "?" }, "individual results must survive a table move")
        assertTrue(boards(tid).all { it.getInt("t") == 7 }, "boards must follow the team game to its new table")
    }

    // Swapping the team colours (same two teams) cascades to all boards: the winner is unchanged,
    // it just plays the other colour now — and the entered results survive.
    @Test
    fun `swapping a team game's colours flips the result but keeps the winner and results`() {
        val (tid, tg) = sweptTeamMatch()
        val (w, b, id) = Triple(tg.getInt("w"), tg.getInt("b"), tg.getInt("id"))
        TestAPI.put("/api/tour/$tid/pair/1", Json.parse("""{"id":$id,"w":$b,"b":$w,"h":"0"}"""))
        val after = teamGame(tid, id)
        assertEquals(b, after.getInt("w"), "the team game colours must be swapped")
        assertEquals("b", after.getString("r"), "the winning team now plays black, so the match reads as a black win")
        assertTrue(boards(tid).all { it.getString("r") != "?" }, "individual results must survive a colour swap")
    }

    // Per-board override from the result screen: swapping one board's colours flips that board's
    // colours/result (keeping its winner) and must NOT change the match result.
    @Test
    fun `swapping one board's colours leaves the match result unchanged`() {
        val (tid, tg) = sweptTeamMatch()
        val board = boards(tid).first()
        val bw = board.getInt("w"); val bb = board.getInt("b"); val bres = board.getString("r")
        TestAPI.put("/api/tour/$tid/res/1", Json.parse("""{"id":${board.getInt("id")},"swap":true}"""))
        val after = boards(tid).first { it.getInt("id") == board.getInt("id") }
        assertEquals(bb, after.getInt("w"), "the board colours must be swapped")
        assertEquals(bw, after.getInt("b"))
        assertEquals(if (bres == "w") "b" else if (bres == "b") "w" else bres, after.getString("r"),
            "the board result must flip so its winner is unchanged")
        assertEquals("w", teamGame(tid, tg.getInt("id")).getString("r"),
            "a per-board colour override must not change the match result")
    }

    // Nations Cup, EGC 2026: the game id counter used to be restored from *team* games only on a
    // cold load (boards ignored), so a container restart before pairing round 2 reissued round-1
    // board ids. Entering a result on such a board then resolved to round 1's match and 500ed
    // ("Team game not found"). The result lookup is now round-scoped, and the FileStore restore
    // scans board ids too.
    @Test
    fun `a result on a board with a recycled id must reach its own round's match`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", Json.MutableObject(aTeamTournament).set("type", "TEAM3"))
            .asObject().getInt("id") ?: fail("no tournament id")
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        fun addTeam(name: String, players: List<Int>) = TestAPI.post("/api/tour/$tid/team",
            Json.parse("""{ "name":"$name", "players":$players, "final":true }""")?.asObject() ?: fail("no null"))
            .asObject().getInt("id") ?: fail("no team id")
        addTeam("Alphas", listOf(addPlayer("Aaa", 1900), addPlayer("Bbb", 1800), addPlayer("Ccc", 1700)))
        addTeam("Gammas", listOf(addPlayer("Ddd", 1600), addPlayer("Eee", 1500), addPlayer("Fff", 1400)))
        TestAPI.post("/api/tour/$tid/pair/1", Json.parse("""["all"]"""))
        val round1 = TestAPI.get("/api/tour/$tid/pair/1").asObject()
        val round1GameId = round1.getArray("games")!!.getJson(0)!!.asObject().getInt("id")!!
        val round1BoardIds = round1.getArray("individualGames")!!.map { (it as Json.Object).getInt("id")!! }.toSet()
        round1BoardIds.forEach { TestAPI.put("/api/tour/$tid/res/1", Json.parse("""{"id":$it,"result":"w"}""")) }
        fun matchResult(round: Int, id: Int) = TestAPI.get("/api/tour/$tid/pair/$round").asObject()
            .getArray("games")!!.map { it as Json.Object }.first { it.getInt("id") == id }.getString("r")
        val round1Result = matchResult(1, round1GameId)
        // the pre-fix restart restore: counter rebuilt from team game ids only, below the board ids
        _nextGameId.set(round1GameId + 1)
        TestAPI.post("/api/tour/$tid/pair/2", Json.parse("""["all"]"""))
        val round2 = TestAPI.get("/api/tour/$tid/pair/2").asObject()
        val round2GameId = round2.getArray("games")!!.getJson(0)!!.asObject().getInt("id")!!
        val collider = round2.getArray("individualGames")!!.map { (it as Json.Object).getInt("id")!! }
            .firstOrNull { round1BoardIds.contains(it) } ?: fail("premise broken: no board id was recycled")
        val resp = TestAPI.put("/api/tour/$tid/res/2", Json.parse("""{"id":$collider,"result":"w"}""")).asObject()
        assertTrue(resp.getBoolean("success") == true, "the result must be accepted")
        assertTrue(matchResult(2, round2GameId) != "?", "the board result must propagate to round 2's match")
        assertEquals(round1Result, matchResult(1, round1GameId), "round 1's match must be untouched")
    }

    // Nations Cup, EGC 2026: putting SCOREX first in the placement criteria of a *team* MacMahon
    // white-paged the whole tournament page — the standings view inserts an MMS column whenever
    // SCOREX comes first, but standings rows only carried an MMS value for INDIVIDUAL tournaments.
    @Test
    fun `team MacMahon standings carry MMS`() {
        MemoryStore.reset()
        val tid = TestAPI.post("/api/tour", aTeamTournament).asObject().getInt("id") ?: fail("no tournament id")
        TestAPI.put("/api/tour/$tid", Json.Object(
            "pairing" to Json.Object("placement" to Json.Array("SCOREX", "DC", "SOSM", "SOSOSM"))))
        fun addPlayer(name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
            Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
                "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
        val teams = listOf("Ducks" to listOf(addPlayer("Aaa", 1900), addPlayer("Bbb", 1700)),
                           "Drakes" to listOf(addPlayer("Ccc", 1850), addPlayer("Ddd", 1750)))
        teams.forEach { (name, players) ->
            TestAPI.post("/api/tour/$tid/team",
                Json.parse("""{ "name":"$name", "players":${players}, "final":true }""")?.asObject() ?: fail("no null here"))
        }
        TestAPI.post("/api/tour/$tid/pair/1", Json.Array("all"))
        val standings = TestAPI.get("/api/tour/$tid/standings/1").asArray()
        assertEquals(2, standings.size, "one standings row per team")
        standings.forEach { row ->
            assertTrue((row as Json.Object).containsKey("MMS"), "team standings rows must carry MMS: $row")
        }
    }

    private fun team3(): Int = TestAPI.post("/api/tour", Json.MutableObject(aTeamTournament).set("type", "TEAM3"))
        .asObject().getInt("id") ?: fail("no tournament id")
    private fun addPlayer(tid: Int, name: String, rating: Int) = TestAPI.post("/api/tour/$tid/part",
        Json.Object("name" to name, "firstname" to "X", "rating" to rating, "rank" to -1,
            "country" to "FR", "club" to "13Ma", "final" to true)).asObject().getInt("id") ?: fail("no player id")
    private fun addTeam(tid: Int, name: String, players: List<Int>) = TestAPI.post("/api/tour/$tid/team",
        Json.parse("""{ "name":"$name", "players":$players }""")?.asObject() ?: fail("no null here"))
        .asObject().getInt("id") ?: fail("no team id")

    // A team short of a player could not be paired at all. With a lower minimum it is, and the
    // board it cannot fill is forfeited: a bye for the player facing nobody.
    @Test
    fun `a short team forfeits the boards it cannot fill`() {
        MemoryStore.reset()
        val tid = team3()
        val full = listOf(addPlayer(tid, "Aaa", 1900), addPlayer(tid, "Bbb", 1800), addPlayer(tid, "Ccc", 1700))
        val fulls = addTeam(tid, "Fulls", full)
        val short = listOf(addPlayer(tid, "Ddd", 1600), addPlayer(tid, "Eee", 1500))
        val shorts = addTeam(tid, "Shorts", short)
        fun round() = TestAPI.get("/api/tour/$tid/pair/1").asObject()

        assertEquals("[$shorts]", round().getArray("unpairables").toString(), "premise: two players are not a team of three")
        assertEquals(2, round().getObject("available")!!.getInt("$shorts"), "and the reason is told")
        assertTrue(TestAPI.post("/api/tour/$tid/pair/1", Json.Array(fulls, shorts)).toString().contains("does not play"))

        TestAPI.put("/api/tour/$tid", Json.Object("minPlayers" to 2))
        assertEquals(0, round().getArray("unpairables")!!.size)
        TestAPI.post("/api/tour/$tid/pair/1", Json.Array("all"))
        val boards = boards(tid)
        assertEquals(3, boards.size)
        val forfeit = boards[2]
        assertEquals("${full[2]} 0 w", "${forfeit.getInt("w")} ${forfeit.getInt("b")} ${forfeit.getString("r")}",
            "the third board is a bye for the weakest player of the full team")

        // one board each: the forfeit gives the match to the full team
        fun win(board: Json.Object, winner: List<Int>) = TestAPI.put("/api/tour/$tid/res/1",
            Json.Object("id" to board.getInt("id"), "result" to if (board.getInt("w") in winner) "w" else "b"))
        win(boards[0], short)
        win(boards[1], full)
        val match = round().getArray("games")!!.getObject(0)!!
        assertEquals(fulls, if (match.getString("r") == "w") match.getInt("w") else match.getInt("b"))
        TestAPI.put("/api/tour/$tid", Json.Object("pairing" to Json.Object("placement" to Json.Array("MMS", "BDW"))))
        val standings = TestAPI.get("/api/tour/$tid/standings/1").asArray().map { it as Json.Object }
        assertEquals(mapOf<Int?, Double?>(fulls to 2.0, shorts to 1.0), standings.associate { it.getInt("id") to it.getDouble("BDW") },
            "a forfeited board is a board win")

        // nobody plays that board: no result to enter, to swap or to clear
        assertTrue(TestAPI.put("/api/tour/$tid/res/1", Json.Object("id" to forfeit.getInt("id"), "result" to "b"))
            .asObject().getBoolean("success") == false)
        TestAPI.delete("/api/tour/$tid/res/1", Json.Object())
        assertEquals(listOf("?", "?", "w"), boards(tid).map { it.getString("r") })
        // and it does not count as a result entered: the match can still be edited
        val swapped = Json.parse("""{"id":${match.getInt("id")},"w":${match.getInt("b")},"b":${match.getInt("w")},"h":"0"}""")
        assertTrue(TestAPI.put("/api/tour/$tid/pair/1", swapped).asObject().getBoolean("success") == true)
        assertEquals("${full[2]} 0 w", boards(tid)[2].let { "${it.getInt("w")} ${it.getInt("b")} ${it.getString("r")}" },
            "a colour swap leaves the forfeit alone")

        // OpenGotha: the forfeit travels as a bye
        fun picture(id: Int) = TestAPI.get("/api/tour/$id/pair/1").asObject().getArray("individualGames")!!
            .map { it as Json.Object }.map { board ->
                listOf(board.getInt("w"), board.getInt("b")).map { p ->
                    if (p == 0) "bye" else TestAPI.get("/api/tour/$id/part/$p").asObject().getString("name")
                } + board.getString("r")
            }
        val copy = TestAPI.post("/api/tour", TestAPI.getXml("/api/tour/$tid")).asObject().getInt("id")!!
        assertEquals(picture(tid), picture(copy))
    }

    @Test
    fun `players of a paired team cannot leave it`() {
        MemoryStore.reset()
        val tid = team3()
        val full = listOf(addPlayer(tid, "Aaa", 1900), addPlayer(tid, "Bbb", 1800), addPlayer(tid, "Ccc", 1700))
        val fulls = addTeam(tid, "Fulls", full)
        addTeam(tid, "Shorts", listOf(addPlayer(tid, "Ddd", 1600), addPlayer(tid, "Eee", 1500)))
        TestAPI.put("/api/tour/$tid", Json.Object("minPlayers" to 2))
        TestAPI.post("/api/tour/$tid/pair/1", Json.Array("all"))
        // two players would still make a team, but the third has a board
        assertTrue(TestAPI.put("/api/tour/$tid/team/$fulls", Json.Object("players" to Json.Array(full[0], full[1])))
            .asObject().getBoolean("success") == false)
    }

    // The French club championship seeds on the third board, not on the average.
    @Test
    fun `team level is the average or a given board`() {
        MemoryStore.reset()
        val tid = team3()
        val trio = addTeam(tid, "Trio", listOf(addPlayer(tid, "Ccc", 1500), addPlayer(tid, "Aaa", 1900), addPlayer(tid, "Bbb", 1800)))
        val duo = addTeam(tid, "Duo", listOf(addPlayer(tid, "Ddd", 1600), addPlayer(tid, "Eee", 1400)))
        fun rating(team: Int) = TestAPI.get("/api/tour/$tid/team/$team").asObject().getInt("rating")
        assertEquals(1733, rating(trio), "the average, by default")
        TestAPI.put("/api/tour/$tid", Json.Object("levelBoard" to 2))
        assertEquals(1800, rating(trio))
        TestAPI.put("/api/tour/$tid", Json.Object("levelBoard" to 3, "minPlayers" to 2))
        assertEquals(1500, rating(trio))
        assertEquals(1400, rating(duo), "short of a third board, the last one")

        // an unrelated settings change must not reset them
        TestAPI.put("/api/tour/$tid", Json.Object("rounds" to 3))
        val tour = TestAPI.get("/api/tour/$tid").asObject()
        assertEquals(listOf<Int?>(3, 2), listOf(tour.getInt("levelBoard"), tour.getInt("minPlayers")))
        assertEquals(1500, rating(trio))
        // nor must a reload
        val reloaded = Tournament.fromJson(MemoryStore.getTournament(tid)!!.toFullJson())
        assertEquals(listOf(3, 2), listOf((reloaded as org.jeudego.pairgoth.model.TeamTournament).levelBoard, reloaded.minPlayers))

        listOf(Json.Object("minPlayers" to 0), Json.Object("minPlayers" to 4), Json.Object("levelBoard" to 4)).forEach {
            assertTrue(TestAPI.put("/api/tour/$tid", it).asObject().getBoolean("success") == false, "$it must be refused")
        }
        val rengo = TestAPI.post("/api/tour", aRengoTournament).asObject().getInt("id") ?: fail("no tournament id")
        assertTrue(TestAPI.put("/api/tour/$rengo", Json.Object("minPlayers" to 1)).asObject().getBoolean("success") == false,
            "a rengo team plays one game together: nobody can be missing")
    }

    // The individual standings of a team tournament name each player's team, and break ties on the
    // player's rating (the tie-break used to read the teams' map, so every player's rating was 0).
    @Test
    fun `individual standings carry the team and order tied players by rating`() {
        MemoryStore.reset()
        val tid = team3()
        val alphas = listOf(addPlayer(tid, "Ccc", 1700), addPlayer(tid, "Aaa", 1900), addPlayer(tid, "Bbb", 1800))
        addTeam(tid, "Alphas", alphas)
        addTeam(tid, "Gammas", listOf(addPlayer(tid, "Fff", 1400), addPlayer(tid, "Ddd", 1600), addPlayer(tid, "Eee", 1500)))
        TestAPI.post("/api/tour/$tid/pair/1", Json.Array("all"))
        val rows = TestAPI.get("/api/tour/$tid/standings/1?individual_standings=true").asArray().map { it as Json.Object }
        assertEquals("Alphas", rows.first { it.getString("name") == "Aaa" }.getString("team"))
        assertEquals(listOf("Aaa", "Bbb", "Ccc", "Ddd", "Eee", "Fff"), rows.map { it.getString("name") },
            "no result yet: everybody is tied, rating decides")
    }

    // A match's live url links its result in the team standings, and the first board's in the
    // individual standings; an edit after the results is allowed, a non-http(s) url refused.
    @Test
    fun `a team match url links the team and first board results`() {
        val (tid, tg) = sweptTeamMatch()
        val url = "https://online-go.com/demo/1827911"
        fun edit(url: String) = TestAPI.put("/api/tour/$tid/pair/1", Json.Object(
            "id" to tg.getInt("id"), "t" to tg.getInt("t"), "w" to tg.getInt("w"), "b" to tg.getInt("b"),
            "h" to tg.getInt("h"), "url" to url)).asObject()
        assertEquals(false, edit("javascript:alert(1)").getBoolean("success"), "only http(s) links")
        assertEquals(true, edit(url).getBoolean("success"))

        val teams = TestAPI.get("/api/tour/$tid/standings/1").asArray().map { it as Json.Object }
        teams.forEach { assertEquals(url, it.getArray("urls")?.get(0), "both teams link the match") }
        val firstBoard = boards(tid).first()
        val linked = TestAPI.get("/api/tour/$tid/standings/1?individual_standings=true").asArray()
            .map { it as Json.Object }.filter { it.getArray("urls")?.get(0) == url }.map { it.getInt("id") }.toSet()
        assertEquals(setOf(firstBoard.getInt("w"), firstBoard.getInt("b")), linked, "only the first board links")

        assertEquals(true, edit("").getBoolean("success"))
        assertTrue(TestAPI.get("/api/tour/$tid/standings/1").asArray().none { (it as Json.Object).containsKey("urls") },
            "an empty url clears it")
    }
}
