package org.jeudego.pairgoth.api

import com.republicate.kson.Json
import org.jeudego.pairgoth.model.Criterion
import org.jeudego.pairgoth.model.Game
import org.jeudego.pairgoth.model.ID
import org.jeudego.pairgoth.model.PairingType
import org.jeudego.pairgoth.model.Player
import org.jeudego.pairgoth.model.TeamTournament
import org.jeudego.pairgoth.model.Tournament
import org.jeudego.pairgoth.model.getID
import org.jeudego.pairgoth.model.lotteryValue
import org.jeudego.pairgoth.model.previousOrderValue
import org.jeudego.pairgoth.model.historyBefore
import org.jeudego.pairgoth.pairing.DirectConfrontation
import org.jeudego.pairgoth.pairing.HistoryHelper

fun Tournament<*>.getSortedPairables(round: Int, includePreliminary: Boolean = false): List<Json.Object> {

    val history = historyHelper(round + 1)

    val neededCriteria = ArrayList(pairing.placementParams.criteria)
    if (!neededCriteria.contains(Criterion.NBW)) neededCriteria.add(Criterion.NBW)
    if (!neededCriteria.contains(Criterion.RATING)) neededCriteria.add(Criterion.RATING)
    if (pairing.type == PairingType.MAC_MAHON && !neededCriteria.contains(Criterion.MMS)) neededCriteria.add(Criterion.MMS)
    val criteria = neededCriteria.map { crit ->
        crit.name to when (crit) {
            Criterion.NONE -> StandingsHandler.nullMap
            Criterion.CATEGORY -> StandingsHandler.nullMap
            Criterion.RANK -> pairables.mapValues { it.value.rank }
            Criterion.RATING -> pairables.mapValues { it.value.rating }
            Criterion.NBW -> history.nbwScores
            Criterion.MMS -> history.mms
            Criterion.SCOREX -> history.scoresX
            Criterion.BDW -> (this as? TeamTournament)?.boardWins(round) ?: StandingsHandler.nullMap
            Criterion.BDW4 -> (this as? TeamTournament)?.boardWins(round, 4) ?: StandingsHandler.nullMap
            Criterion.BDW3 -> (this as? TeamTournament)?.boardWins(round, 3) ?: StandingsHandler.nullMap
            Criterion.BDW2 -> (this as? TeamTournament)?.boardWins(round, 2) ?: StandingsHandler.nullMap
            Criterion.BDW1 -> (this as? TeamTournament)?.boardWins(round, 1) ?: StandingsHandler.nullMap
            Criterion.STS -> StandingsHandler.nullMap
            Criterion.CPS -> StandingsHandler.nullMap

            Criterion.SOSW -> history.winsSos
            Criterion.SOSWM1 -> history.winsSosm1
            Criterion.SOSWM2 -> history.winsSosm2
            Criterion.SODOSW -> history.winsSodos
            Criterion.SOSOSW -> history.winsSosos
            Criterion.CUSSW -> history.cumScore
            Criterion.SOSM -> history.sos
            Criterion.SOSMM1 -> history.sosm1
            Criterion.SOSMM2 -> history.sosm2
            Criterion.SODOSM -> history.sodos
            Criterion.SOSOSM -> history.sosos
            Criterion.CUSSM -> history.cumScore

            Criterion.SOSTS -> StandingsHandler.nullMap

            Criterion.EXT -> StandingsHandler.nullMap
            Criterion.EXR -> StandingsHandler.nullMap

            Criterion.PREV -> pairables.mapValues { previousOrderValue(it.value) }
            Criterion.LOTTERY -> pairables.mapValues { lotteryValue(it.key) }

            // group-relative
            Criterion.SDC -> StandingsHandler.nullMap
            Criterion.DC -> StandingsHandler.nullMap
            Criterion.EGFDC -> StandingsHandler.nullMap
        }
    }
    val jsonPairables = pairables.values.filter { includePreliminary || it.final }.map { it.toDetailedJson() }
    jsonPairables.forEach { player ->
        for (crit in criteria) {
            player[crit.first] = crit.second[player.getID()] ?: 0.0
        }
        player["results"] = Json.MutableArray(List(round) { "0=" })
    }

    // direct confrontation: on each group tied on the criteria before the criterion,
    // rank by games between group members (DC also uses the criteria after)
    val placementCriteria = pairing.placementParams.criteria
    val directCriteria = setOf(Criterion.DC, Criterion.SDC, Criterion.EGFDC)
    val dirIndex = placementCriteria.indexOfFirst { it in directCriteria }
    if (dirIndex >= 0) {
        val before = placementCriteria.subList(0, dirIndex).map { it.name }
        val after = placementCriteria.drop(dirIndex + 1)
            .filter { it !in directCriteria }.map { it.name }
        val games = historyBefore(round + 1).flatten()
        val byId = jsonPairables.associateBy { it.getID()!! }
        jsonPairables.groupBy { p -> before.map { p.getDouble(it) ?: 0.0 } }.values.forEach { group ->
            val members = group.map { it.getID()!! }
            val wins by lazy { DirectConfrontation.netWins(games, members.toSet()) }
            val afterKey = { id: ID -> after.map { byId[id]!!.getDouble(it) ?: 0.0 } }
            if (placementCriteria.contains(Criterion.DC))
                DirectConfrontation.dc(members, wins, afterKey).forEach { (id, dc) -> byId[id]!![Criterion.DC.name] = dc }
            if (placementCriteria.contains(Criterion.SDC))
                DirectConfrontation.sdc(members, wins).forEach { (id, sdc) -> byId[id]!![Criterion.SDC.name] = sdc }
            if (placementCriteria.contains(Criterion.EGFDC))
                DirectConfrontation.egfdc(members, games).forEach { (id, dc) -> byId[id]!![Criterion.EGFDC.name] = dc }
        }
    }

    val sortedPairables = jsonPairables.sortedWith { left, right ->
        for (crit in criteria) {
            val lval = left.getDouble(crit.first) ?: 0.0
            val rval = right.getDouble(crit.first) ?: 0.0
            val cmp = lval.compareTo(rval)
            if (cmp != 0) return@sortedWith -cmp
        }
        return@sortedWith 0
    }.mapIndexed() { i, obj ->
        obj.set("num", i+1)
    }
    var place = 1
    sortedPairables.groupBy { p ->
        placementCriteria.map { crit -> p.getDouble(crit.name) ?: 0.0 }
    }.forEach {
        it.value.forEach { p -> p["place"] = place }
        place += it.value.size
    }

    return sortedPairables
}

/**
 * Number of Board Wins: the sum of a team's game results over all rounds (EGF tournament system
 * rules), a jigo counting half. Zero for non-individual team tournament.
 * With `upper`, only the first boards of each match count.
 */
fun TeamTournament.boardWins(round: Int, upper: Int = Int.MAX_VALUE): Map<ID, Double> {
    if (!type.individual) return StandingsHandler.nullMap
    return boardWins(historyBefore(round + 1), upper)
}

private fun TeamTournament.boardWins(rounds: List<Collection<Game>>, upper: Int = Int.MAX_VALUE): Map<ID, Double> {
    val boards = rounds.map { teamGames ->
        teamGames.flatMap { individualGames[it.id]?.take(upper) ?: listOf() }
    }
    val playerWins = HistoryHelper(boards).wins
    return teams.mapValues { (_, team) -> team.playerIds.sumOf { playerWins[it] ?: 0.0 } }
}

fun Tournament<*>.populateStandings(sortedEntries: List<Json.Object>, round: Int = rounds, individualStandings: Boolean) {
    val sortedMap = sortedEntries.associateBy {
        it.getID()!!
    }

    // refresh name, firstname, club and level
    val refMap = if (individualStandings) players else pairables
    sortedMap.forEach { (id, pairable) ->
        val mutable = pairable as Json.MutableObject
        refMap[id]?.let {
            mutable["name"] = it.name
            if (it is Player) {
                mutable["firstname"] = it.firstname
            }
            mutable["club"] = it.club
            mutable["rating"] = it.rating
            mutable["rank"] = it.rank
        }
    }

    // fill result
    for (r in 1..round) {
        val roundGames = if (individualStandings) individualGames(r) else games(r)
        // a team match's url is its first board's
        val boardUrls =
            if (individualStandings && this is TeamTournament) games(r).values.mapNotNull { match ->
                match.url?.let { url -> individualGames[match.id]?.firstOrNull()?.let { it.id to url } }
            }.toMap()
            else emptyMap()
        val boardWins =
            if (!individualStandings && this is TeamTournament && type.individual) boardWins(listOf(roundGames.values))
            else emptyMap()
        roundGames.values.forEach { game ->
            (game.url ?: boardUrls[game.id])?.let { url ->
                listOfNotNull(sortedMap[game.white], sortedMap[game.black]).forEach { entry ->
                    val urls = (entry as Json.MutableObject).getOrPut("urls") { Json.MutableArray(List(round) { null }) }
                    (urls as Json.MutableArray)[r - 1] = url
                }
            }
            // a match with no board result yet shows no score
            if (!individualStandings && this is TeamTournament && individualGames[game.id]?.any { it.result != Game.Result.UNKNOWN } == true) {
                listOf(game.white, game.black).forEach { id ->
                    val entry = sortedMap[id] as Json.MutableObject? ?: return@forEach
                    val wins = entry.getOrPut("boardWins") { Json.MutableArray(List(round) { null }) }
                    (wins as Json.MutableArray)[r - 1] = boardWins[id] ?: 0.0
                }
            }
            val white = if (game.white != 0) sortedMap[game.white] else null
            val black = if (game.black != 0) sortedMap[game.black] else null
            val whiteNum = white?.getInt("num") ?: 0
            val blackNum = black?.getInt("num") ?: 0
            val whiteColor = if (black == null) "" else "w"
            val blackColor = if (white == null) "" else "b"
            val handicap = if (game.handicap == 0) "" else "${game.handicap}"
            assert(white != null || black != null)
            if (white != null) {
                val mark =  when (game.result) {
                    Game.Result.UNKNOWN -> "?"
                    Game.Result.BLACK, Game.Result.BOTHLOOSE -> "-"
                    Game.Result.WHITE, Game.Result.BOTHWIN -> "+"
                    Game.Result.JIGO, Game.Result.CANCELLED -> "="
                }
                val results = white.getArray("results") as Json.MutableArray
                results[r - 1] =
                    if (blackNum == 0) "0$mark"
                    else "$blackNum$mark/$whiteColor$handicap"
            }
            if (black != null) {
                val mark =  when (game.result) {
                    Game.Result.UNKNOWN -> "?"
                    Game.Result.BLACK, Game.Result.BOTHWIN -> "+"
                    Game.Result.WHITE, Game.Result.BOTHLOOSE -> "-"
                    Game.Result.JIGO, Game.Result.CANCELLED -> "="
                }
                val results = black.getArray("results") as Json.MutableArray
                results[r - 1] =
                    if (whiteNum == 0) "0$mark"
                    else "$whiteNum$mark/$blackColor$handicap"
            }
        }
    }
}

fun TeamTournament.getSortedTeamMembers(round: Int): List<Json.Object> {

    val teamGames = historyBefore(round + 1)
    val individualHistory = teamGames.map { roundTeamGames ->
        roundTeamGames.flatMap { game ->  individualGames[game.id]?.toList() ?: listOf() }
    }
    val historyHelper = HistoryHelper(individualHistory).apply {
        scoresFactory = { wins }
    }
    val neededCriteria = mutableListOf(Criterion.NBW, Criterion.RATING)
    val criteria = neededCriteria.map { crit ->
        crit.name to when (crit) {
            Criterion.NBW -> historyHelper.wins
            // players, not pairables: in a team tournament the pairables are the teams
            Criterion.RANK -> players.mapValues { it.value.rank }
            Criterion.RATING -> players.mapValues { it.value.rating }
            else -> null
        }
    }
    val jsonPlayers = players.values.filter { it.final }.map { it.toDetailedJson() }
    jsonPlayers.forEach { player ->
        for (crit in criteria) {
            player[crit.first] = crit.second?.get(player.getID()) ?: 0.0
        }
        player["results"] = Json.MutableArray(List(round) { "0=" })
        getPlayerTeam(player.getID()!!)?.let { player["team"] = it.name }
    }
    val sortedPlayers = jsonPlayers.sortedWith { left, right ->
        for (crit in criteria) {
            val lval = left.getDouble(crit.first) ?: 0.0
            val rval = right.getDouble(crit.first) ?: 0.0
            val cmp = lval.compareTo(rval)
            if (cmp != 0) return@sortedWith -cmp
        }
        return@sortedWith 0
    }.mapIndexed() { i, obj ->
        obj.set("num", i+1)
    }
    var place = 1
    sortedPlayers.groupBy { p ->
        Triple(
            criteria.getOrNull(0)?.first?.let { crit -> p.getDouble(crit) ?: 0.0 } ?: 0.0,
            criteria.getOrNull(1)?.first?.let { crit -> p.getDouble(crit) ?: 0.0 } ?: 0.0,
            criteria.getOrNull(2)?.first?.let { crit -> p.getDouble(crit) ?: 0.0 } ?: 0.0
        )
    }.forEach {
        it.value.forEach { p -> p["place"] = place }
        place += it.value.size
    }

    return sortedPlayers
}
