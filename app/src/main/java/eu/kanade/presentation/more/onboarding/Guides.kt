package eu.kanade.presentation.more.onboarding

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.i18n.stringResource

/** What a new reader needs first. Each row opens the place right away and says where to find it later. */
internal class Guides(
    private val onImport: () -> Unit,
    private val onFindOnline: () -> Unit,
    private val onOpenAccount: () -> Unit,
    private val onConnectAi: () -> Unit,
) {

    /** For the first start, as short as it gets */
    @Composable
    fun FirstRows() {
        GuideRow(
            icon = Icons.Outlined.FileOpen,
            title = stringResource(TDMR.strings.guide_import),
            summary = stringResource(TDMR.strings.guide_import_short),
            onClick = onImport,
        )
        GuideRow(
            icon = Icons.Outlined.Explore,
            title = stringResource(TDMR.strings.guide_online),
            summary = stringResource(TDMR.strings.guide_online_short),
            onClick = onFindOnline,
        )
    }

    /** For the help page */
    @Composable
    fun AllRows() {
        val handler = LocalUriHandler.current

        Column {
            GuideTitle(TDMR.strings.guide_title)
            GuideRow(
                icon = Icons.Outlined.FileOpen,
                title = stringResource(TDMR.strings.guide_import),
                summary = stringResource(TDMR.strings.guide_import_summary),
                onClick = onImport,
            )
            GuideRow(
                icon = Icons.Outlined.Explore,
                title = stringResource(TDMR.strings.guide_online),
                summary = stringResource(TDMR.strings.guide_online_summary),
                onClick = onFindOnline,
            )
            GuideRow(
                icon = Icons.Outlined.CloudSync,
                title = stringResource(TDMR.strings.guide_safe),
                summary = stringResource(TDMR.strings.guide_safe_summary),
                onClick = onOpenAccount,
            )
            GuideRow(
                icon = Icons.Outlined.AutoAwesome,
                title = stringResource(TDMR.strings.guide_ai),
                summary = stringResource(TDMR.strings.guide_ai_summary),
                onClick = onConnectAi,
            )
            GuideRow(
                icon = Icons.AutoMirrored.Outlined.HelpOutline,
                title = stringResource(MR.strings.getting_started_guide),
                summary = stringResource(TDMR.strings.guide_website_summary),
                onClick = { handler.openUri(GETTING_STARTED_URL) },
            )
        }
    }
}

@Composable
private fun GuideTitle(title: StringResource) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(16.dp),
    )
}

@Composable
internal fun GuideRow(icon: ImageVector, title: String, summary: String? = null, onClick: (() -> Unit)? = null) {
    ListItem(
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        supportingContent = summary?.let { { Text(it) } },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        content = { Text(title) },
    )
}

const val GETTING_STARTED_URL = "https://github.com/Ashar117/yomeru#getting-started"

@PreviewLightDark
@Composable
private fun GuidesPreview() {
    TachiyomiPreviewTheme {
        Guides(
            onImport = {},
            onFindOnline = {},
            onOpenAccount = {},
            onConnectAi = {},
        ).AllRows()
    }
}
