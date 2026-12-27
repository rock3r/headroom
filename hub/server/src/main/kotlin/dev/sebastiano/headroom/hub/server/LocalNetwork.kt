package dev.sebastiano.headroom.hub.server

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.UnknownHostException

/** Endings of names that public DNS does not have, or that only Tailscale gives out. */
private val localEndings = listOf(".local", ".lan", ".internal", ".home.arpa", ".ts.net")
private val nameShape = Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)*""")
private val ipv4Shape = Regex("""(0|[1-9]\d{0,2})(\.(0|[1-9]\d{0,2})){3}""")

/** The host in a `Host` header, without the port and the brackets. */
internal fun hostName(header: String): String {
    val host =
        if (header.startsWith('[')) header.drop(1).substringBefore(']')
        else header.substringBefore(':')
    return host.lowercase().removeSuffix(".")
}

/** True for a name or an address that belongs to a local network or to Tailscale. */
internal fun isLocalHost(host: String): Boolean {
    if (parseAddress(host) != null) return isLocalAddress(host)
    if (!nameShape.matches(host) || host.substringAfterLast('.').first().isDigit()) return false
    return '.' !in host || localEndings.any(host::endsWith)
}

/** True for an address of this machine, of a private network, or of Tailscale. */
internal fun isLocalAddress(text: String): Boolean {
    val address = parseAddress(text) ?: return false
    if (address.isLoopbackAddress || address.isLinkLocalAddress) return true
    val first = address.address[0].toInt() and BYTE
    val second = address.address[1].toInt() and BYTE
    return if (address is Inet4Address) {
        address.isSiteLocalAddress || (first == CARRIER_FIRST && second in carrierSecond)
    } else {
        first in privateIpv6
    }
}

/** True when both are the same name, or the same address in another notation. */
internal fun isSameHost(one: String, other: String): Boolean =
    one == other || parseAddress(one)?.let { it == parseAddress(other) } ?: false

/** The addresses of this machine. In a container these are not the ones that a browser uses. */
internal fun machineAddresses(): Set<String> =
    NetworkInterface.networkInterfaces()
        .flatMap { it.inetAddresses() }
        .map { it.hostAddress.substringBefore('%') }
        .toList()
        .toSet() + "localhost"

/** Reads an address, and never asks DNS. */
private fun parseAddress(text: String): InetAddress? {
    val plain = text.substringBefore('%')
    val isIpv4 = ipv4Shape.matches(plain) && plain.split('.').all { it.toInt() <= BYTE }
    // With a colon, Java accepts only an address.
    if (!isIpv4 && ':' !in plain) return null
    return try {
        InetAddress.getByName(plain)
    } catch (_: UnknownHostException) {
        null
    }
}

private const val BYTE = 0xFF

// 100.64.0.0/10 is for networks inside a provider. Tailscale uses it.
private const val CARRIER_FIRST = 100
private val carrierSecond = 64..127

/** The first byte of fc00::/7, the private addresses of IPv6. */
private val privateIpv6 = 0xFC..0xFD
