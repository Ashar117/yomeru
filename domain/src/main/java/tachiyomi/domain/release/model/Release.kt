package tachiyomi.domain.release.model

import java.io.Serializable

/**
 * Contains information about the latest release.
 */
data class Release(
    val version: String,
    val info: String,
    val releaseLink: String,
    val downloadLink: String,
) : Serializable
