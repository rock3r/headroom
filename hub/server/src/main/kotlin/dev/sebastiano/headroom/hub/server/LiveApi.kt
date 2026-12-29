package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.AccountChange
import dev.sebastiano.headroom.hub.protocol.AccountOrder
import dev.sebastiano.headroom.hub.protocol.HubLivePaths
import dev.sebastiano.headroom.hub.protocol.HubNoticePaths
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LivePoint
import dev.sebastiano.headroom.hub.protocol.RefreshRequest
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.flow.first

/** What a paired device sees of the accounts, and what it can change. */
internal class LiveApi(
    private val devices: KnownDevices,
    private val accounts: HubAccounts,
    private val settings: HubSettings,
    private val feed: LiveFeed,
) {
    fun install(route: Route) {
        with(route) {
            get(HubLivePaths.EVENTS) { call.allowed(null) { call.stream(it) } }
            post(HubLivePaths.REFRESH) {
                call.change<RefreshRequest>(LiveCapability.REFRESH) { request ->
                    accounts.refreshSoon(request.accountId)
                }
            }
            put(HubLivePaths.ORDER) {
                call.change<AccountOrder>(LiveCapability.SORT_ACCOUNTS) {
                    accounts.repository.reorderAccounts(it.ids)
                    true
                }
            }
            patch(HubLivePaths.account("{id}")) {
                call.change<AccountChange>(LiveCapability.RENAME) { change ->
                    accounts.rename(call.parameters["id"].orEmpty(), change.nickname)
                }
            }
            get(HubNoticePaths.NOTICES) {
                call.allowed(null) {
                    val after = call.request.queryParameters[HubNoticePaths.AFTER]?.toLongOrNull()
                    if (after == null) call.respond(BadRequest)
                    else call.json(accounts.notices.after(after))
                }
            }
            get(HubLivePaths.history("{id}")) { call.allowed(null) { call.history() } }
            delete(HubLivePaths.account("{id}")) {
                call.allowed(LiveCapability.REMOVE) {
                    // Also when it is gone already, so that an app can ask twice.
                    accounts.remove(call.parameters["id"].orEmpty())
                    call.respond(HttpStatusCode.NoContent)
                }
            }
            patch(HubLivePaths.SETTINGS) {
                call.change<SettingsChange>(LiveCapability.CHANGE_SETTINGS, BadRequest) {
                    settings.change(it)
                }
            }
        }
    }

    private suspend fun ApplicationCall.history() {
        val account = parameters["id"].orEmpty()
        val window = request.queryParameters[HubLivePaths.WINDOW]
        if (window == null) return respond(HttpStatusCode.BadRequest)
        val points =
            accounts.repository.history(account, window).first().map {
                LivePoint(
                    it.at.toEpochMilliseconds(),
                    it.usedPercent,
                    it.resetsAt?.toEpochMilliseconds(),
                )
            }
        json(LiveHistory(points))
    }

    private suspend fun ApplicationCall.stream(device: DeviceEntity) {
        response.header(HttpHeaders.CacheControl, "no-store")
        respondBytesWriter(ContentType.Text.EventStream) {
            feed.events(device.id).collect {
                writeStringUtf8(it)
                flush()
                devices.seen(device.id)
            }
        }
    }

    /** Reads what to change. When [make] returns false, the answer is [problem]. */
    private suspend inline fun <reified T> ApplicationCall.change(
        capability: String,
        problem: HttpStatusCode = HttpStatusCode.NotFound,
        crossinline make: suspend (T) -> Boolean,
    ) =
        allowed(capability) {
            val request = receiveJson<T>()
            val status =
                when {
                    request == null -> HttpStatusCode.BadRequest
                    make(request) -> HttpStatusCode.NoContent
                    else -> problem
                }
            respond(status)
        }

    private suspend fun ApplicationCall.allowed(
        capability: String?,
        answer: suspend (DeviceEntity) -> Unit,
    ) = pairedDevice(devices, capability, answer)
}

/**
 * Runs [answer] when the caller is a paired device and may do this.
 *
 * @param capability null for what only reads. A read-only device can do nothing else.
 */
internal suspend fun ApplicationCall.pairedDevice(
    devices: KnownDevices,
    capability: String?,
    answer: suspend (DeviceEntity) -> Unit,
) {
    val device = token()?.let { devices.signedIn(it) }
    val all = LiveFeed.accountCapabilities + LiveFeed.hubCapabilities
    when {
        device == null -> respond(HttpStatusCode.Unauthorized)
        device.number != null -> respond(HttpStatusCode.Forbidden)
        capability != null && (device.readOnly || capability !in all) ->
            respond(HttpStatusCode.Forbidden)
        else -> answer(device)
    }
}
