package dev.sebastiano.headroom.hub.server

import org.slf4j.Logger
import org.slf4j.LoggerFactory

/** What a link in the hub's log is for. */
internal enum class LogLink(val path: String, val purpose: String) {
    Setup("/setup", "set up the hub"),
    NewPassword("/reset-password", "choose a new password for the hub"),
}

/** Writes the links that only a reader of the log may use. */
internal class LinkLog(private val config: HubConfig) {
    /** The real one. With port 0, the system chooses it at start. */
    @Volatile var port: Int = config.port

    fun write(link: LogLink, code: LogCode) {
        log.info(linkText(link, config.linkHosts(), port, code))
    }

    private companion object {
        val log: Logger = LoggerFactory.getLogger("dev.sebastiano.headroom.hub")
    }
}

/**
 * Each link has a line of its own, so it can be copied whole. The code is after the `#`, because
 * browsers never send that part. The hub in a container cannot know its outside address.
 */
internal fun linkText(link: LogLink, hosts: List<String>, port: Int, code: LogCode): String {
    // The first setup works only from the local network.
    val usable = hosts.filter { link != LogLink.Setup || isLocalHost(it) }.distinct()
    val valid = "It works once, for ${LogCode.lifetime.inWholeMinutes} minutes."
    val address = "https://<address of this computer>:$port${link.path}"
    if (usable.isEmpty()) {
        return "To ${link.purpose}, open $address in a browser. The code is ${code.text}. $valid"
    }
    val links =
        usable.joinToString("\n") { host ->
            val name = if (':' in host) "[$host]" else host
            "  https://$name:$port${link.path}#${code.text}"
        }
    return "To ${link.purpose}, open a link in a browser. $valid\n$links\n" +
        "If no link opens, use $address. The code is ${code.text}."
}
