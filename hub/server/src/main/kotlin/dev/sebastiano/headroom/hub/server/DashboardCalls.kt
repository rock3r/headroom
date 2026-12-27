package dev.sebastiano.headroom.hub.server

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.html.respondHtml
import io.ktor.server.request.header
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.utils.io.readRemaining
import kotlinx.html.HTML
import kotlinx.io.readByteArray

/** Browsers accept this prefix only for a secure cookie of exactly this host. */
private const val COOKIE = "__Host-headroom-hub"

/**
 * Returns null when there is more. A request does not always say how long it is, so this counts
 * what really arrives.
 */
internal suspend fun ApplicationCall.receiveUpTo(bytes: Long): ByteArray? =
    receiveChannel().readRemaining(bytes + 1).readByteArray().takeIf { it.size <= bytes }

internal suspend fun ApplicationCall.page(
    status: HttpStatusCode = HttpStatusCode.OK,
    content: HTML.() -> Unit,
) {
    response.header(HttpHeaders.CacheControl, "no-store")
    respondHtml(status) { content() }
}

internal suspend fun ApplicationCall.refuse(
    heading: String,
    reason: String,
    status: HttpStatusCode = HttpStatusCode.Forbidden,
    canGoBack: Boolean = true,
): Unit = page(status) { refusedPage(heading, reason, canGoBack) }

/** Leads the browser to another page, so that it does not send a form again. */
internal suspend fun ApplicationCall.goTo(path: String = "/") {
    response.header(HttpHeaders.Location, path)
    respond(HttpStatusCode.SeeOther)
}

/** For the script of a page that waits for something. */
internal suspend fun ApplicationCall.state(text: String) {
    response.header(HttpHeaders.CacheControl, "no-store")
    respondText(text)
}

internal fun ApplicationCall.setCookie(
    session: String,
    seconds: Long = Sessions.lifetime.inWholeSeconds,
): Unit =
    response.header(
        HttpHeaders.SetCookie,
        "$COOKIE=$session; Path=/; Max-Age=$seconds; Secure; HttpOnly; SameSite=Strict",
    )

internal fun ApplicationCall.session(): String? = request.cookies[COOKIE]

/** The host that the browser used, without the port. */
internal fun ApplicationCall.host(): String = hostName(hostHeader())

/** The port that the browser used. A container can have another one inside. */
internal fun ApplicationCall.port(): Int =
    hostHeader().substringAfterLast(']').substringAfterLast(':', "").toIntOrNull() ?: HTTPS_PORT

/** The host and the port, as the browser shows them. */
internal fun ApplicationCall.address(): String = hostHeader()

/** The address at the other end of the connection. No header can change it. */
internal fun ApplicationCall.source(): String = request.local.remoteAddress

private fun ApplicationCall.hostHeader(): String = request.header(HttpHeaders.Host).orEmpty()

private const val HTTPS_PORT = 443
