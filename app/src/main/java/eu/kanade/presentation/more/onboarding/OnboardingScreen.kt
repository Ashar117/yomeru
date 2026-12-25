package eu.kanade.presentation.more.onboarding

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.R
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.InfoScreen

/**
 * The only page of the first start. Nothing on it has to be done.
 *
 * [foundDate] is when Android saved the library that it brought back from the user's Google account, or null.
 */
@Composable
internal fun OnboardingScreen(
    onComplete: () -> Unit,
    foundDate: String?,
    onRestoreFound: () -> Unit,
    onMove: () -> Unit,
    onRestoreBackup: () -> Unit,
    guides: Guides,
) {
    InfoScreen(
        icon = ImageVector.vectorResource(R.drawable.ic_mihon),
        headingText = stringResource(MR.strings.onboarding_heading),
        subtitleText = stringResource(TDMR.strings.guide_welcome),
        acceptText = stringResource(MR.strings.onboarding_action_finish),
        onAcceptClick = onComplete,
    ) {
        val cardModifier = Modifier.padding(vertical = MaterialTheme.padding.small)
        if (foundDate != null) {
            Card(
                modifier = cardModifier,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                GuideRow(
                    icon = Icons.Outlined.CloudDownload,
                    title = stringResource(TDMR.strings.guide_found),
                    summary = stringResource(TDMR.strings.guide_found_summary, foundDate),
                    onClick = onRestoreFound,
                )
            }
        }
        Card(modifier = cardModifier) { guides.FirstRows() }

        SectionTitle(TDMR.strings.guide_before)
        Card(modifier = cardModifier) {
            GuideRow(
                icon = Icons.Outlined.QrCodeScanner,
                title = stringResource(TDMR.strings.guide_old_phone),
                summary = stringResource(TDMR.strings.guide_old_phone_summary),
                onClick = onMove,
            )
            GuideRow(
                icon = Icons.Outlined.SettingsBackupRestore,
                title = stringResource(MR.strings.pref_restore_backup),
                summary = stringResource(TDMR.strings.guide_before_summary),
                onClick = onRestoreBackup,
            )
        }

        SectionTitle(TDMR.strings.guide_account)
        Text(stringResource(TDMR.strings.guide_account_summary), style = MaterialTheme.typography.bodyMedium)
        Card(modifier = cardModifier) { SignInRows() }
    }
}

@Composable
private fun SectionTitle(title: StringResource) {
    Text(
        text = stringResource(title),
        modifier = Modifier.padding(top = MaterialTheme.padding.small),
        style = MaterialTheme.typography.titleMedium,
    )
}
