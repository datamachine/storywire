package app.storywire.player.ui.records

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.player.StorywireApplication
import org.junit.Rule
import org.junit.Test

class HistoryScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun missingRecordKeepsBackActionVisibleAtLargeFontScale() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MaterialTheme {
                    HistoryScreen(
                        container = app.container,
                        recordBookId = "compose-missing-history-record",
                        onBack = {},
                    )
                }
            }
        }

        compose.waitUntil(timeoutMillis = 5_000L) {
            compose.onAllNodesWithText("This history record is no longer available.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Listening history").assertIsDisplayed()
        compose.onNodeWithText("This history record is no longer available.").assertIsDisplayed()
        compose.onNodeWithText("Back").assertIsDisplayed()
    }
}
