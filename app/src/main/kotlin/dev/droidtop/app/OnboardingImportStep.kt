package dev.droidtop.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.droidtop.app.settings.DroidtopWideSettings
import dev.droidtop.app.ui.SelectableRow

/** The existing transfer and file restore mechanisms, reached without completing onboarding.
 * This is the same focus-aware scaffold as the mode question, not a second input pipeline.
 */
@Composable
internal fun OnboardingImportStep(
    picked: Boolean,
    busy: Boolean,
    result: DroidtopWideSettings.RestoreResult?,
    onBack: () -> Unit,
    onTransfer: () -> Unit,
    onPick: () -> Unit,
    onRestore: () -> Unit,
) {
    OnboardingScaffold(
        title = stringResource(R.string.onboarding_import_title),
        body = null,
        progress = null,
        onBack = if (busy || result?.success == true) null else onBack,
        primary = when {
            busy -> null
            result != null -> StepAction(stringResource(R.string.onboarding_done), onClick = onBack)
            picked -> StepAction(stringResource(R.string.onboarding_restore), onClick = onRestore)
            else -> null
        },
        focusContentFirst = !picked && result == null && !busy,
        selectHint = !busy,
        backHint = !busy && result?.success != true,
    ) {
        when {
            busy -> StepNote(stringResource(R.string.onboarding_import_working))
            result != null -> {
                StepNote(result.message)
                if (result.success) StepNote(stringResource(R.string.onboarding_import_restart_setup))
            }
            picked -> StepNote(stringResource(R.string.onboarding_import_confirm))
            else -> {
                SelectableRow(
                    title = stringResource(R.string.onboarding_import_installation),
                    supporting = stringResource(R.string.onboarding_import_installation_summary),
                    onClick = onTransfer,
                )
                SelectableRow(
                    title = stringResource(R.string.onboarding_import_file),
                    supporting = stringResource(R.string.onboarding_import_file_summary),
                    onClick = onPick,
                )
            }
        }
    }
}
