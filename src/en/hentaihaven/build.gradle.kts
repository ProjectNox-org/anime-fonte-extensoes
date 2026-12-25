import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

yuzono {
    name = "HentaiHaven"
    versionCode = 18
    contentWarning = ContentWarning.NSFW
    libVersion = "16"

    source {
        lang = "en"
        baseUrl = "https://hentaihaven.xxx"
    }
    source {
        lang = "pt-BR"
        baseUrl = "https://hentaihaven.xxx"
    }
    source {
        lang = "pt"
        baseUrl = "https://hentaihaven.xxx"
    }
    source {
        lang = "es"
        baseUrl = "https://hentaihaven.xxx"
    }
    source {
        lang = "de"
        baseUrl = "https://hentaihaven.xxx"
    }
    source {
        lang = "ru"
        baseUrl = "https://hentaihaven.xxx"
    }
}

android {
    sourceSets {
        named("test") {
            java.directories.clear()
            java.directories.add("test")
            kotlin.directories.clear()
            kotlin.directories.add("test")
        }
    }
}

dependencies {
    implementation(project(":lib:hlsdash"))
    testImplementation(libs.junit)
    testImplementation(libs.bundles.common)
    testImplementation(project(":extensions-lib"))
}

tasks.matching { it.name.startsWith("ksp") && it.name.endsWith("UnitTestKotlin") }.configureEach {
    enabled = false
}
