package tachiyomi.data.release

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.interceptor.rateLimitExempt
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

/** The README lists the newest version first. Only one with an app to download from [repository] counts. */
fun parseReadme(readme: String, repository: String): Release? {
    val page = "https://github.com/$repository"
    val line = """^- \*\*([\d.]+)\*\*, [^:\n]+: (.+) \[App\]\((${Regex.escape(page)}/[^)\s]+)\)"""
        .toRegex(RegexOption.MULTILINE)
    val (version, info, downloadLink) = line.find(readme)?.destructured ?: return null

    return Release(
        version = version,
        info = info.replaceFirstChar { it.uppercase() },
        releaseLink = "$page#versions",
        downloadLink = downloadLink,
    )
}
