package dev.sebastiano.headroom.hub.server

/** The hub cannot start. The message goes to the log, and tells the user what to do. */
internal class HubStartException(message: String, cause: Throwable? = null) :
    Exception(message, cause)
