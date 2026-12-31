package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import io.ktor.http.ContentType
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.security.KeyStore

/** The HTTPS server, not started. It has no HTTP port. With port 0 the system chooses one. */
internal fun hubServer(
    identity: HubIdentity,
    host: String,
    port: Int,
    module: Application.() -> Unit,
): EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration> {
    val alias = "hub"
    // Java wants a password for a key store. This one is only in memory.
    val password = CharArray(0)
    val keyStore =
        KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry(alias, identity.privateKey, password, arrayOf(identity.certificate))
        }
    return embeddedServer(
        Netty,
        configure = {
            // HTTP/2 has no `Host` header, and the dashboard must check which address was used.
            enableHttp2 = false
            sslConnector(keyStore, alias, { password }, { password }) {
                this.host = host
                this.port = port
            }
        },
    ) {
        module()
    }
}

/** @param apis what the apps call. */
internal fun Application.hubModule(
    about: HubAbout,
    dashboard: Dashboard,
    apis: List<(Route) -> Unit>,
) {
    val hello =
        HubJson.encodeToString(
            HubHello(
                product = HubProtocol.PRODUCT,
                hubId = about.hubId,
                hubVersion = about.version,
                protocol = HubProtocol.VERSION,
                canUpdate = about.canUpdate,
            ),
        )
    intercept(ApplicationCallPipeline.Setup) {
        call.response.header(HubProtocol.HUB_HEADER, about.hubId)
    }
    routing {
        get(HubProtocol.HELLO_PATH) { call.respondText(hello, ContentType.Application.Json) }
        apis.forEach { it(this) }
        dashboard.install(this)
    }
}
