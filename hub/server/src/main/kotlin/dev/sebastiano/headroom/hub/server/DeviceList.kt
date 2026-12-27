package dev.sebastiano.headroom.hub.server

import kotlin.time.Duration

/**
 * What the hub's first page says about devices.
 *
 * @property open a link that waits for a device, or null.
 * @property age how long ago a time was.
 */
internal class DeviceList(
    val all: List<DeviceEntity>,
    val open: Invitation.Open?,
    val age: (Long) -> Duration,
)
