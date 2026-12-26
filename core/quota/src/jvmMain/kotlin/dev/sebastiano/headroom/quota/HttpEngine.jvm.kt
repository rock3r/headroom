package dev.sebastiano.headroom.quota

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.engine.okhttp.OkHttpConfig
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.RequestBody
import okio.BufferedSink

internal actual val platformHttpEngine: HttpClientEngineFactory<*> = OkHttp

/**
 * OkHttp sends a request again when an idle connection turns out to be dead. Without that, an idle
 * connection would only make the request fail, so each request opens its own. It also sends one
 * again after an HTTP 503 with `Retry-After: 0`, but never when the body can be written only once.
 */
internal actual val sendOnceHttpEngine: HttpClientEngineFactory<*> =
    object : HttpClientEngineFactory<OkHttpConfig> {
        override fun create(block: OkHttpConfig.() -> Unit): HttpClientEngine = OkHttp.create {
            config {
                retryOnConnectionFailure(false)
                connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                addInterceptor(oneShotBodies)
            }
            block()
        }
    }

private val oneShotBodies = Interceptor { chain ->
    val request = chain.request()
    val body = request.body?.let(::OneShotBody)
    chain.proceed(request.newBuilder().method(request.method, body).build())
}

private class OneShotBody(private val body: RequestBody) : RequestBody() {
    override fun contentType() = body.contentType()

    override fun contentLength() = body.contentLength()

    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)

    override fun isOneShot() = true
}
