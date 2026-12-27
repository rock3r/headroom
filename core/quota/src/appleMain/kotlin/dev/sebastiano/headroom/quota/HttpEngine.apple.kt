package dev.sebastiano.headroom.quota

import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.darwin.Darwin

internal actual val platformHttpEngine: HttpClientEngineFactory<*> = Darwin

/** URLSession only repeats requests that are safe to repeat by their method, and a POST is not. */
internal actual val sendOnceHttpEngine: HttpClientEngineFactory<*> = Darwin
