plugins {
    alias(libs.plugins.headroom.jvm.library)
    alias(libs.plugins.ksp)
    application
}

application {
    mainClass = "dev.sebastiano.headroom.hub.server.MainKt"
    // SQLite is a native library. Newer Java versions warn about it, and will refuse it later.
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

dependencies {
    implementation(projects.core.auth)
    implementation(projects.core.model)
    implementation(projects.core.quota)
    implementation(projects.core.storage)
    implementation(projects.hub.protocol)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.html.builder)
    implementation(libs.ktor.network.tls.certificates)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.qrcodegen)
    runtimeOnly(libs.slf4j.simple)
    ksp(libs.androidx.room.compiler)
    // The app's side, for a pairing over a real connection.
    testImplementation(projects.hub.client)
    testImplementation(projects.hub.launcher)
    // Reads the QR code as a phone does.
    testImplementation(libs.zxing.core)
}

// The hub is released together with the apps, so it has the version of the Android app.
val appBuildFile =
    providers.fileContents(rootProject.layout.projectDirectory.file("app/build.gradle.kts")).asText
val hubVersion = appBuildFile.map { Regex("""versionName = "([^"]+)"""").find(it)!!.groupValues[1] }
// A hub installs only a higher build, so somebody who builds from source can set one.
val hubBuild =
    providers
        .gradleProperty("headroom.hub.build")
        .orElse(
            appBuildFile.map { Regex("""versionCode = (\d+)""").find(it)!!.groupValues[1] },
        )

tasks.processResources {
    val version = hubVersion
    val build = hubBuild
    inputs.property("hubVersion", version)
    inputs.property("hubBuild", build)
    filesMatching("hub.properties") {
        expand("hubVersion" to version.get(), "hubBuild" to build.get())
    }
}

// What Java needs to run the server. The launcher starts it with this file.
val writeServerArguments =
    tasks.register("writeServerArguments") {
        val arguments = application.applicationDefaultJvmArgs + listOf("-cp", "lib/*")
        val lines = (arguments + application.mainClass.get()).joinToString("\n", postfix = "\n")
        val file = layout.buildDirectory.file("hub/arguments")
        inputs.property("lines", lines)
        outputs.file(file)
        doLast { file.get().asFile.writeText(lines) }
    }

// The archive of a release, for the launcher.
val serverArchive =
    tasks.register<Zip>("serverArchive") {
        archiveFileName = "server.zip"
        destinationDirectory = layout.buildDirectory.dir("hub")
        from(writeServerArguments)
        into("lib") {
            from(tasks.jar)
            from(configurations.runtimeClasspath)
        }
    }

tasks.test {
    // The tests call the hub with other addresses than its real one.
    systemProperty("jdk.httpclient.allowRestrictedHeaders", "host")
    val archive = serverArchive.flatMap { it.archiveFile }
    inputs.file(archive).withPropertyName("serverArchive").withPathSensitivity(PathSensitivity.NONE)
    jvmArgumentProviders.add { listOf("-Dheadroom.hub.archive=${archive.get().asFile}") }
}
