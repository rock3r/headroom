package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.OutsideAccess

/** The way to this hub from other networks. The owner sets it up, and paired devices get it. */
internal class HubOutside(
    private val dao: HubDao,
    private val box: SecretBox,
    private val hubId: String,
    private val check: OutsideCheck,
) {
    /** Null while the hub can only be reached in its own network. */
    @Volatile
    var access: OutsideAccess? = null
        private set

    suspend fun load() {
        val sealed = dao.secret(SecretType.Outside.key, ONLY) ?: return
        val plain =
            box.open(SecretType.Outside, ONLY, sealed)
                ?: throw HubStartException("The hub's database is damaged.")
        access = HubJson.decodeFromString<OutsideAccess>(plain.decodeToString())
    }

    /** Saves [new] only when this hub answers there, and only to somebody who has the token. */
    suspend fun turnOn(new: OutsideAccess): OutsideResult {
        val result = check.check(new, hubId)
        if (result == OutsideResult.Works) {
            val plain = HubJson.encodeToString(new).encodeToByteArray()
            val sealed = box.seal(SecretType.Outside, ONLY, plain)
            dao.upsertSecrets(listOf(SecretEntity(SecretType.Outside.key, ONLY, sealed)))
            access = new
        }
        return result
    }

    suspend fun turnOff() {
        dao.deleteSecret(SecretType.Outside.key, ONLY)
        access = null
    }

    private companion object {
        /** The ID of a secret that exists only once. */
        const val ONLY = "hub"
    }
}
