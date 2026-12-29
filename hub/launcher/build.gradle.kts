plugins {
    alias(libs.plugins.headroom.jvm.library)
    application
}

// The launcher decides which server may run, so it uses no library except Kotlin's own.
application { mainClass = "dev.sebastiano.headroom.hub.launcher.MainKt" }
