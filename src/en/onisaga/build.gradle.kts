import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "OniSaga"
    versionCode = 6
    contentWarning = ContentWarning.MIXED
    libVersion = "1.6"

    source {
        lang = "en"
        baseUrl = "https://onisaga.com"
    }

    deeplink {
        host("onisaga.com")
        path("/title/..*")
        path("/read/..*")
    }
}

dependencies {
    implementation(project(":lib:webviewfetch"))
}
