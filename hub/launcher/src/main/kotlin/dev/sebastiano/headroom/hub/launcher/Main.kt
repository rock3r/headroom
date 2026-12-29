package dev.sebastiano.headroom.hub.launcher

import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * Starts the hub from the folder of its image or package. The folder has the public root key in
 * `root.txt`, and the first release in `release`.
 */
public fun main(args: Array<String>) {
    val folder = Path.of(args.single())
    exitProcess(runHub(folder.resolve("root.txt"), folder.resolve("release"), System.getenv()))
}
