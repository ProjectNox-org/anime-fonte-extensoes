import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

yuzono {
    name = "FilmPalast"
    versionCode = 36
    contentWarning = ContentWarning.SAFE
    libVersion = "16"

    source {
        lang = "de"
        baseUrl = "https://filmpalast.to"
    }
}

dependencies {
    implementation(project(":lib:playlistutils"))
    implementation(project(":lib:voeextractor"))
}
