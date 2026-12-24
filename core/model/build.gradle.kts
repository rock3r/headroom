plugins { alias(libs.plugins.headroom.kmp.library) }

kotlin {
    // For the macOS app and the headroomd pilot.
    macosArm64()
    sourceSets.commonMain.dependencies {
        api(libs.kotlinx.coroutines.core)
        api(libs.kotlinx.datetime)
        implementation(libs.kotlinx.atomicfu)
        // @Immutable, so Compose can skip the stats cards when their numbers do not change.
        implementation(libs.compose.runtime.annotation)
    }
}
