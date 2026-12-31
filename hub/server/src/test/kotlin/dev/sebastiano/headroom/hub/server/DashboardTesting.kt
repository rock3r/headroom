package dev.sebastiano.headroom.hub.server

import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.InstantSource
import java.util.Base64
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking

/** Starts a real hub with its files in [folder], and stops it after the [test]. */
internal fun withHub(
    folder: Path,
    clock: InstantSource = InstantSource.system(),
    providers: ProviderAccess = ProviderAccess.real(),
    updater: Updater? = null,
    outsideCheck: OutsideCheck = OutsideCheck { _, _ -> OutsideResult.NoAnswer },
    test: (Hub) -> Unit,
) {
    val key = folder.resolve("key")
    Files.writeString(key, Base64.getEncoder().encodeToString(ByteArray(MASTER_KEY_BYTES) { 1 }))
    val config =
        HubConfig(folder.resolve("data"), key, "127.0.0.1", 0, addresses = setOf("added.example"))
    runBlocking {
            Hub.start(
                config,
                clock = clock,
                providers = providers,
                updater = updater,
                outsideCheck = outsideCheck,
            )
        }
        .use(test)
}

internal const val PASSWORD = "a good password"

internal fun Hub.code(): String = assertNotNull(setupCode)

internal fun setupForm(code: String, password: String = PASSWORD) =
    mapOf("code" to code, "password" to password)

internal fun HubClient.setUp(hub: Hub): String =
    assertNotNull(post("/setup", setupForm(hub.code())).sessionCookie())

internal fun HubClient.signIn(password: String) = post("/sign-in", mapOf("password" to password))

internal fun String.withoutTags() = replace(Regex("<[^>]*>"), "")

/** The cookie as a browser sends it back, or null when there is none. */
internal fun HttpResponse<String>.sessionCookie(): String? =
    headers().firstValue("Set-Cookie").orElse(null)?.substringBefore(';')
