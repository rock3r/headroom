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
    runtimeOnly(libs.slf4j.simple)
    ksp(libs.androidx.room.compiler)
    // The app's side, for a pairing over a real connection.
    testImplementation(projects.hub.client)
}

// The hub is released together with the apps, so it has the version of the Android app.
val hubVersion =
    providers
        .fileContents(rootProject.layout.projectDirectory.file("app/build.gradle.kts"))
        .asText
        .map { Regex("""versionName = "([^"]+)"""").find(it)!!.groupValues[1] }

tasks.processResources {
    val version = hubVersion
    inputs.property("hubVersion", version)
    filesMatching("hub.properties") { expand("hubVersion" to version.get()) }
}

// The tests call the hub with other addresses than its real one.
tasks.test { systemProperty("jdk.httpclient.allowRestrictedHeaders", "host") }
