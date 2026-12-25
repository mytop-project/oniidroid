package dev.droidtop.app

import androidx.compose.ui.res.stringResource
import dev.droidtop.shell.gamepad.groundBackground
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import dev.droidtop.shell.gamepad.input.GamepadAction
import dev.droidtop.shell.gamepad.input.HintBinding
import dev.droidtop.shell.gamepad.input.HintRow
import dev.droidtop.shell.gamepad.input.ownPadButtons
import dev.droidtop.shell.gamepad.theme.ThemeBrowserScreen
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import dev.droidtop.app.ui.PadButton
import dev.droidtop.app.ui.SelectableRow
import dev.droidtop.library.GamesRootReport
import dev.droidtop.library.consoles.EsDeFolderStructure
import dev.droidtop.library.settings.Mode
import dev.droidtop.library.settings.Modes
import dev.droidtop.library.theme.ThemeAssets
import dev.droidtop.library.theme.ThemeDownloader
import dev.droidtop.library.theme.ThemeOffer
import dev.droidtop.library.theme.ThemePrefs as LibraryThemePrefs
import dev.droidtop.runtime.BundledImageRepositories
import dev.droidtop.runtime.CompositorProvisioning
import dev.droidtop.runtime.KnownImageRepository
import dev.droidtop.runtime.linux.root.DroidSpacesRuntime
import dev.droidtop.shell.gamepad.MenuTokens
import dev.droidtop.shell.gamepad.Measure
import dev.droidtop.shell.gamepad.Space
import dev.droidtop.shell.gamepad.TypeRole
import dev.droidtop.shell.gamepad.currentShellWindow
import dev.droidtop.library.controller.FaceLayout
import dev.droidtop.library.controller.FacePosition
import dev.droidtop.library.controller.FaceRole
import dev.droidtop.shell.gamepad.input.ControllerLayouts
import dev.droidtop.shell.gamepad.input.GamepadKeyMap
import dev.droidtop.shell.gamepad.theme.ThemeSystemPreview
import dev.droidtop.shell.standard.BackButtonMenu
import dev.droidtop.shell.standard.HomeRolePrefs
import dev.droidtop.shell.standard.HomeRolePrefs.HomeImplementation
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The device's actual check and the choices it can offer. */
internal data class DesktopSetupAssessment(
    val state: DesktopSetupState,
    val message: String,
    val repositories: List<KnownImageRepository> = emptyList(),
    val selectedId: String? = null,
)

internal suspend fun checkDesktopSetup(context: Context): DesktopSetupAssessment = withContext(Dispatchers.IO) {
    try {
        val repositories = CompositorProvisioning.desktopChoices(BundledImageRepositories.load(context).repositories)
        val selectedId = DesktopSetupPrefs.preferredPrimaryImageId(context)
            ?.takeIf { id -> repositories.any { it.id == id } }
        val runtime = ContainerRuntimeFactory.select(context)
        val result = runtime.checkSystemRequirements()
        if (!result.succeeded) {
            android.util.Log.w("Onboarding", "Desktop check failed: ${result.stderr.ifBlank { result.stdout }.trim()}")
        }
        DesktopSetupAssessment(
            if (result.succeeded) DesktopSetupState.AVAILABLE else DesktopSetupState.UNAVAILABLE,
            desktopCheckMessage(result.succeeded, rooted = runtime is DroidSpacesRuntime, error = result.stderr),
            repositories,
            selectedId,
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        android.util.Log.w("Onboarding", "Desktop check failed", error)
        DesktopSetupAssessment(DesktopSetupState.UNAVAILABLE, desktopCheckMessage(false, false, ""))
    }
}

@Composable
internal fun DesktopSetupStep(
    progress: StepProgress?,
    onBack: (() -> Unit)?,
    primaryMode: Mode,
    isReEntry: Boolean,
    onState: (DesktopSetupState) -> Unit,
    onContinue: (imageChosen: Boolean) -> Unit,
    probe: suspend (Context) -> DesktopSetupAssessment = ::checkDesktopSetup,
) {
    val context = LocalContext.current
    var assessment by remember { mutableStateOf<DesktopSetupAssessment?>(null) }
    var selectedId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        // An asynchronous probe can outlive several input events. No answer
        // or forward action exists until a result actually arrives.
        onState(DesktopSetupState.PENDING)
        val result = probe(context)
        selectedId = result.selectedId
        assessment = result
        DesktopSetupPrefs.setCantRunReason(context, result.message.takeIf { !result.state.canRun })
        onState(result.state)
    }

    val state = assessment?.state ?: DesktopSetupState.PENDING
    val capable = state.canRun
    val forward = desktopForward(state, primaryMode, isReEntry)
    OnboardingScaffold(
        title = stringResource(R.string.onboarding_desktop_setup),
        body = if (capable) stringResource(R.string.onboarding_choose_linux_system) else null,
        progress = progress,
        onBack = onBack,
        selectHint = forward != null,
        primary = forward?.let { action ->
            StepAction(
                label = when {
                    action == DesktopForward.CHOOSE_PRIMARY -> stringResource(R.string.onboarding_choose_another_mode)
                    !capable -> stringResource(R.string.onboarding_continue_without_desktop)
                    else -> onboardingForwardLabel(reEntry = false, answered = selectedId != null)
                },
            ) {
                if (capable && selectedId != null) {
                    DesktopSetupPrefs.setPreferredPrimaryImageId(context, selectedId)
                }
                onContinue(capable && selectedId != null)
            }
        },
    ) {
        val result = assessment
        if (result == null) StepNote(stringResource(R.string.onboarding_desktop_checking))
        else StepNote(result.message, accent = capable)

        if (capable) {
            StepSectionLabel(stringResource(R.string.onboarding_linux_systems))
            assessment?.repositories.orEmpty().forEach { repo ->
                SelectableRow(
                    title = desktopChoiceName(repo.os, repo.desktopEnvironment),
                    supporting = desktopChoiceValue(recommended = repo.recommended, official = repo.officialSource),
                    selected = repo.id == selectedId,
                    onClick = { selectedId = repo.id },
                )
            }
        }
    }
}

/**
 * A Linux system's name in Desktop setup, in plain words ("Alpine Linux with the Sway desktop"), not the catalog's
 * ids ("alpine with sway"; UI review 2026-12-11, item 19). An id with no name here is shown capitalised. Pure.
 */
internal fun desktopChoiceName(os: String, desktopEnvironment: String?): String {
    val system = when (os) {
        "alpine" -> "Alpine Linux"
        "debian" -> "Debian"
        "ubuntu" -> "Ubuntu"
        "fedora" -> "Fedora"
        else -> os.replaceFirstChar { it.uppercaseChar() }
    }
    val desktop = when (desktopEnvironment) {
        null -> return system
        // labwc writes its own name in lower case.
        "labwc" -> "labwc"
        "sway" -> "Sway"
        else -> desktopEnvironment.replaceFirstChar { it.uppercaseChar() }
    }
    return "$system with the $desktop desktop"
}

/** A Linux system's value in Desktop setup: "Recommended" on the catalog's one pick, then where it comes from. Pure. */
internal fun desktopChoiceValue(recommended: Boolean, official: Boolean): String {
    val source = if (official) "Official" else "Community build"
    return if (recommended) "Recommended · $source" else source
}
