package org.jeudego.pairgoth.web

import com.republicate.kson.Json
import org.jeudego.pairgoth.util.Translator
import org.jeudego.pairgoth.view.ApiTool
import org.jeudego.pairgoth.view.TranslationTool
import org.slf4j.LoggerFactory
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.charset.StandardCharsets
import javax.servlet.ServletOutputStream
import javax.servlet.WriteListener
import javax.servlet.http.HttpServlet
import javax.servlet.http.HttpServletRequest
import javax.servlet.http.HttpServletResponse
import javax.servlet.http.HttpServletResponseWrapper

class WebhookServlet : HttpServlet() {

    override fun doGet(request: HttpServletRequest, response: HttpServletResponse) {
        val sub = subPath(request)
        when {
            // GET /players/{code} — pull registered players from the consumer.
            playersRoute.matches(sub) -> target(request, response, sub.split('/')[2])?.let { target ->
                forward(target, "GET", sub, null, null, response)
            }
            else -> notFound(response, "GET", sub)
        }
    }

    override fun doPost(request: HttpServletRequest, response: HttpServletResponse) {
        val sub = subPath(request)
        when {
            sub == "/health" -> health(request, response)
            sub.startsWith("/publish/") -> handlePublish(request, response, sub.removePrefix("/publish/"))
            // POST /presences/{code}/{round} : mirror a referee's presence change back to the consumer
            // (the website owns presences; this keeps it current so a later resync won't revert it).
            presencesRoute.matches(sub) -> target(request, response, sub.split('/')[2])?.let { target ->
                forward(target, "POST", sub, "application/json; charset=UTF-8", request.inputStream.readBytes(), response)
            }
            else -> notFound(response, "POST", sub)
        }
    }

    /**
     * The website of the tournament `?id=` (read through the api, so only by whoever may read it),
     * whose short name must be `code`; null once an error is answered.
     */
    private fun target(request: HttpServletRequest, response: HttpServletResponse, code: String): Webhook.Target? {
        val id = request.getParameter("id")?.toIntOrNull()
            ?: return null.also { error(response, HttpServletResponse.SC_BAD_REQUEST, "missing id parameter") }
        val tour = ApiTool().apply { setRequest(request) }.get("tour/$id") as? Json.Object
        if (tour == null || tour.getString("error") != null || tour.getString("message") != null || tour.getBoolean("provisioned") == true) {
            error(response, HttpServletResponse.SC_FORBIDDEN, tour?.getString("error") ?: tour?.getString("message") ?: "no tournament #$id")
            return null
        }
        if (tour.getString("shortName") != code) {
            error(response, HttpServletResponse.SC_BAD_REQUEST, "tournament #$id is not $code")
            return null
        }
        return Webhook.target(tour)
            ?: null.also { error(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "no website configured") }
    }

    /** POST /health {url, secret}: test a website (blank url: the instance's) before saving it */
    private fun health(request: HttpServletRequest, response: HttpServletResponse) {
        val payload = runCatching { Json.parse(request.inputStream.readBytes().toString(StandardCharsets.UTF_8)) as? Json.Object }.getOrNull()
        val target = Webhook.target(payload?.getString("url"), payload?.getString("secret"))
            ?: return error(response, HttpServletResponse.SC_OK, "no website configured")
        response.contentType = "application/json; charset=UTF-8"
        response.writer.write(Webhook.health(target).toString())
    }

    private fun error(response: HttpServletResponse, status: Int, message: String) {
        response.status = status
        response.contentType = "application/json; charset=UTF-8"
        response.writer.write(Json.Object("status" to false, "message" to message).toString())
    }

    private fun notFound(response: HttpServletResponse, method: String, sub: String) =
        error(response, HttpServletResponse.SC_NOT_FOUND, "unknown webhook route: $method $sub")

    private fun handlePublish(request: HttpServletRequest, response: HttpServletResponse, spec: String) {
        // spec = "{view}/{code}/{round}"
        val parts = spec.split('/')
        if (parts.size != 3) {
            response.status = HttpServletResponse.SC_BAD_REQUEST
            response.contentType = "application/json; charset=UTF-8"
            response.writer.write("""{"status":false,"message":"expected /publish/{view}/{code}/{round}"}""")
            return
        }
        val (view, code, round) = parts
        val target = target(request, response, code) ?: return
        // Body source: pairings/results render server-side from $tour state; standings receives the
        // browser-scraped HTML in the request body (Fomantic-styled UI tables, can't easily re-render).
        val rendered: String = when (view) {
            "pairings", "results" -> {
                render(request, response, view, request.getParameter("id")!!, round) ?: return
            }
            "standings" ->
                request.inputStream.readBytes().toString(StandardCharsets.UTF_8)
            else -> {
                response.status = HttpServletResponse.SC_BAD_REQUEST
                response.contentType = "application/json; charset=UTF-8"
                response.writer.write("""{"status":false,"message":"unknown view: $view"}""")
                return
            }
        }
        // Consumer route: standings → /standings/{code}/{round}; pairings & results both → /pairings/{code}/{round}.
        val consumerPath = if (view == "standings") "/standings/$code/$round" else "/pairings/$code/$round"
        forward(target, "POST", consumerPath, "text/html; charset=UTF-8",
            wrap(rendered).toByteArray(StandardCharsets.UTF_8), response)
    }

    /** Wraps inner content with the .pairgoth-published div + the consolidated style block. */
    private fun wrap(inner: String): String =
        "<style>@layer pairgoth-published {\n$publishCss\n}</style>\n" +
        "<div class=\"pairgoth-published\">\n$inner\n</div>\n"

    private fun render(request: HttpServletRequest, response: HttpServletResponse, view: String, tourId: String, round: String): String? {
        val target = "/publish/$view?id=$tourId&round=$round"
        return try {
            // The include skips the LanguageFilter (/api/* URI), so set the translator here:
            // the payload follows the operator's UI language (lang param), like the scraped standings do.
            val lang = request.getParameter("lang")?.takeIf { Translator.providedLanguages.contains(it) }
                ?: LanguageFilter.parseLanguageHeader(request).first
            TranslationTool.translator.set(Translator.getTranslator(lang))
            val capture = CapturingResponse(response)
            request.getRequestDispatcher(target).include(request, capture)
            capture.body()
        } catch (e: Exception) {
            logger.error("publish render failed for $target", e)
            response.status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR
            response.contentType = "application/json; charset=UTF-8"
            val msg = (e.message ?: "render error").replace("\"", "\\\"")
            response.writer.write("""{"status":false,"message":"$msg"}""")
            null
        }
    }

    private fun subPath(request: HttpServletRequest): String {
        val uri = request.requestURI
        if (!uri.startsWith("/api/webhook/")) throw Error("unexpected URI: $uri")
        return uri.substringAfter("/api/webhook")
    }

    private fun forward(target: Webhook.Target, method: String, subPath: String, contentType: String?, body: ByteArray?, response: HttpServletResponse) {
        try {
            Webhook.call(target, method, subPath, contentType, body).use { upstream ->
                response.status = upstream.code
                val text = upstream.body?.string()
                if (target.own) {
                    // a website typed by a user: only a status and a message come back to the browser
                    val json = text?.let { runCatching { Json.parse(it) as? Json.Object }.getOrNull() }
                    val ok = upstream.isSuccessful && json?.getBoolean("status") != false
                    val message = json?.getString("message") ?: if (ok) "ok" else "HTTP ${upstream.code}"
                    response.contentType = "application/json; charset=UTF-8"
                    response.writer.write(Json.Object("status" to ok, "message" to message).toString())
                } else if (text.isNullOrEmpty()) {
                    // Upstream returned no body (e.g. 404 from a missing route). Synthesize JSON so the
                    // browser-side parser doesn't choke on Content-Type: application/json + empty body.
                    response.contentType = "application/json; charset=UTF-8"
                    response.writer.write(Json.Object("status" to false, "message" to "upstream ${upstream.code} with no body for ${target.url}$subPath").toString())
                } else {
                    response.contentType = upstream.header("Content-Type") ?: "application/json; charset=UTF-8"
                    response.writer.write(text)
                }
            }
        } catch (e: Exception) {
            logger.error("webhook forward failed: $method ${target.url}$subPath", e)
            error(response, HttpServletResponse.SC_BAD_GATEWAY, e.message ?: "webhook unreachable")
        }
    }

    /** Wraps a response so the included render output is captured into a StringWriter rather than committed. */
    private class CapturingResponse(orig: HttpServletResponse) : HttpServletResponseWrapper(orig) {
        private val sw = StringWriter()
        private val pw = PrintWriter(sw)
        private val sos = object : ServletOutputStream() {
            override fun write(b: Int) { sw.write(b) }
            override fun isReady() = true
            override fun setWriteListener(listener: WriteListener?) {}
        }
        override fun getWriter(): PrintWriter = pw
        override fun getOutputStream(): ServletOutputStream = sos
        fun body(): String { pw.flush(); return sw.toString() }
    }

    private val publishCss: String by lazy {
        servletContext.getResourceAsStream("/css/publish.css")?.bufferedReader()?.use { it.readText() }
            ?: "/* /css/publish.css missing */"
    }

    companion object {
        private val logger = LoggerFactory.getLogger("webhook")

        private val playersRoute = Regex("^/players/[^/]+$")
        private val presencesRoute = Regex("^/presences/[^/]+/[^/]+$")
    }
}
