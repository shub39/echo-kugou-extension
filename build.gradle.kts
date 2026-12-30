plugins {
    id("dev.brahmkshatriya.echo.wasm") version "1.0.0"
}

echoExtensionRepo {
    packageId = "dev.brahmkshatriya.echo.extension.kugou_lyrics"
    version = "1.0.0"
    versionCode = 1
    minEchoVersion = "0.1.0"

    author("shub39", "https://github.com/shub39")
    repoUrl = "https://github.com/shub39/echo-kugou-extension"
    license = "GPL-3.0"

    extension("kugou_lyrics") {
        name = "Kugou"
        description = "Kugou lyrics for Echo"
        icon = "icon.png"
        tags("lyrics", "kugou")

        permissions {
            http("mobileservice.kugou.com", "krcs.kugou.com")
        }
    }
}
