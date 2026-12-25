package tachiyomi.data.release

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.interceptor.rateLimitExempt
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

class ReleaseServiceImpl(
    private val networkService: NetworkHelper,
) : ReleaseService {

    override suspend fun latest(arguments: GetApplicationRelease.Arguments): Release? {
        // GitHub isn't a novel/manga source - exempt it same as the sibling
        // AppUpdateDownloadJob (which downloads the APK this check points to).
        val readme = networkService.client.rateLimitExempt()
            .newCall(GET("https://raw.githubusercontent.com/${arguments.repository}/main/README.md"))
            .awaitSuccess()
            .body.string()

        return parseReadme(readme, arguments.repository)
    }
}

private val VERSION_LINE = """^- \*\*([\d.]+)\*\*, [^:\n]+: (.+) \[App\]\(([^)\s]+)\)""".toRegex(RegexOption.MULTILINE)

/** The README lists the newest version first. Only one with an app to download from [repository] counts. */
fun parseReadme(readme: String, repository: String): Release? {
    val (version, info, downloadLink) = VERSION_LINE.findAll(readme)
        .map { it.destructured }
        .firstOrNull { (_, _, link) -> isDownloadFrom(repository, link) }
        ?: return null

    return Release(
        version = version,
        info = info.replaceFirstChar { it.uppercase() },
        releaseLink = "https://github.com/$repository#versions",
        downloadLink = downloadLink,
    )
}

/** Reads the [link] the way the download does, because a `..` in it could lead to the repository of somebody else. */
fun isDownloadFrom(repository: String, link: String): Boolean {
    val url = link.toHttpUrlOrNull() ?: return false
    return url.isHttps && url.host == "github.com" && url.port == 443 && url.encodedPath.startsWith("/$repository/")
}
