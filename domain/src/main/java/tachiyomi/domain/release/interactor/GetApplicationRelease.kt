package tachiyomi.domain.release.interactor

import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

class GetApplicationRelease(
    private val service: ReleaseService,
) {
    suspend fun await(arguments: Arguments): Result {
        val release = service.latest(arguments) ?: return Result.NoNewUpdate

        // Check if latest version is different from current version
        val isNewVersion = isNewVersion(
            arguments.versionName,
            release.version,
        )
        return when {
            isNewVersion -> Result.NewUpdate(release)
            else -> Result.NoNewUpdate
        }
    }

    /** The first part that differs decides, and a missing part counts as 0. */
    private fun isNewVersion(versionName: String, versionTag: String): Boolean {
        val oldParts = getParts(versionName)
        val newParts = getParts(versionTag)
        for (i in 0 until maxOf(oldParts.size, newParts.size)) {
            val difference = newParts.getOrElse(i) { 0 } - oldParts.getOrElse(i) { 0 }
            if (difference != 0) return difference > 0
        }
        return false
    }

    // Debug builds have a suffix like in "1.1.1-2045"
    private fun getParts(version: String): List<Int> {
        return version.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    }

    data class Arguments(
        val versionName: String,
        val repository: String,
    )

    sealed interface Result {
        data class NewUpdate(val release: Release) : Result
        data object NoNewUpdate : Result
        data object OsTooOld : Result
    }
}
