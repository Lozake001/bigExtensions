import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "YuukoMangas"
    versionCode = 1
    contentWarning = ContentWarning.MIXED
    libVersion = "1.6"

    source {
        lang = "pt-BR"
        baseUrl = "https://yuukomangas.com"
    }

    source {
        lang = "en"
        baseUrl = "https://yuukomangas.com"
    }

    deeplink {
        path("/pt-br/manga/..*")
        path("/pt-br/chapter/..*")
        path("/en/manga/..*")
        path("/en/chapter/..*")
    }
}
