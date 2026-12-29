package dev.sebastiano.headroom.hub.server

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import java.security.MessageDigest
import java.util.Base64

/** A file that the pages load. Its [tag] changes with its content, so browsers can keep it. */
internal class DashboardFile(
    val name: String,
    val type: ContentType,
    val content: ByteArray = read(name),
) {
    val tag: String = "\"${MessageDigest.getInstance("SHA-256").digest(content).toHexString()}\""

    suspend fun sendTo(call: ApplicationCall) {
        call.response.header(HttpHeaders.CacheControl, "no-cache")
        call.response.header(HttpHeaders.ETag, tag)
        if (call.request.header(HttpHeaders.IfNoneMatch) == tag) {
            call.respond(HttpStatusCode.NotModified)
        } else {
            call.respondBytes(content, type)
        }
    }
}

internal val dashboardFiles: List<DashboardFile> by lazy {
    listOf(
        DashboardFile("style.css", ContentType.Text.CSS, styleWithFont()),
        DashboardFile("dashboard.js", ContentType.Text.JavaScript),
        DashboardFile("icon.svg", ContentType.Image.SVG),
    )
}

/**
 * The styles, with the font in them. A browser draws nothing before it has the styles. A font in a
 * file of its own comes later, so each page would show another font first.
 */
private fun styleWithFont(): ByteArray {
    val font = Base64.getEncoder().encodeToString(read(FONT))
    val style = read("style.css").decodeToString()
    check("url(\"$FONT\")" in style) { "The styles do not use $FONT." }
    return style
        .replace("url(\"$FONT\")", "url(\"data:font/woff2;base64,$font\")")
        .encodeToByteArray()
}

private fun read(name: String): ByteArray =
    checkNotNull(DashboardFile::class.java.getResourceAsStream("/dashboard/$name")).use {
        it.readBytes()
    }

private const val FONT = "google_sans_flex.woff2"
