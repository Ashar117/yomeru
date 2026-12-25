package eu.kanade.presentation.more.onboarding

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import eu.kanade.tachiyomi.R
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.InfoScreen

/** The only page of the first start. Nothing on it has to be done. */
@Composable
internal fun OnboardingScreen(
    onComplete: () -> Unit,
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
        Card(modifier = cardModifier) { SignInRows() }
        Text(
            text = stringResource(TDMR.strings.guide_start),
            style = MaterialTheme.typography.titleMedium,
        )
        Card(modifier = cardModifier) {
            guides.FirstRows()
            GuideRow(
                icon = Icons.Outlined.SettingsBackupRestore,
                title = stringResource(TDMR.strings.guide_before),
                summary = stringResource(TDMR.strings.guide_before_summary),
                onClick = onRestoreBackup,
            )
        }
    }
}
