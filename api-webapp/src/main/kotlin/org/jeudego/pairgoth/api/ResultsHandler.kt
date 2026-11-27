package org.jeudego.pairgoth.api

import com.republicate.kson.Json
import com.republicate.kson.toJsonArray
import org.jeudego.pairgoth.api.ApiHandler.Companion.badRequest
import org.jeudego.pairgoth.model.Game
import org.jeudego.pairgoth.model.TeamTournament
import org.jeudego.pairgoth.model.TeamTournament.Team
import org.jeudego.pairgoth.model.toJson
import org.jeudego.pairgoth.server.Event
import javax.servlet.http.HttpServletRequest
import javax.servlet.http.HttpServletResponse

object ResultsHandler: PairgothApiHandler {

    override fun get(request: HttpServletRequest, response: HttpServletResponse): Json? {
        val tournament = getTournament(request)
        val round = getSubSelector(request)?.toIntOrNull() ?: badRequest("invalid round number")
        val games = tournament.individualGames(round).values
        return games.map { it.toJson() }.toJsonArray()
    }

    override fun put(request: HttpServletRequest, response: HttpServletResponse): Json? {
        val tournament = getTournament(request)
        val round = getSubSelector(request)?.toIntOrNull() ?: badRequest("invalid round number")
        val payload = getObjectPayload(request)
        val game = tournament.individualGames(round)[payload.getInt("id")] ?: badRequest("invalid game id")
        if (tournament is TeamTournament && game.bipPlayed()) badRequest("a forfeited board has no result to enter")
        // per-board colour override (team tournaments only): swap the board's colours and flip its result,
        // so who-won is unchanged — overrides the board's derived colour without touching the match result
        if (payload.getBoolean("swap") == true) {
            if (tournament !is TeamTournament || !tournament.type.individual) badRequest("colour swap only applies to team boards")
            val white = game.white; game.white = game.black; game.black = white
            game.result = when (game.result) {
                Game.Result.WHITE -> Game.Result.BLACK
                Game.Result.BLACK -> Game.Result.WHITE
                else -> game.result
            }
        } else {
            game.result = Game.Result.fromSymbol(payload.getChar("result") ?: badRequest("missing result"))
        }
        if (tournament is TeamTournament && tournament.type.individual) {
            tournament.propagateIndividualResult(round, game)
        }
        tournament.dispatchEvent(Event.ResultUpdated, request, Json.Object("round" to round, "data" to game.toJson()))
        return Json.Object("success" to true)
    }

    override fun delete(request: HttpServletRequest, response: HttpServletResponse): Json {
        val tournament = getTournament(request)
        val round = getSubSelector(request)?.toIntOrNull() ?: badRequest("invalid round number")
        // a bye keeps its structural result
        for (game in tournament.individualGames(round).values.filterNot { it.bipPlayed() }) {
            game.result = Game.Result.UNKNOWN
        }
        if (tournament is TeamTournament && tournament.type.individual) {
            tournament.propagateIndividualResults(round)
        }
        tournament.dispatchEvent(Event.ResultsCleared, request, Json.Object("round" to round))
        return Json.Object("success" to true)
    }
}
