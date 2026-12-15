import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "MangaDex"
    versionCode = 2
    contentWarning = ContentWarning.MIXED
    libVersion = "1.6"

    source {
        lang = "en"
        baseUrl = "https://mangadex.org"
    }

    source {
        lang = "pt-BR"
        baseUrl = "https://mangadex.org"
    }

    source {
        lang = "all"
        baseUrl = "https://mangadex.org"
    }
}
