package app.storywire.player

import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.player.catalog.BookView
import app.storywire.player.ui.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryNavigationTest {
    @Test
    fun authorAndSeriesLinksPreserveNamesWithReservedCharacters() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val controller = NavHostController(instrumentation.targetContext)
            controller.navigatorProvider.addNavigator(ComposeNavigator())
            controller.graph = controller.createGraph(startDestination = Routes.LIBRARY) {
                composable(Routes.LIBRARY) {}
                composable(Routes.libraryRoute(BookView.AUTHORS)) {}
                composable(Routes.libraryRoute(BookView.SERIES)) {}
            }
            for (view in listOf(BookView.AUTHORS, BookView.SERIES)) {
                val name = "A/B & Zoë + 50% #1?"
                controller.navigate(Routes.group(view, name))
                assertEquals(Routes.libraryRoute(view), controller.currentDestination?.route)
                assertEquals(name, controller.currentBackStackEntry?.arguments?.getString("group"))
            }
        }
    }
}
