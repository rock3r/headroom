@file:OptIn(ExperimentalForeignApi::class)

package dev.sebastiano.headroom.hub.client

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreFoundation.CFArrayGetCount
import platform.CoreFoundation.CFArrayGetValueAtIndex
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFRelease
import platform.Foundation.NSURLAuthenticationMethodServerTrust
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURLSessionAuthChallengeCancelAuthenticationChallenge
import platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling
import platform.Foundation.NSURLSessionAuthChallengeUseCredential
import platform.Foundation.credentialForTrust
import platform.Foundation.serverTrust
import platform.Security.SecCertificateCopyData
import platform.Security.SecCertificateRef
import platform.Security.SecTrustCopyCertificateChain
import platform.Security.SecTrustRef

internal actual fun pinnedHttpClient(
    fingerprint: String,
    onOtherCertificate: () -> Unit,
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient =
    HttpClient(Darwin) {
        configure()
        engine {
            configureSession { setConnectionProxyDictionary(emptyMap<Any?, Any?>()) }
            handleChallenge { _, _, challenge, done ->
                val space = challenge.protectionSpace
                val trust = space.serverTrust
                if (
                    space.authenticationMethod != NSURLAuthenticationMethodServerTrust ||
                        trust == null
                ) {
                    done(NSURLSessionAuthChallengePerformDefaultHandling, null)
                } else if (leafSha256(trust) == fingerprint) {
                    done(
                        NSURLSessionAuthChallengeUseCredential,
                        NSURLCredential.credentialForTrust(trust),
                    )
                } else {
                    onOtherCertificate()
                    done(NSURLSessionAuthChallengeCancelAuthenticationChallenge, null)
                }
            }
        }
    }

internal actual fun publicHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(Darwin) {
        configure()
        engine {
            configureSession {
                setHTTPCookieStorage(null)
                setURLCache(null)
            }
        }
    }

/** The SHA-256 of the server's own certificate, in small hex digits. */
private fun leafSha256(trust: SecTrustRef): String? {
    val chain = SecTrustCopyCertificateChain(trust) ?: return null
    try {
        if (CFArrayGetCount(chain) < 1) return null
        val certificate: SecCertificateRef =
            CFArrayGetValueAtIndex(chain, 0)?.reinterpret() ?: return null
        val data = SecCertificateCopyData(certificate) ?: return null
        val hash = UByteArray(CC_SHA256_DIGEST_LENGTH)
        hash.usePinned {
            CC_SHA256(CFDataGetBytePtr(data), CFDataGetLength(data).convert(), it.addressOf(0))
        }
        CFRelease(data)
        return hash.toHexString()
    } finally {
        CFRelease(chain)
    }
}
