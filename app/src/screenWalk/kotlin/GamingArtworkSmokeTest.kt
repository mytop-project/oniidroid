package dev.droidtop.shell.gamepad

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createComposeRule
import coil3.compose.AsyncImage
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryEntryKind
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A local image through the same Coil Android decoder as game cards, in its own JVM. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34], qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
@OptIn(ExperimentalRoborazziApi::class)
class GamingArtworkSmokeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun localArtworkDecoder() {
        val output = File("build/screen-walk/artwork-smoke").apply { mkdirs() }
        val stages = File(output, "stages.txt")
        stages.writeText("fixture starting\n")
        fun stage(message: String) = stages.appendText("$message\n")
        val context = RuntimeEnvironment.getApplication()
        val entry = AndroidScreenWalkFixtures.artwork(context, listOf(
            LibraryEntry("folder:art-fixture", "Artwork fixture", LibraryEntryKind.WINE_PROFILE),
        )).single()
        val path = requireNotNull(entry.artworkUri)
        check(File(path).isFile)
        stage("local PNG ready")
        val showArt = mutableStateOf(false)
        val decoded = AtomicReference<String?>(null)
        GamingTheme.setAppearance(false)
        compose.setContent {
            GamingTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        if (showArt.value) {
                            AsyncImage(
                                model = path,
                                contentDescription = "Synthetic local artwork",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                                onSuccess = { decoded.set("success") },
                                onError = { decoded.set("error: " + it.result.throwable.javaClass.simpleName) },
                            )
                        } else Text("Native graphics warmup")
                    }
                }
            }
        }
        compose.waitForIdle()
        stage("no-art Compose frame ready")
        captureScreenRoboImage(File(output, "before-decode.png"))
        stage("native graphics warmup captured")
        compose.runOnIdle { showArt.value = true }
        stage("local image decode requested")
        compose.waitUntil(15000) { decoded.get() != null }
        val result = requireNotNull(decoded.get())
        stage("local decoder $result")
        check(result == "success") { result }
        compose.waitForIdle()
        captureScreenRoboImage(File(output, "decoded-art.png"))
        stage("actual decoded artwork captured")
    }
}
