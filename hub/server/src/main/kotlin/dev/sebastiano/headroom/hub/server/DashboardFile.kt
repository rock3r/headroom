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

/** A file that the pages load. Its [tag] changes with its content, so browsers can keep it. */
internal class DashboardFile(val name: String, val type: ContentType) {
    val content: ByteArray =
        checkNotNull(DashboardFile::class.java.getResourceAsStream("/dashboard/$name")).use {
            it.readBytes()
        }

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
        DashboardFile("style.css", ContentType.Text.CSS),
        DashboardFile("dashboard.js", ContentType.Text.JavaScript),
        DashboardFile("icon.svg", ContentType.Image.SVG),
        DashboardFile("google_sans_flex.woff2", ContentType("font", "woff2")),
    )
}
