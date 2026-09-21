package com.github.jayteealao.crumbs

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guards navigation back-stack restoration across an activity recreation (a theme
 * change, a rotation, a fold or unfold) on this dependency set.
 *
 * The graph under test mirrors [CrumbsNavHost] in route strings, argument types, and
 * the splash pop pattern (`popUpTo(SPLASHSCREEN) { inclusive = true }`), built from the
 * [Screens] enum so a route rename breaks this test at compile time. It does not compose
 * [CrumbsNavHost] itself: that host takes Hilt view models and the OAuth coordinator
 * through concrete types, and the property under guard, `rememberNavController()`
 * saving and restoring its stack through `rememberSaveable`, is the navigation
 * library's, not the host's. Destination-scoped saveable state and the entry's
 * ViewModel are asserted too, because "the search screen with its query" is what the
 * user sees survive.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NavBackStackRestorationTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController

    @Test
    fun searchDestination_survivesActivityRecreation() {
        val restorationTester = StateRestorationTester(composeTestRule)
        restorationTester.setContent {
            nav = rememberNavController()
            TestGraph(nav)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(HOME_TAG).assertIsDisplayed()

        composeTestRule.runOnIdle { nav.navigate(Screens.SEARCHSCREEN.name) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(SEARCH_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithTag(HOME_TAG).assertDoesNotExist()

        // Mutate the destination's saveable text and its ViewModel before the restore.
        composeTestRule.runOnIdle {
            searchQuerySetter?.invoke("the")
            searchCounterViewModel?.count = 3
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(SEARCH_QUERY_TAG).assertTextEquals("the")
        val counterBefore = requireNotNull(searchCounterViewModel)

        restorationTester.emulateSavedInstanceStateRestore()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SEARCH_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithTag(HOME_TAG).assertDoesNotExist()
        composeTestRule.onNodeWithTag(SEARCH_QUERY_TAG).assertTextEquals("the")
        composeTestRule.runOnIdle {
            assertEquals(3, requireNotNull(searchCounterViewModel).count)
            assertTrue(
                "the search entry must keep its ViewModel across the restore",
                counterBefore === searchCounterViewModel,
            )
            assertEquals(
                "${Screens.HOMESCREEN.name}/{refreshed}",
                nav.previousBackStackEntry?.destination?.route,
            )
            // Exactly two entries are on the restored stack: search over home. The
            // splash entry was popped inclusively and must not come back. Popping the
            // last entry returns false because no destination is left to navigate to
            // (navigation-runtime 2.5.3, NavController.popBackStack ->
            // dispatchOnDestinationChanged returns lastBackStackEntry != null).
            assertTrue(nav.popBackStack())
            assertEquals("${Screens.HOMESCREEN.name}/{refreshed}", nav.currentDestination?.route)
            assertFalse(nav.popBackStack())
            assertEquals(null, nav.currentBackStackEntry)
        }
    }

    @Test
    fun threadDetailWithArgument_survivesActivityRecreation() {
        val restorationTester = StateRestorationTester(composeTestRule)
        restorationTester.setContent {
            nav = rememberNavController()
            TestGraph(nav)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(HOME_TAG).assertIsDisplayed()

        composeTestRule.runOnIdle { nav.navigate("${Screens.THREADDETAIL.name}?bookmarkId=t-1") }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(THREAD_TAG).assertTextEquals("t-1")

        restorationTester.emulateSavedInstanceStateRestore()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(THREAD_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithTag(THREAD_TAG).assertTextEquals("t-1")
        composeTestRule.onNodeWithTag(HOME_TAG).assertDoesNotExist()
        composeTestRule.runOnIdle {
            assertEquals(
                "${Screens.HOMESCREEN.name}/{refreshed}",
                nav.previousBackStackEntry?.destination?.route,
            )
        }
    }

    // Test-only seams for reaching into the search destination from the test body.
    private var searchQuerySetter: ((String) -> Unit)? = null
    private var searchCounterViewModel: CounterViewModel? = null

    class CounterViewModel : ViewModel() {
        var count: Int = 0
    }

    @Composable
    private fun TestGraph(nav: NavHostController) {
        NavHost(navController = nav, startDestination = Screens.SPLASHSCREEN.name) {
            composable(Screens.SPLASHSCREEN.name) {
                // Same pop pattern as SplashRoute, without the delay or the auth read.
                LaunchedEffect(Unit) {
                    nav.navigate(Screens.HOMESCREEN.screenRoute(true)) {
                        popUpTo(Screens.SPLASHSCREEN.name) { inclusive = true }
                    }
                }
                Text("splash", Modifier.testTag(SPLASH_TAG))
            }
            composable(
                "${Screens.HOMESCREEN.name}/{refreshed}",
                arguments = listOf(navArgument("refreshed") { type = NavType.BoolType }),
            ) {
                Text("home", Modifier.testTag(HOME_TAG))
            }
            composable(Screens.SEARCHSCREEN.name) {
                var query by rememberSaveable { mutableStateOf("") }
                val counter: CounterViewModel = viewModel()
                searchQuerySetter = { query = it }
                searchCounterViewModel = counter
                Column(Modifier.testTag(SEARCH_TAG)) {
                    Text("search")
                    Text(query, Modifier.testTag(SEARCH_QUERY_TAG))
                }
            }
            composable(
                "${Screens.THREADDETAIL.name}?bookmarkId={bookmarkId}",
                arguments =
                    listOf(
                        navArgument("bookmarkId") {
                            type = NavType.StringType
                            nullable = true
                        },
                    ),
            ) { entry ->
                Text(entry.arguments?.getString("bookmarkId").orEmpty(), Modifier.testTag(THREAD_TAG))
            }
        }
    }

    private companion object {
        const val SPLASH_TAG = "splash"
        const val HOME_TAG = "home"
        const val SEARCH_TAG = "search"
        const val SEARCH_QUERY_TAG = "search-query"
        const val THREAD_TAG = "thread"
    }
}
