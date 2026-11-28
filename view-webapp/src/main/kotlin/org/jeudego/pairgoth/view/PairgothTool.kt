package org.jeudego.pairgoth.view

import com.republicate.kson.Json
import org.jeudego.pairgoth.ratings.RatingsManager
import org.jeudego.pairgoth.util.FFG_OFFSET
import org.jeudego.pairgoth.util.displayRank
import org.jeudego.pairgoth.util.ratingToRank
import org.jeudego.pairgoth.web.WebappManager
import org.jeudego.pairgoth.web.Webhook
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.walk


/**
 * Generic utilities
 */

class PairgothTool {
    fun toMap(array: Json.Array) = array.map { ser -> ser as Json.Object }.associateBy { it.getLong("id")!! }

    fun getTeamMap(array: Json.Array) = array.flatMap { ser -> (ser as Json.Object).getArray("players")!!.map { Pair(it, ser.getLong("id")!!) } }.toMap()

    fun truncate(disp: String?, length: Int): String {
        if (disp == null) return ""
        if (disp.length <= length) return disp
        return disp.substring(0, length) + "…"
    }

    fun countFinals(array: Json.Array) = array.map { ser -> ser as Json.Object }.count { it.getBoolean("final") ?: false }

    fun getCriteria() = mapOf(
        "NONE" to "No tie break", // No ranking / tie-break

        // TODO "CATEGORY" to "Category",
        "RANK" to "Rank",
        "RATING" to "Rating",
        "NBW" to "Number of wins", // Number win
        "MMS" to "McMahon score", // Macmahon score
        "SCOREX" to "Score X", // Score X
        "BDW" to "Board wins (team tournaments)", // Sum of a team's board results
        "BDW4" to "Board wins on the first 4 boards (team tournaments)",
        "BDW3" to "Board wins on the first 3 boards (team tournaments)",
        "BDW2" to "Board wins on the first 2 boards (team tournaments)",
        "BDW1" to "Board wins on the first board (team tournaments)",
        // TODO "STS" to "Strasbourg score", // Strasbourg score
        // TODO "CPS" to "Cup score", // Cup score

        "SOSW" to "Sum of opponents wins", // Sum of opponents NBW
        "SOSWM1" to "Sum of opponents wins minus 1", //-1
        "SOSWM2" to "Sum of opponents wins minus 2", //-2
        "SODOSW" to "Sum of defeated opponents wins", // Sum of defeated opponents NBW
        "SOSOSW" to "Sum of opponents SOSW", // Sum of opponent SOS
        "CUSSW" to "Cumulative sum of opponents wins", // Cumulative sum of scores (NBW)

        "SOSM" to "Sum of opponents McMahon score", // Sum of opponents McMahon score
        "SOSMM1" to "Sum of opponents McMahon score minus 1", // Same as previous group but with McMahon score
        "SOSMM2" to "Sum of opponents McMahon score minus 2",
        "SODOSM" to "Sum of defeated opponents McMahon score",
        "SOSOSM" to "Sum of opponents SOSM",
        // TODO "CUSSM" to "Cumulative sum of opponents McMahon score",

        // TODO "SOSTS" to "Sum of opponents Strasbourg score", // Sum of opponnents Strasbourg score

        // TODO "EXT" to "Attempted achievements", // Exploits tentes
        // TODO "EXR" to "Succeeded achievements", // Exploits reussis

        // For the three criteria below see the user documentation
        "EGFDC" to "Direct comparison (EGF rules)",
        "DC" to "Direct confrontation",
        "SDC" to "Simplified direct confrontation",

        "PREV" to "Previous order",
        "LOTTERY" to "Drawing of lots",
    )

    fun getResultsStats(games: Collection<Json.Object>): Json.Object {
        var total = 0
        var known = 0
        games
            .filter{ it.getInt("b")!! != 0 && it.getInt("w")!! != 0 }
            .map { it -> it.getString("r") }
            .forEach {
                ++total
                if ("?" != it) ++known
            }
        return Json.Object("total" to total, "known" to known)
    }

    fun getMmsMap(pairables: Collection<Json.Object>, superKey: Number) =
        pairables.groupBy { pairable -> pairable.getDouble("MMS")?.toLong()?.coerceAtMost(superKey.toLong()) }
        .mapValues { entry ->
            entry.value.sortedByDescending { pairable ->
                pairable.getInt("rating")
            }
        }

    fun getMmsPlayersMap(pairables: Collection<Json.Object>) =
        pairables.associate { part ->
            Pair(part.getLong("id"), part.getDouble("MMS")?.toLong())
        }

    fun removeBye(games: Collection<Json.Object>) =
        games.filter {
            it.getInt("b")!! != 0 && it.getInt("w")!! != 0
        }

    // same syntax as the tables exclusion field, see Tournament.excludedTables()
    fun filterTables(games: Collection<Json.Object>, tables: String): Collection<Json.Object> {
        val parser = Regex("(\\d+)(?:-(\\d+))?")
        val selected = mutableSetOf<Int>()
        parser.findAll(tables).forEach { match ->
            val left = match.groupValues[1].toInt()
            val right = match.groupValues[2].let { if (it.isEmpty()) left else it.toInt() }
            for (t in left..right) selected.add(t)
        }
        return games.filter { selected.contains(it.getInt("t")) }
    }

    @OptIn(ExperimentalPathApi::class)
    fun getExampleTournaments(): List<String> {
        val classLoader: ClassLoader = PairgothTool::class.java.classLoader
        val examplesPath = Paths.get(classLoader.getResource(EXAMPLES_DIRECTORY).toURI())
        return examplesPath.walk().filter(Files::isRegularFile).map { it.fileName.toString().removeSuffix(".tour") }.sorted().toList()
    }

    fun getExampleTournament(name: String): Json.Object {
        val classLoader: ClassLoader = PairgothTool::class.java.classLoader
        return Json.parse(classLoader.getResource("$EXAMPLES_DIRECTORY/$name.tour").readText())?.asObject()
            ?: throw Error("wrong resource file")
    }

    companion object {
        const val EXAMPLES_DIRECTORY = "examples"
        private val assetHashes = ConcurrentHashMap<String, Pair<Long, String>>()
    }

    // Cache-busting for static assets: ?v= is the file's content hash, so a redeploy
    // invalidates exactly the files that changed (the release version stays stable across redeploys).
    fun hashed(path: String): String {
        val file = WebappManager.context.getRealPath(path)?.let { File(it) }?.takeIf { it.isFile }
            ?: return "$path?v=${WebappManager.properties.getProperty("version") ?: "?"}"
        val cached = assetHashes[path]?.takeIf { it.first == file.lastModified() }
        val hash = cached?.second ?: MessageDigest.getInstance("SHA-1").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }.substring(0, 12)
            .also { assetHashes[path] = Pair(file.lastModified(), it) }
        return "$path?v=$hash"
    }

    fun getRatingsDates() = RatingsManager.getRatingsDates()

    // Effective pairing rank for templates: derived from rating (floor() can't be done reliably
    // in Velocity). `effectiveRank` returns the display string ("3k"/"1d"); `ratingRank` the int,
    // to test whether a player's honorary grade actually differs from their effective rank.
    fun effectiveRank(rating: Int): String = displayRank(ratingToRank(rating))
    fun ratingRank(rating: Int): Int = ratingToRank(rating)

    // tournaments referring to the FFG list show ratings on its scale, which organizers check on the FFG site
    fun ratingOffset(ratings: String?): Int = if (ratings.equals("ffg", ignoreCase = true)) FFG_OFFSET else 0
    fun displayRating(rating: Int, ratings: String?): Int = rating - ratingOffset(ratings)

    // teams by decreasing level (their rating follows the tournament's team level setting), then name
    fun byLevel(teams: Collection<Json.Object>): List<Json.Object> =
        teams.sortedWith(compareByDescending<Json.Object> { it.getInt("rating") ?: 0 }.thenBy { it.getString("name") })

    fun getTeamables(players: Collection<Json.Object>, teams: Collection<Json.Object>): List<Json.Object> {
        val teamed = teams.flatMap { team ->
            team.getArray("players")!!.map { it -> it as Long }
        }.toSet()
        return players.filter { p -> !teamed.contains(p.getLong("id")) }
    }

    // Default rating-source availability: EGF everywhere, FFG only for French tournaments, others off.
    private fun ratingDefault(source: String, country: String) = when (source.lowercase()) {
        "egf" -> true
        "ffg" -> country.equals("FR", ignoreCase = true)
        else -> false
    }
    // Whether the rating source's search button shows in the Add Player popup.
    // The tournament's reference list (`reference`) is always offered, unless the deployment disables it.
    fun displayRatings(ratings: String, country: String, reference: String? = null): Boolean =
        WebappManager.properties.getProperty("ratings.${ratings}.enable")?.toBoolean()
            ?: (ratingDefault(ratings, country) || ratings.equals(reference, ignoreCase = true))
    // Whether player IDs from this rating source show on the registration page.
    fun showRatings(ratings: String, country: String): Boolean =
        WebappManager.properties.getProperty("ratings.${ratings}.show")?.toBoolean() ?: ratingDefault(ratings, country)
    // Display label for a rating source (for instance: ratings.ext.label = "EGC")
    // website integrations offered for one tournament: what its website (own or the instance's) implements
    fun webhook(tour: Json.Object?): Map<String, Boolean> = Webhook.capabilities(Webhook.target(tour))
    // the host of the instance's website, if any
    fun getDefaultWebsite(): String? = Webhook.default?.url?.let { runCatching { java.net.URI(it).host }.getOrNull() ?: it }
    fun ratingLabel(ratings: String): String =
        WebappManager.properties.getProperty("ratings.${ratings}.label") ?: ratings.uppercase(Locale.ROOT)
}
