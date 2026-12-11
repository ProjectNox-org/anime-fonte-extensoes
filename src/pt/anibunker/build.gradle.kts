import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

yuzono {
    name = "AniBunker"
    versionCode = 2
    contentWarning = ContentWarning.MIXED
    libVersion = "16"

    source {
        lang = "pt-BR"
        baseUrl = "https://www.anibunker.com"
    }
}

extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
    sourceSets {
        named("test") {
            kotlin.directories.add("test")
        }
    }
}

// KSP fails on the unit test variant, which has no @Source class.
tasks.matching { it.name == "kspDebugUnitTestKotlin" }.configureEach { enabled = false }

dependencies {
    implementation(project(":lib:bloggerextractor"))
    implementation(project(":lib:googledriveextractor"))
    implementation(project(":lib:megaextractor"))

    testImplementation(libs.junit)
    testImplementation(libs.bundles.common)
}
