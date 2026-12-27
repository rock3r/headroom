package dev.sebastiano.headroom.hub.server

import io.ktor.network.tls.certificates.buildKeyStore
import io.ktor.network.tls.extensions.HashAlgorithm
import io.ktor.network.tls.extensions.SignatureAlgorithm
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID
import javax.security.auth.x500.X500Principal

/** Who this hub is: its ID, and the certificate that apps check by its fingerprint. */
internal class HubIdentity(
    val hubId: String,
    val certificate: X509Certificate,
    val privateKey: PrivateKey,
) {
    /** The SHA-256 of the certificate, as browsers show it. */
    val fingerprint: String =
        MessageDigest.getInstance("SHA-256")
            .digest(certificate.encoded)
            .toHexString(
                HexFormat {
                    upperCase = true
                    bytes.byteSeparator = ":"
                },
            )
}

/** Loads the hub's identity, and makes it at the first start. */
internal class HubIdentityStore(private val dao: HubDao, private val box: SecretBox) {
    /** Changes nothing when the master key is not the one that this database was made with. */
    suspend fun loadOrCreate(): HubIdentity {
        val check = dao.secret(SecretType.KeyCheck.key, ONLY)
        if (check == null) {
            if (dao.rowCount() > 0) throw HubStartException("The hub's database is damaged.")
            return create()
        }
        box.open(SecretType.KeyCheck, ONLY, check)
            ?: throw HubStartException(
                "The master key is not the one that this hub was set up with. Nothing was changed.",
            )
        return load()
    }

    private suspend fun load(): HubIdentity {
        val hubId = dao.value(HUB_ID)
        val certificate = dao.value(CERTIFICATE)
        val key =
            dao.secret(SecretType.CertificateKey.key, ONLY)?.let {
                box.open(SecretType.CertificateKey, ONLY, it)
            }
        if (hubId == null || certificate == null || key == null) {
            throw HubStartException("The hub's database is damaged.")
        }
        val encoded = Base64.getDecoder().decode(certificate)
        return HubIdentity(
            hubId = hubId,
            certificate =
                CertificateFactory.getInstance("X.509").generateCertificate(encoded.inputStream())
                    as X509Certificate,
            privateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(key)),
        )
    }

    private suspend fun create(): HubIdentity {
        val identity = newIdentity()
        dao.insertAll(
            values =
                listOf(
                    HubValueEntity(HUB_ID, identity.hubId),
                    HubValueEntity(
                        CERTIFICATE,
                        Base64.getEncoder().encodeToString(identity.certificate.encoded),
                    ),
                ),
            secrets =
                listOf(
                    sealed(SecretType.KeyCheck, "headroom-hub".encodeToByteArray()),
                    sealed(SecretType.CertificateKey, identity.privateKey.encoded),
                ),
        )
        return identity
    }

    private fun sealed(type: SecretType, plain: ByteArray) =
        SecretEntity(type.key, ONLY, box.seal(type, ONLY, plain))

    private companion object {
        /** The ID of a secret that exists only once. */
        const val ONLY = "hub"
        const val HUB_ID = "hub-id"
        const val CERTIFICATE = "certificate"
    }
}

/**
 * macOS refuses a server certificate that is valid for longer, and Chrome then gives no way past
 * the warning. After this time a browser warns about the date, as it already does about the issuer.
 * Apps check only the fingerprint, so they go on.
 */
private const val CERTIFICATE_DAYS = 825L
private const val P256_BITS = 256

private fun newIdentity(): HubIdentity {
    val alias = "hub"
    // Ktor protects the key in memory with this. The key store is never saved.
    val memoryPassword = "memory"
    val store = buildKeyStore {
        certificate(alias) {
            hash = HashAlgorithm.SHA256
            sign = SignatureAlgorithm.ECDSA
            keySizeInBits = P256_BITS
            daysValid = CERTIFICATE_DAYS
            subject = X500Principal("CN=Headroom Hub")
            password = memoryPassword
        }
    }
    return HubIdentity(
        hubId = UUID.randomUUID().toString(),
        certificate = store.getCertificate(alias) as X509Certificate,
        privateKey = store.getKey(alias, memoryPassword.toCharArray()) as PrivateKey,
    )
}
