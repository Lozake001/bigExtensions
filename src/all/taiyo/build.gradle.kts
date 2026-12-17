import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "Taiyō"
    versionCode = 1
    contentWarning = ContentWarning.MIXED
    libVersion = "1.6"

    source {
        lang = "pt-BR"
        baseUrl = "https://taiyo.moe"
    }

    source {
        lang = "all"
        baseUrl = "https://taiyo.moe"
    }

    deeplink {
        path("/media/..*")
        path("/chapters/..*")
    }
}
