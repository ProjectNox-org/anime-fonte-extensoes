import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

yuzono {
    name = "PelisPlusPh"
    versionCode = 96
    contentWarning = ContentWarning.SAFE
    libVersion = "16"
    theme = "pelisplus"

    source {
        lang = "es"
        baseUrl = "https://pelisplushd.la"
    }
}
