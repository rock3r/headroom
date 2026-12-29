package dev.sebastiano.headroom.hub.launcher

import java.io.File
import kotlin.system.exitProcess

/** Speaks with the launcher as the real server does, and writes what it does to its database. */
fun main(args: Array<String>) {
    val (build, behaviour) = args
    val database = File(System.getenv("FAKE_DATABASE"))
    fun used(what: String) = database.appendText("$build $what\n")

    val first = readln()
    if (first != "start") {
        used("tried")
        when (behaviour) {
            "crash" -> exitProcess(1)
            "lie" -> println("tested something else")
            "silent" -> Unit
            else -> println("tested " + first.removePrefix("trial "))
        }
        if (readlnOrNull() != "open") exitProcess(1)
    }
    used("used")
    if (behaviour == "wait") {
        check(readlnOrNull() == "finish")
        exitProcess(0)
    }
    // Only once, so a server that starts again after a failed update ends.
    if (behaviour == "update" && database.readLines().size == 1) {
        println("update")
        val answer = readln()
        if (answer == "finish") exitProcess(0)
        used(answer)
    }
    exitProcess(7)
}
