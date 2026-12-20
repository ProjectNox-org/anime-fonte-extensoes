plugins {
    alias(kei.plugins.multisrc)
}

dependencies {
    api(project(":lib:megaplayextractor"))
    api(project(":lib:playlistutils"))
}

yuzono {
    baseVersionCode = 14
    libVersion = "16"
}
