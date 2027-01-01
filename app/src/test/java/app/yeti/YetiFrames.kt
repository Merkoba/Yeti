package app.yeti

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.yeti.data.Settings
import app.yeti.ui.*
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the loading animation frame by frame into build/frames. Run with FRAMES=1. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-xhdpi", application = android.app.Application::class)
class YetiFrames {
    @get:Rule val rule = createComposeRule()

    @Test fun eating() {
        Assume.assumeTrue(System.getenv("FRAMES") == "1")
        val t = mutableFloatStateOf(0f)
        rule.setContent { YetiTheme(Settings()) { Box(Modifier.background(LocalPalette.current.ground).padding(16.dp)) { HungryYeti({ t.floatValue }, Modifier.size(300.dp, 150.dp)) } } }

        repeat(138) { i ->
            t.floatValue = i * 50f
            rule.onRoot().captureRoboImage("build/frames/%03d.png".format(i))
        }
    }
}
