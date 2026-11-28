package org.jeudego.pairgoth.model

import com.republicate.kson.Json
import com.republicate.kson.toJsonArray
import com.republicate.kson.toJsonObject
// CB TODO - review
//import kotlinx.datetime.LocalDate
import java.time.LocalDate
import org.jeudego.pairgoth.api.ApiHandler.Companion.badRequest
import org.jeudego.pairgoth.pairing.HistoryHelper
import org.jeudego.pairgoth.pairing.solver.MatchingEnumeration
import org.jeudego.pairgoth.pairing.solver.PairingListener
import org.jeudego.pairgoth.store.nextGameId
import org.jeudego.pairgoth.store.nextPlayerId
import org.jeudego.pairgoth.store.nextTournamentId
import org.jeudego.pairgoth.util.MutableBiMultiMap
import org.jeudego.pairgoth.util.mutableBiMultiMapOf
import kotlin.math.max
import java.util.*
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt

sealed class Tournament <P: Pairable>(
    val id: ID,
    val type: Type,
    val name: String,
    val shortName: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val director: String,
    val country: String,
    val location: String,
    val online: Boolean,
    val timeSystem: TimeSystem,
    val rounds: Int,
    val pairing: Pairing,
    val rules: Rules = Rules.FRENCH,
    val gobanSize: Int = 19,
    val komi: Double = 7.5,
    val tablesExclusion: MutableList<String> = mutableListOf()
) {
    companion object {
        val RATING_LISTS = setOf("egf", "ffg")
        // the rating list a tournament refers to by default: the national one in France
        fun defaultRatings(country: String) = if (country.equals("fr", ignoreCase = true)) "ffg" else "egf"
    }
    enum class Type(val playersNumber: Int, val individual: Boolean = true) {
        INDIVIDUAL(1),
        PAIRGO(2, false),
        RENGO2(2, false),
        RENGO3(3, false),
        TEAM2(2),
        TEAM3(3),
        TEAM4(4),
        TEAM5(5);
    }

    // players per id
    abstract val players: MutableMap<ID, Player>

    // pairables per id
    protected val _pairables = mutableMapOf<ID, P>()
    val pairables: Map<ID, Pairable> get() = _pairables


    // label of the last user action
    var lastAction: String? = null

    var lastSync: Long? = null
    var lastPairing: Long? = null

    // highest round whose pairing was made public (printed, published, or a result entered)
    var playing: Int = 0

    // reference rating list ("egf" or "ffg"): read first by a ratings refresh, and the scale ratings are shown on
    var ratings: String = defaultRatings(country)

    // the website this tournament publishes to, when not the instance's (webhook.url); secret-bearing,
    // so kept out of toJson(), which feeds the instance-wide event stream
    var webhook: Webhook? = null
    data class Webhook(val url: String, val secret: String)

    // pairing
    open fun pair(round: Int, pairables: List<Pairable>, legacyMode: Boolean = false, listener: PairingListener? = null): List<Game> {
        // Minimal check on round number.
        // CB TODO - the complete check should verify, for each player, that he was either non pairable or implied in the previous round
        if (round > games.size + 1) badRequest("previous round not paired")
        if (round > rounds) badRequest("too many rounds")
        val evenPairables =
            if (pairables.size % 2 == 0) pairables
            else pairables.toMutableList().also { it.add(ByePlayer) }
        return pairing.pair(this, round, evenPairables, legacyMode, listener).also { newGames ->
            if (games.size < round) games.add(mutableMapOf())
            games[round - 1].putAll( newGames.associateBy { it.id } )
        }
    }

    open fun unpair(round: Int) {
        games(round).clear()
        repairEnumerations.remove(round)
    }

    open fun unpair(round: Int, id: ID) {
        games(round).remove(id)
    }

    // Transient perfect pairings enumerations per round
    val repairEnumerations = mutableMapOf<Int, MatchingEnumeration>()

    /** Whether the perfect pairings are navigable. */
    fun canRepair(round: Int): Boolean {
        if (this is TeamTournament) return false
        val enumeration = repairEnumerations[round] ?: return false
        val batchGames = games(round).values.filter { it.white in enumeration.batch || it.black in enumeration.batch }
        // a bye game carries a structural result, not a played one — it never blocks navigation
        return batchGames.isNotEmpty() && batchGames.none {
            it.white != ByePlayer.id && it.black != ByePlayer.id && it.result != Game.Result.UNKNOWN
        }
    }

    /** Index of the currently active optimal pairing (0 = the committed one). */
    fun pairingActiveIndex(round: Int) = repairEnumerations[round]?.activeIndex ?: 0

    /** Total optimal pairings for the round's last batch, or -1 if not yet known. */
    fun pairingTotal(round: Int) = if (canRepair(round)) (repairEnumerations[round]!!.total ?: -1) else -1

    /**
     * Tries to find another optimal pairing, returns null if none was found.
     */
    fun navigatePairing(round: Int, forward: Boolean): Pair<List<ID>, List<Game>>? {
        if (!canRepair(round)) return null
        val enumeration = repairEnumerations[round]!!
        val roundGames = games(round)
        val batchGames = roundGames.values.filter { it.white in enumeration.batch || it.black in enumeration.batch }
        val freedTables = batchGames.map { it.table }.filter { it != 0 }
        val newGames = (if (forward) enumeration.forward(freedTables) else enumeration.backward(freedTables)) ?: return null
        val removed = batchGames.map { it.id }
        removed.forEach { roundGames.remove(it) }
        newGames.forEach { roundGames[it.id] = it }
        return removed to newGames
    }

    // games per id for each round
    protected val games = mutableListOf<MutableMap<ID, Game>>()

    fun games(round: Int) = games.getOrNull(round - 1) ?:
        if (round > games.size + 1) throw Error("invalid round")
        else mutableMapOf<ID, Game>().also { games.add(it) }

    open fun individualGames(round: Int): Map<ID, Game> = games(round)

    open fun postPair(round: Int, games: List<Game>) {}

    fun lastRound() = max(1, games.size)

    /**
     * Recompute DUDD for a specific game
     */
    fun recomputeDUDD(round: Int, gameID: ID) {
        // Instantiate solver with game history
        val solver = pairing.solver(this, round, emptyList())

        // Recomputes DUDD and hd
        val game = games(round)[gameID]!!
        val white = pairables[game.white]!!
        val black = pairables[game.black]!!
        game.drawnUpDown = solver.dudd(black, white)
        game.handicap = solver.hd(white = white, black = black)
    }


    /**
     * Recompute DUDD for the specified round
     */
    fun recomputeDUDD(round: Int) {
        if (pairables.isEmpty() || games(1).isEmpty()) return;
        // Instantiate solver with game history
        val solver = pairing.solver(this, round, emptyList())
        for (game in games(round).values) {
            if (game.black != 0 && game.white != 0) {
                val white = pairables[game.white]!!
                val black = pairables[game.black]!!
                game.drawnUpDown = solver.dudd(black, white)
            }
        }
    }

    /**
     * Recompute DUDD for all rounds
      */
    fun recomputeDUDD() {
        for (round in 1..rounds) {
            recomputeDUDD(round)
        }
    }

    fun usedTables(round: Int): BitSet {
        // Read existing assignments only: a not-yet-paired round has no used tables (empty).
        // Must NOT go through games(round), which throws "invalid round" / creates a phantom round
        // — this is reached for future rounds via the standings/history path (historyHelper).
        val assigned = (games.getOrNull(round - 1)?.values ?: emptyList()).map { it.table }.fold(BitSet()) { acc, table ->
            acc.set(table)
            acc
        }
        val excluded = excludedTables(round)
        for (table in excluded) {
            assigned.set(table)
        }
        return assigned
    }

    private fun defaultGameOrderBy(game: Game): Int {
        val whiteRank = pairables[game.white]?.rating ?: Int.MIN_VALUE
        val blackRank = pairables[game.black]?.rating ?: Int.MIN_VALUE
        return -(whiteRank + blackRank)
    }

    fun renumberTables(round: Int, pivot: Game? = null, orderBY: (Game) -> Int = ::defaultGameOrderBy): Boolean {
        var changed = false
        var nextTable = 1
        val excluded = excludedTables(round)
        val forcedTablesGames = games(round).values.filter { game -> game.forcedTable && (pivot == null || game != pivot && game.table != pivot.table) }
        val forcedTables = forcedTablesGames.map { game -> game.table }.toSet()
        val excludedAndForced = excluded union forcedTables
        games(round).values
            .filter { game -> pivot?.let { pivot.id != game.id } ?: true }
            .filter { game -> !forcedTablesGames.contains(game) }
            .sortedBy(orderBY)
            .forEach { game ->
            while (excludedAndForced.contains(nextTable)) ++nextTable
            if (pivot != null && nextTable == pivot.table) {
                ++nextTable
                while (excludedAndForced.contains(nextTable)) ++nextTable
            }
            if (game.table != 0) {
                changed = changed || game.table != nextTable
                game.table = nextTable++
            }
        }
        return changed
    }

    open fun pairedPlayers() = games.flatMap { it.values }.flatMap { listOf(it.black, it.white) }.toSet()

    open fun pairedPlayers(round: Int) = games(round).values.flatMap { listOf(it.black, it.white) }.filter { it != 0 }.toSet()

    // Find an existing player matching any of the supplied external ids. EXT (the consumer-side
    // registration id) takes precedence over rating-body ids: it is the stable identifier, while
    // a PIN/licence can be entered wrong on the source side and corrected later.
    fun findPlayerByExternalIds(ids: Map<DatabaseId, String>): Player? {
        val ordered = listOf(DatabaseId.EXT) + DatabaseId.values().filter { it != DatabaseId.EXT }
        for (dbId in ordered) {
            val pid = ids[dbId]?.takeIf { it.isNotBlank() } ?: continue
            players.values.firstOrNull { it.externalIds[dbId] == pid }?.let { return it }
        }
        return null
    }

    fun stats() = (0..rounds - 1).map { index ->
        Json.Object(
            "participants" to pairables.values.count { it.final && !it.skip.contains(index + 1) },
            "paired" to (games.getOrNull(index)?.values?.flatMap { listOf(it.black, it.white) }?.count { it != 0 } ?: 0),
            "games" to (games.getOrNull(index)?.values?.count() ?: 0),
            "ready" to (games.getOrNull(index)?.values?.count { it.result != Game.Result.UNKNOWN } ?: 0)
        )
    }.toJsonArray()

    fun excludedTables(round: Int): Set<Int> {
        if (round > tablesExclusion.size) return emptySet()
        val excluded = mutableSetOf<Int>()
        val parser = Regex("(\\d+)(?:-(\\d+))?")
        parser.findAll(tablesExclusion[round - 1]).forEach { match ->
            val left = match.groupValues[1].toInt()
            val right = match.groupValues[2].let { if (it.isEmpty()) left else it.toInt() }
            var t = left
            do {
                excluded.add(t)
                ++t
            } while (t <= right)
        }
        return excluded
    }

    fun roundScore(score: Double): Double {
        val epsilon = 0.00001
        // Note: this works for now because we only have .0 and .5 fractional parts
        return if (pairing.pairingParams.main.roundDownScore) floor(score + epsilon)
        else round(2 * score) / 2
    }

    fun historyHelper(round: Int): HistoryHelper {
        return pairing.solver(this, round, emptyList()).history
    }
}

// standard tournament of individuals
class StandardTournament(
    id: ID,
    type: Type,
    name: String,
    shortName: String,
    startDate: LocalDate,
    endDate: LocalDate,
    director: String,
    country: String,
    location: String,
    online: Boolean,
    timeSystem: TimeSystem,
    rounds: Int,
    pairing: Pairing,
    rules: Rules = Rules.FRENCH,
    gobanSize: Int = 19,
    komi: Double = 7.5,
    tablesExclusion: MutableList<String> = mutableListOf()
): Tournament<Player>(id, type, name, shortName, startDate, endDate, director, country, location, online, timeSystem, rounds, pairing, rules, gobanSize, komi, tablesExclusion) {
    override val players get() = _pairables
}

// team tournament
class TeamTournament(
    id: ID,
    type: Type,
    name: String,
    shortName: String,
    startDate: LocalDate,
    endDate: LocalDate,
    director: String,
    country: String,
    location: String,
    online: Boolean,
    timeSystem: TimeSystem,
    rounds: Int,
    pairing: Pairing,
    rules: Rules = Rules.FRENCH,
    gobanSize: Int = 19,
    komi: Double = 7.5,
    tablesExclusion: MutableList<String> = mutableListOf(),
    val individualGames: MutableBiMultiMap<ID, Game> = mutableBiMultiMapOf<ID, Game>()
): Tournament<TeamTournament.Team>(id, type, name, shortName, startDate, endDate, director, country, location, online, timeSystem, rounds, pairing, rules, gobanSize, komi, tablesExclusion) {
    companion object {
        private val epsilon = 0.0001
    }
    override val players = mutableMapOf<ID, Player>()
    val teams: MutableMap<ID, Team> = _pairables

    // a team is paired with minPlayers..size players; the boards it cannot fill are forfeited
    var minPlayers: Int = type.playersNumber
    // a team's level: 0 the average of its members, n the level of its n-th strongest member
    var levelBoard: Int = 0

    override fun individualGames(round: Int): Map<ID, Game> {
        val teamGames = games(round)
        return if (type.individual) {
            teamGames.values.flatMap { game ->
                if (game.white == 0 || game.black == 0 ) listOf()
                else individualGames[game.id]?.toList() ?: listOf()
            }.associateBy { it.id }
        } else {
            teamGames
        }
    }

    override fun pair(round: Int, pairables: List<Pairable>, legacyMode: Boolean, listener: PairingListener?) =
        super.pair(round, pairables, legacyMode, listener).also { games ->
            if (type.individual) {
                games.forEach { game ->
                    pairIndividualGames(round, game)
                }
            }
        }

    private fun pairIndividualGames(round: Int, game: Game) {
        if (game.white == 0 || game.black == 0) return // a bye has no boards
        individualGames.computeIfAbsent(game.id) { id ->
            // Here white and black just denote the first board color.
            // The set's order IS the board order (strongest first): BDW1..4 read it, the file stores it.
            val whitePlayers = teams[game.white]!!.activePlayers(round)
            val blackPlayers = teams[game.black]!!.activePlayers(round)
            (0 until max(whitePlayers.size, blackPlayers.size)).mapNotNull { i ->
                val white = whitePlayers.getOrNull(i)
                val black = blackPlayers.getOrNull(i)
                when {
                    // a board one team cannot fill is forfeited: the player facing nobody gets a bye
                    white == null || black == null -> (white ?: black)?.let { Game(nextGameId, game.table, it.id, ByePlayer.id, result = Game.Result.WHITE) }
                    // alternate colors in the following boards
                    (i % 2) == 0 -> Game(nextGameId, game.table, white.id, black.id)
                    else -> Game(nextGameId, game.table, black.id, white.id)
                }
            }.toMutableSet()
        }
    }

    override fun unpair(round: Int) {
        games(round).values.forEach { game ->
            individualGames.remove(game.id)
        }
        super.unpair(round)
    }

    override fun unpair(round: Int, id: ID) {
        individualGames.remove(id)
        super.unpair(round, id)
    }

    fun hasIndividualResults(teamGameID: ID): Boolean {
        // a forfeited board carries a structural result, not a played one
        return individualGames[teamGameID]?.any { game ->
            !game.bipPlayed() && game.result != Game.Result.UNKNOWN
        } == true
    }

    fun applyTeamGameEdition(round: Int, id: ID, previousWhite: ID, previousBlack: ID) {
        if (!type.individual) return
        val teamGame = games(round)[id] ?: error("Game with id $id not found")
        val sameOpponents = setOf(teamGame.white, teamGame.black) == setOf(previousWhite, previousBlack)
        when {
            // a new matchup: the old boards are meaningless, rebuild them
            // (the handler forbids reaching here while results exist)
            !sameOpponents -> {
                individualGames.remove(id)
                pairIndividualGames(round, teamGame)
            }
            // same two teams, colours swapped: cascade the swap to every board, keeping who won
            teamGame.white != previousWhite -> individualGames[id]?.forEach { board ->
                if (!board.bipPlayed()) {
                    val w = board.white; board.white = board.black; board.black = w
                    board.result = when (board.result) {
                        Game.Result.WHITE -> Game.Result.BLACK
                        Game.Result.BLACK -> Game.Result.WHITE
                        else -> board.result
                    }
                }
                board.table = teamGame.table
            }
            // only the table moved: boards follow, results untouched
            else -> individualGames[id]?.forEach { it.table = teamGame.table }
        }
        // keep the team result coherent with the (possibly recoloured or rebuilt) boards
        teamGame.result = teamMatchResult(teamGame, individualGames[id] ?: emptySet())
    }

    fun pairedTeams() = super.pairedPlayers()

    fun pairedTeams(round: Int) = super.pairedPlayers(round)

    override fun pairedPlayers() = super.pairedPlayers().flatMap { pairables[it]!!.asTeam()!!.playerIds }.toSet()

    override fun pairedPlayers(round: Int) = super.pairedPlayers(round).flatMap { pairables[it]!!.asTeam()!!.playerIds }.toSet()

    private fun List<Int>.average(provider: (Player)->Int) = if (isEmpty()) 0 else ((sumOf {id -> provider(players[id]!!)} - epsilon) / size).roundToInt()

    inner class Team(id: ID, name: String, mmsCorrection: Int = 0): Pairable(id, name, 0, 0, true, mmsCorrection) {
        val playerIds = mutableSetOf<ID>()
        override val rating: Int get() = level(Player::rating)
        override val rank: Int get() = level(Player::rank)
        private fun level(provider: (Player) -> Int) =
            if (levelBoard == 0) playerIds.toList().average(provider)
            else teamPlayers.sortedByDescending { it.rating }.let { it.getOrNull(levelBoard - 1) ?: it.lastOrNull() }?.let(provider) ?: 0
        override val final: Boolean get() = teamPlayers.all { it.final }
        val teamPlayers: Set<Player> get() = playerIds.mapNotNull { players[it] }.toSet()
        override val club: String? get() = teamPlayers.map { it.club }.distinct().let { if (it.size == 1) it[0] else null }
        override val country: String? get() = teamPlayers.map { it.country }.distinct().let { if (it.size == 1) it[0] else null }
        override fun toMutableJson() = Json.MutableObject(
            "id" to id,
            "name" to name,
            "players" to playerIds.toList().toJsonArray()
        ).also { json ->
            previousOrder?.let { json["previousOrder"] = it }
        }

        override fun toDetailedJson() = toMutableJson().also { json ->
            json["rating"] = rating
            json["rank"] = rank
            country?.also { json["country"] = it }
            club?.also { json["club"] = it }
            json["names"] = playerIds.mapNotNull { players[it]?.fullName() }.toJsonArray()
            json["ranks"] = playerIds.mapNotNull { players[it]?.rank }.toJsonArray()
            // in board order: the order activePlayers() pairs them in
            json["members"] = teamPlayers.sortedByDescending { it.rating }.map { player ->
                Json.Object("id" to player.id, "name" to player.fullName(), "rank" to player.rank,
                    "pro" to player.pro, "rating" to player.rating)
            }.toJsonArray()
        }
        val teamOfIndividuals: Boolean get() = type.individual

        fun activePlayers(round: Int) = teamPlayers.filter { it.canPlay(round) }.sortedByDescending { it.rating }

        override fun canPlay(round: Int) = activePlayers(round).size in minPlayers..type.playersNumber
    }

    fun getPlayerTeam(playerId: ID) = teams.values.filter { it.playerIds.contains(playerId) }.firstOrNull()

    fun teamFromJson(json: Json.Object, default: TeamTournament.Team? = null): Team {
        val teamPlayersIds = json.getArray("players")?.let { arr ->
            arr.map {
                if (it != null && it is Number) it.toInt().also { id ->
                    if (!players.containsKey(id)) badRequest("invalid player id: ${id}")
                }
                else badRequest("invalid players array")
            }
        } ?: badRequest("missing players")
        return Team(
            id = json.getInt("id") ?: default?.id ?: nextPlayerId,
            name = json.getString("name") ?: default?.name ?: badRequest("missing name"),
            mmsCorrection = json.getInt("mmsCorrection") ?: default?.mmsCorrection ?: 0
        ).also {
                it.playerIds.addAll(teamPlayersIds)
                it.previousOrder = json.getInt("previousOrder") ?: default?.previousOrder
        }
    }

    fun propagateIndividualResult(round: Int, game: Game) {
        // resolve within this round's team games only
        val teamGame = games(round).values.find { tg -> individualGames[tg.id]?.any { it.id == game.id } == true }
            ?: error("No team game found for individual game ${game.id}")
        teamGame.result = teamMatchResult(teamGame, individualGames[teamGame.id] ?: emptySet())
    }

    fun propagateIndividualResults(round: Int) {
        games(round).values.forEach { teamGame ->
            val boards = individualGames[teamGame.id] ?: return@forEach
            teamGame.result = teamMatchResult(teamGame, boards)
        }
    }

    // A board win counts for the WINNER's team, whatever stone colours they held on that board.
    // Board colours alternate between boards, so counting white stones would misreport the match
    // (a 2-0 sweep used to read as a draw).
    private fun teamMatchResult(teamGame: Game, boards: Collection<Game>): Game.Result {
        val score = boards.sumOf { board ->
            val points: Int = when (board.result) {
                Game.Result.WHITE -> if (getPlayerTeam(board.white)?.id == teamGame.white) 1 else -1
                Game.Result.BLACK -> if (getPlayerTeam(board.black)?.id == teamGame.white) 1 else -1
                else -> 0
            }
            points
        }
        return when {
            score > 0 -> Game.Result.WHITE
            score < 0 -> Game.Result.BLACK
            // Equal sums are a draw, but only once every board is in: before that the match is still pending, not tied.
            boards.isNotEmpty() && boards.all { it.result != Game.Result.UNKNOWN } -> Game.Result.JIGO
            else -> Game.Result.UNKNOWN
        }
    }
}

fun Pairable.asPlayer() = this as? Player
fun Pairable.asTeam() = this as? TeamTournament.Team

// Serialization

fun Tournament.Companion.fromJson(json: Json.Object, default: Tournament<*>? = null, canonicalize: Boolean = true): Tournament<*> {
    val type = json.getString("type")?.uppercase()?.let { Tournament.Type.valueOf(it) } ?: default?.type ?:  badRequest("missing type")
    // No clean way to avoid this redundancy
    val tournament =
        if (type.playersNumber == 1)
            StandardTournament(
                id = json.getInt("id") ?: default?.id ?: nextTournamentId,
                type = type,
                name = json.getString("name") ?: default?.name ?: badRequest("missing name"),
                shortName = json.getString("shortName") ?: default?.shortName ?: badRequest("missing shortName"),
                startDate = json.getString("startDate")?.let { LocalDate.parse(it) } ?: default?.startDate ?: badRequest("missing startDate"),
                endDate = json.getString("endDate")?.let { LocalDate.parse(it) } ?: default?.endDate ?: badRequest("missing endDate"),
                director = json.getString("director") ?: default?.director ?: "",
                country = (json.getString("country") ?: default?.country ?: "fr").let { if (it.isEmpty()) "fr" else it },
                location = json.getString("location") ?: default?.location ?: badRequest("missing location"),
                online = json.getBoolean("online") ?: default?.online ?: false,
                komi = json.getDouble("komi") ?: default?.komi ?: 7.5,
                rules = json.getString("rules")?.let { Rules.valueOf(it) } ?: default?.rules ?: if (json.getString("country")?.lowercase(Locale.ROOT) ==  "fr") Rules.FRENCH else Rules.AGA,
                gobanSize = json.getInt("gobanSize") ?: default?.gobanSize ?: 19,
                timeSystem = json.getObject("timeSystem")?.let { TimeSystem.fromJson(it) } ?: default?.timeSystem ?: badRequest("missing timeSystem"),
                rounds = json.getInt("rounds") ?: default?.rounds ?: badRequest("missing rounds"),
                pairing = json.getObject("pairing")?.let { Pairing.fromJson(it, default?.pairing) } ?: default?.pairing ?: badRequest("missing pairing"),
                tablesExclusion = json.getArray("tablesExclusion")?.map { item -> item as String }?.toMutableList() ?: default?.tablesExclusion ?: mutableListOf()
            )
        else
            TeamTournament(
                id = json.getInt("id") ?: default?.id ?: nextTournamentId,
                type = type,
                name = json.getString("name") ?: default?.name ?: badRequest("missing name"),
                shortName = json.getString("shortName") ?: default?.shortName ?: badRequest("missing shortName"),
                startDate = json.getString("startDate")?.let { LocalDate.parse(it) } ?: default?.startDate ?: badRequest("missing startDate"),
                endDate = json.getString("endDate")?.let { LocalDate.parse(it) } ?: default?.endDate ?: badRequest("missing endDate"),
                director = json.getString("director") ?: default?.director ?: "",
                country = (json.getString("country") ?: default?.country ?: "fr").let { if (it.isEmpty()) "fr" else it },
                location = json.getString("location") ?: default?.location ?: badRequest("missing location"),
                online = json.getBoolean("online") ?: default?.online ?: false,
                komi = json.getDouble("komi") ?: default?.komi ?: 7.5,
                rules = json.getString("rules")?.let { Rules.valueOf(it) } ?: default?.rules ?: if (json.getString("country")?.lowercase(Locale.ROOT) ==  "fr") Rules.FRENCH else Rules.AGA,
                gobanSize = json.getInt("gobanSize") ?: default?.gobanSize ?: 19,
                timeSystem = json.getObject("timeSystem")?.let { TimeSystem.fromJson(it) } ?: default?.timeSystem ?: badRequest("missing timeSystem"),
                rounds = json.getInt("rounds") ?: default?.rounds ?: badRequest("missing rounds"),
                pairing = json.getObject("pairing")?.let { Pairing.fromJson(it, default?.pairing, teams = true) } ?: default?.pairing ?: badRequest("missing pairing"),
                tablesExclusion = json.getArray("tablesExclusion")?.map { item -> item as String }?.toMutableList() ?: default?.tablesExclusion ?: mutableListOf(),
                individualGames = json.getObject("individualGames")?.entries?.flatMap {
                    (key, value) -> (value as Json.Array).map { game -> Game.fromJson(game as Json.Object) }.map { key.toID() to it }
                }?.let {
                    mutableBiMultiMapOf<ID, Game>(*it.toTypedArray())
                } ?: (default as? TeamTournament)?.individualGames ?:  mutableBiMultiMapOf<ID, Game>()
            )
    json.getArray("players")?.forEach { obj ->
        val pairable = obj as Json.Object
        tournament.players[pairable.getID("id")!!] = Player.fromJson(pairable, canonicalize = canonicalize)
    }
    if (tournament is TeamTournament) {
        json.getArray("teams")?.forEach { obj ->
            val team = obj as Json.Object
            tournament.teams[team.getID("id")!!] = tournament.teamFromJson(team)
        }
    }
    json.getArray("games")?.forEachIndexed { i, arr ->
        val round = i + 1
        val tournamentGames = tournament.games(round)
        val games = arr as Json.Array
        games.forEach { obj ->
            val game = obj as Json.Object
            tournamentGames[game.getID("id")!!] = Game.fromJson(game)
        }
    }
    tournament.lastAction = json.getString("lastAction") ?: default?.lastAction
    tournament.lastSync = json.getLong("lastSync") ?: default?.lastSync
    tournament.lastPairing = json.getLong("lastPairing") ?: default?.lastPairing
    tournament.playing = json.getInt("playing") ?: default?.playing ?: 0
    tournament.ratings = json.getString("ratings")?.lowercase()?.also {
        if (it !in Tournament.RATING_LISTS) badRequest("invalid ratings: $it")
    } ?: default?.ratings ?: Tournament.defaultRatings(tournament.country)
    // present = replace (a blank url clears it), absent = keep
    tournament.webhook =
        if (json.containsKey("webhook")) json.getObject("webhook")?.let { webhook ->
            webhook.getString("url")?.trim()?.ifEmpty { null }?.let { url ->
                if (!url.startsWith("https://", ignoreCase = true)) badRequest("the website url must start with https://")
                val secret = webhook.getString("secret")?.trim()?.ifEmpty { null } ?: badRequest("the website secret is missing")
                Tournament.Webhook(url.removeSuffix("/"), secret)
            }
        }
        else default?.webhook
    if (tournament is TeamTournament) {
        val size = type.playersNumber
        tournament.minPlayers = json.getInt("minPlayers") ?: (default as? TeamTournament)?.minPlayers ?: size
        tournament.levelBoard = json.getInt("levelBoard") ?: (default as? TeamTournament)?.levelBoard ?: 0
        // pairs and rengo teams play a single game together: nobody can be missing
        if (tournament.minPlayers !in (if (type.individual) 1 else size)..size) badRequest("invalid minPlayers")
        if (tournament.levelBoard !in 0..size) badRequest("invalid levelBoard")
    }
    return tournament
}

fun Tournament<*>.toJson() = Json.MutableObject(
    "id" to id,
    "type" to type.name,
    "name" to name,
    "shortName" to shortName,
    "startDate" to startDate.toString(),
    "endDate" to endDate.toString(),
    "director" to director,
    "country" to country,
    "location" to location,
    "online" to online,
    "komi" to komi,
    "rules" to rules.name,
    "gobanSize" to gobanSize,
    "timeSystem" to timeSystem.toJson(),
    "rounds" to rounds,
    "pairing" to pairing.toJson(),
    "ratings" to ratings
).also { tour ->
    if (tablesExclusion.isNotEmpty()) {
        tour["tablesExclusion"] = tablesExclusion.toJsonArray()
    }
    if (this is TeamTournament) {
        tour["minPlayers"] = minPlayers
        tour["levelBoard"] = levelBoard
    }
}

fun Tournament<*>.toFullJson(): Json.Object {
    val json = toJson()
    json["players"] = Json.Array(players.values.map { it.toJson() })
    if (this is TeamTournament) {
        json["teams"] = Json.Array(teams.values.map { it.toJson() })
    }
    json["games"] = Json.Array((1..lastRound()).mapTo(Json.MutableArray()) { round -> games(round).values.mapTo(Json.MutableArray()) { it.toJson() } });
    if (this is TeamTournament && type.individual) {
        json["individualGames"] = individualGames.mapValues { it ->
            it.value.map { game -> game.toJson() }.toJsonArray()
        }.toJsonObject()
    }
    if (tablesExclusion.isNotEmpty()) {
        json["tablesExclusion"] = tablesExclusion.toJsonArray()
    }
    if (lastAction != null) {
        json["lastAction"] = lastAction
    }
    if (lastSync != null) {
        json["lastSync"] = lastSync
    }
    if (lastPairing != null) {
        json["lastPairing"] = lastPairing
    }
    if (playing > 0) {
        json["playing"] = playing
    }
    webhook?.let { json["webhook"] = it.toJson() }
    return json
}

fun Tournament.Webhook.toJson() = Json.Object("url" to url, "secret" to secret)
