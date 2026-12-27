plugins {
    alias(libs.plugins.headroom.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    macosArm64()
    sourceSets.commonMain.dependencies {
        api(libs.kotlinx.serialization.json)
        implementation(libs.okio)
    }
}
