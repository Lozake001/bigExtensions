package io.github.keiyoushi.gradle.api.dsl

import io.github.keiyoushi.gradle.internal.BaseUrl
import io.github.keiyoushi.gradle.internal.BaseUrl.Mirror

class BaseUrlConfig {
    private val mirrors = mutableListOf<Mirror>()
    private var custom: BaseUrl.Custom? = null

    fun mirrors(vararg urls: String) {
        require(urls.isNotEmpty()) { "baseUrl { mirrors(...) } needs at least one url" }
        urls.mapTo(mirrors) { Mirror(it) }
    }

    fun mirrors(vararg labeled: Pair<String, String>) {
        require(labeled.isNotEmpty()) { "baseUrl { mirrors(...) } needs at least one url" }
        labeled.mapTo(mirrors) { (label, url) -> Mirror(url, label) }
    }

    fun custom(defaultUrl: String) {
        custom = BaseUrl.Custom(defaultUrl)
    }

    internal fun build(): BaseUrl {
        check(!(mirrors.isNotEmpty() && custom != null)) {
            "source { baseUrl { } }: use mirrors(...) or custom(...), not both"
        }
        return custom
            ?: mirrors.takeIf { it.isNotEmpty() }?.let { BaseUrl.Mirrors(it.toList()) }
            ?: error("source { baseUrl { } } is empty — call mirrors(...) or custom(...)")
    }
}
