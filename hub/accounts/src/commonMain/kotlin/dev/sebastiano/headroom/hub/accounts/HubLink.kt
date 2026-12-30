package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.client.HubConnector
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubMemory
import dev.sebastiano.headroom.hub.client.HubStateKeeper
import dev.sebastiano.headroom.hub.client.HubUpdating
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okio.FileSystem
import okio.IOException
import okio.Path

/** The connection to a hub, and what comes through it. */
public class HubLink(
    public val controller: HubController,
    public val live: HubLive,
    public val updating: HubUpdating,
)

/** @param follows false while the app needs no connection: see [HubLive]. */
public fun HubLink(
    connector: HubConnector,
    memory: HubMemory,
    keeper: HubStateKeeper,
    scope: CoroutineScope,
    follows: StateFlow<Boolean> = MutableStateFlow(true),
): HubLink {
    val controller = HubController(connector, memory, scope)
    return HubLink(
        controller,
        HubLive(connector, controller, keeper, scope, follows),
        HubUpdating(connector, controller, scope),
    )
}

/** A connection that is gone when the app quits. */
public class ForgetfulHubMemory(private val isFull: Boolean = false) : HubMemory {
    private var text: String? = null

    override fun load(): String? = text

    override fun save(text: String): Boolean {
        if (!isFull) this.text = text
        return !isFull
    }

    override fun clear(): Boolean {
        text = null
        return true
    }
}

/** The last state of a hub, gone when the app quits. */
public class ForgetfulHubState : HubStateKeeper {
    private var text: String? = null

    override fun load(): String? = text

    override fun save(text: String) {
        this.text = text
    }

    override fun clear() {
        text = null
    }
}

/** The last state of a hub, in the file at [path]. Losing it costs only a moment at the start. */
public class FileHubState(
    private val path: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : HubStateKeeper {
    override fun load(): String? =
        try {
            if (fileSystem.exists(path)) fileSystem.read(path) { readUtf8() } else null
        } catch (_: IOException) {
            null
        }

    override fun save(text: String) {
        try {
            val temporary = checkNotNull(path.parent) / "${path.name}.tmp"
            fileSystem.write(temporary) { writeUtf8(text) }
            fileSystem.atomicMove(temporary, path)
        } catch (_: IOException) {
            // The hub sends it again at the next start.
        }
    }

    override fun clear() {
        try {
            fileSystem.delete(path)
        } catch (_: IOException) {
            // The next hub has another ID, so nobody sees this one.
        }
    }
}
