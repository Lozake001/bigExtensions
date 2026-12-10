import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "Comix"
    versionCode = 40
    contentWarning = ContentWarning.MIXED
    libVersion = "1.6"

    source {
        lang = "en"
        baseUrl {
            mirrors(
                "https://comix.li",
                "https://comix.st",
                "https://comix.ws",
            )
        }
    }

    deeplink {
        host("comix.li")
        host("www.comix.li")
        host("comix.st")
        host("www.comix.st")
        host("comix.to")
        host("www.comix.to")
        host("comix.ws")
        host("www.comix.ws")
        path("/title/..*")
    }
}
