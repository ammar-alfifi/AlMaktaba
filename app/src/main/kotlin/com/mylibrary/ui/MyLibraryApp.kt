package com.mylibrary.ui

import android.app.Activity
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mylibrary.AppEffect
import com.mylibrary.AppIntent
import com.mylibrary.AppUiState
import com.mylibrary.AppViewModel
import com.mylibrary.R
import com.mylibrary.core.domain.model.AppLanguage
import com.mylibrary.core.ui.component.MyLibraryScaffold
import com.mylibrary.core.ui.component.TopLevelDestination
import com.mylibrary.core.ui.theme.MyLibraryTheme
import com.mylibrary.feature.library.BookDetailsRoute
import com.mylibrary.feature.library.BookDetailsViewModel
import com.mylibrary.feature.library.LibraryRoute
import com.mylibrary.feature.reader.ReaderRoute
import com.mylibrary.feature.search.SearchRoute
import com.mylibrary.feature.settings.ColorSetupRoute
import com.mylibrary.feature.settings.SettingsRoute
import com.mylibrary.ui.navigation.Routes

/**
 * The root of every MyLibrary screen.
 *
 * Two things are established here for the whole tree, and nowhere else:
 *
 *  1. **Language.** The context handed to Compose is scoped to the user's chosen language, so
 *     `stringResource` and `LocalLayoutDirection` resolve against it. Applying this once at the
 *     root is what makes an in-app language change take effect everywhere without restarting.
 *  2. **Theme.** Material 3 colour scheme and typography, with the reading-direction-aware type
 *     scale chosen from the layout direction established in step 1 — which is why the theme is
 *     applied *inside* the locale override and not outside it.
 */
@Composable
fun MyLibraryApp(viewModel: AppViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Tell the platform when the app is genuinely usable, not merely when the first frame is up.
    //
    // `timeToFullDisplayMs` is the startup number that includes loading the persisted settings and
    // composing the shelf; without this call the platform only knows about the first frame, and the
    // macrobenchmark's `StartupTimingMetric` has no full-display time to report. It is a no-op for
    // the user — the system uses it for logs and for the benchmark — and it is called once, when
    // the settings flow has produced its first value.
    val activity = LocalContext.current as? Activity
    LaunchedEffect(state.isReady) {
        if (state.isReady) activity?.reportFullyDrawn()
    }

    // Waiting for the persisted settings avoids painting the default theme and then immediately
    // repainting the user's — with a dark theme that flash is a white screen on every cold start.
    if (!state.isReady) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    MyLibraryLocalized(state.settings.language) {
        MyLibraryTheme(settings = state.settings) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    // Exposes every `testTag` in the tree as an Android resource id, which is the
                    // only way UiAutomator can find a node in a minified release build: Compose's
                    // own test tags are not resource ids, and R8 has renamed everything else.
                    // The performance harness depends on this; it has no effect on the UI.
                    .semantics { testTagsAsResourceId = true },
                color = MaterialTheme.colorScheme.background,
            ) {
                // **A first launch asks about colours before it shows a shelf.**
                //
                // Outside the navigation graph rather than a start destination, because it has no
                // back stack to belong to: there is nowhere behind it, and a back gesture during a
                // first run should not be able to close the app's only screen. Once answered, the
                // same screen is an ordinary route reached from Settings — one implementation, two
                // ways in, which is what keeps a "welcome" from drifting away from the setting it
                // was welcoming the reader to.
                // The screen records its own answer through the settings store, which is what makes
                // this branch flip without anything here having to know that it did.
                if (state.settings.setupComplete) {
                    MyLibraryNavHost(
                        viewModel = viewModel,
                        externalBookId = state.externalBookId,
                        openSearchRequested = state.openSearchRequested,
                    )
                } else {
                    ColorSetupRoute(onDone = {})
                }
            }
        }
    }
}

/**
 * Provides the chosen language to the whole composition.
 *
 * **`LocalContext` is deliberately not overridden, and must not be.** It is tempting — the localized
 * context is right there — but `createConfigurationContext` returns a plain `ContextImpl`, not the
 * hosting Activity, and `hiltViewModel()` reads `LocalContext` to build its
 * `HiltViewModelFactory`, which requires an Activity context and throws
 * `IllegalStateException: Expected an activity context…` otherwise. Swapping it crashes the app on
 * the first screen that creates a ViewModel.
 *
 * Localising through the two locals that actually matter avoids that entirely:
 *
 *  - `LocalResources` is what `stringResource` resolves against, so this is the localisation lever;
 *  - `LocalConfiguration` carries the chosen locale for anything that inspects it directly;
 *  - `LocalLayoutDirection` is what flips the layout for Arabic.
 *
 * The Activity context therefore stays in place for everything that genuinely needs it — Hilt's
 * ViewModel factory, the `ContentResolver` behind the document picker — while every string and
 * every layout direction still follows the user's choice.
 */
@Composable
private fun MyLibraryLocalized(language: AppLanguage, content: @Composable () -> Unit) {
    val baseContext = LocalContext.current
    val localizedContext = remember(baseContext, language) { baseContext.withAppLanguage(language) }

    CompositionLocalProvider(
        LocalResources provides localizedContext.resources,
        LocalConfiguration provides localizedContext.resources.configuration,
        LocalLayoutDirection provides localizedContext.resources.configuration.toComposeLayoutDirection(),
        content = content,
    )
}

@Composable
private fun MyLibraryNavHost(
    viewModel: AppViewModel,
    externalBookId: Long?,
    openSearchRequested: Boolean,
    navController: NavHostController = rememberNavController(),
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // A file handed over by another app has been imported; now it is opened. Handled here rather
    // than in [MyLibraryApp] because only the host owns the NavController — and inside the setup
    // branch a pending book simply waits, because there is no back stack to open it onto yet.
    LaunchedEffect(externalBookId) {
        if (externalBookId != null) {
            navController.navigate(Routes.reader(externalBookId)) {
                launchSingleTop = true
            }
            viewModel.onIntent(AppIntent.ExternalBookConsumed)
        }
    }

    // A launcher shortcut's search request, consumed the same way a handed-over book is: the host
    // owns the NavController, so it navigates and then tells the ViewModel the request is done.
    LaunchedEffect(openSearchRequested) {
        if (openSearchRequested) {
            navController.navigateTopLevel(Routes.SEARCH)
            viewModel.onIntent(AppIntent.SearchRequestConsumed)
        }
    }

    // The failure side of the same road: the file the system sent could not be added. Shown at
    // the shell level because there is no screen to own it — the intent may have landed anywhere.
    val snackbarHostState = remember { SnackbarHostState() }
    val openFailedMessage = stringResource(R.string.app_open_file_failed)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            if (effect is AppEffect.ExternalImportFailed) {
                snackbarHostState.showSnackbar(openFailedMessage)
            }
        }
    }

    MyLibraryScaffold(
        // An empty list on non-top-level routes is what removes the navigation bar for the reader.
        destinations = if (Routes.isTopLevel(currentRoute)) TopLevelDestinations else emptyList(),
        currentRoute = currentRoute,
        onNavigate = { route -> navController.navigateTopLevel(route) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        // The rail is the only place the app's name appears on a wide window: a bottom bar names
        // itself by being at the bottom of a phone, where a rail is a column of three icons with
        // nothing saying whose they are.
        railHeader = {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        },
    ) { contentModifier ->
        NavHost(
            navController = navController,
            startDestination = Routes.LIBRARY,
            modifier = contentModifier,
            // **Navigation is a cross-fade, and switching tabs is not a navigation.**
            //
            // The library's default is a 700 ms fade, which is slow enough to read as the app
            // thinking rather than moving — and it animates two whole screens at once. A short fade
            // keeps a screen change legible without the wait.
            //
            // A top-level tab is a different case: the bar is already on screen and the content is
            // swapped *in place*, so animating it is what makes a tab feel sluggish rather than
            // instant. Switching between two of them therefore does not animate at all, which is
            // what Material 3 asks for and what every platform app does. The reader keeps its own
            // transitions — it overrides these — so a book still rises into place.
            enterTransition = {
                if (isTopLevelSwap(initialState, targetState)) {
                    EnterTransition.None
                } else {
                    fadeIn(tween(NAV_TRANSITION_MS))
                }
            },
            exitTransition = {
                if (isTopLevelSwap(initialState, targetState)) {
                    ExitTransition.None
                } else {
                    fadeOut(tween(NAV_TRANSITION_MS))
                }
            },
            popEnterTransition = {
                if (isTopLevelSwap(initialState, targetState)) {
                    EnterTransition.None
                } else {
                    fadeIn(tween(NAV_TRANSITION_MS))
                }
            },
            popExitTransition = {
                if (isTopLevelSwap(initialState, targetState)) {
                    ExitTransition.None
                } else {
                    fadeOut(tween(NAV_TRANSITION_MS))
                }
            },
        ) {
            composable(Routes.LIBRARY) {
                LibraryRoute(
                    onOpenBook = { bookId -> navController.navigate(Routes.reader(bookId)) },
                    onOpenDetails = { bookId -> navController.navigate(Routes.bookDetails(bookId)) },
                )
            }

            composable(Routes.SEARCH) {
                SearchRoute(
                    onOpenBook = { bookId -> navController.navigate(Routes.reader(bookId)) },
                    // A search hit is not "open the book wherever I left it" — the reader tapped a
                    // specific result. Without this the route falls back to the plain open above,
                    // which is the bug this argument exists to fix.
                    onOpenLocation = { bookId, locator ->
                        navController.navigate(Routes.reader(bookId, locator))
                    },
                )
            }

            composable(Routes.SETTINGS) {
                SettingsRoute(
                    onOpenColorSetup = { navController.navigate(Routes.COLOR_SETUP) },
                )
            }

            // The same screen a first launch shows, reached the ordinary way. Not a top-level
            // destination, so the shell renders it without a navigation bar and it manages its own
            // back gesture like the reader and the book details page do.
            composable(Routes.COLOR_SETUP) {
                ColorSetupRoute(onDone = { navController.popBackStack() })
            }

            composable(
                route = Routes.BOOK_DETAILS,
                arguments = listOf(navArgument(Routes.BOOK_ID_ARG) { type = NavType.LongType }),
            ) {
                BookDetailsRoute(
                    onOpenReader = { bookId -> navController.navigate(Routes.reader(bookId)) },
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.READER,
                arguments = listOf(
                    navArgument(Routes.BOOK_ID_ARG) { type = NavType.LongType },
                    navArgument(Routes.LOCATOR_ARG) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
                // Opening a book rises into it rather than cutting to it: a page arriving at its
                // final size from slightly smaller is what makes the transition read as the book
                // opening rather than as a screen replacing another. Short, and deliberately not a
                // setting — there is nothing here a reader would want to configure.
                enterTransition = {
                    fadeIn(tween(OPENING_MS)) + scaleIn(
                        initialScale = BOOK_OPENING_SCALE,
                        animationSpec = tween(OPENING_MS, easing = FastOutSlowInEasing),
                    )
                },
                exitTransition = { fadeOut(tween(CLOSING_MS)) },
                popEnterTransition = { fadeIn(tween(CLOSING_MS)) },
                popExitTransition = {
                    fadeOut(tween(CLOSING_MS)) + scaleOut(
                        targetScale = BOOK_OPENING_SCALE,
                        animationSpec = tween(CLOSING_MS, easing = FastOutSlowInEasing),
                    )
                },
            ) {
                ReaderRoute(
                    onBack = { navController.popBackStack() },
                    // Moving on to the next volume of a series replaces the reader rather than
                    // stacking one book on the last. Each reader entry holds an open decoder — a
                    // pdfium document, an open archive — and a reader working through ten volumes
                    // would otherwise leave ten of them resident; the reader's own page cache is
                    // bounded in bytes precisely because that is the resource that runs out first.
                    // Back therefore returns to the shelf, which is where the reader came from.
                    onOpenBook = { bookId ->
                        navController.navigate(Routes.readerAtStart(bookId)) {
                            popUpTo(Routes.READER) { inclusive = true }
                        }
                    },
                )
            }
        }
    }
}

/**
 * Switching between top-level destinations.
 *
 * `saveState`/`restoreState` keep each tab's scroll position and, in the library's case, its
 * filters — switching to Settings and back must not scroll the shelf to the top. `popUpTo` the
 * start destination stops the back stack growing by one entry per tab tap.
 */
private fun NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** How long a book takes to open and to close, in milliseconds. */
private const val OPENING_MS = 260
private const val CLOSING_MS = 200

/**
 * How long an ordinary screen change cross-fades for, in milliseconds.
 *
 * Short on purpose: the default is 700 ms, which reads as hesitation, and it holds two full screens
 * composed for the whole of it. A tab switch does not use it at all — see [isTopLevelSwap].
 */
private const val NAV_TRANSITION_MS = 200

/** How much smaller the page is at the start of the opening transition. */
private const val BOOK_OPENING_SCALE = 0.92f

/**
 * True when this navigation is a move between two top-level destinations — a tab tap.
 *
 * Those are not screen changes to animate: the navigation bar stays put and only the content beside
 * or above it is swapped, so a cross-fade there is the animation of a thing that did not move. The
 * reader and the book details page are not top-level, and the reader overrides these transitions
 * anyway.
 */
private fun isTopLevelSwap(initial: NavBackStackEntry, target: NavBackStackEntry): Boolean =
    Routes.isTopLevel(initial.destination.route) && Routes.isTopLevel(target.destination.route)

/** The three destinations in the navigation bar and rail. */
private val TopLevelDestinations: List<TopLevelDestination> = listOf(
        TopLevelDestination(
            route = Routes.LIBRARY,
            labelResId = R.string.nav_library,
            selectedIcon = Icons.AutoMirrored.Filled.MenuBook,
            unselectedIcon = Icons.AutoMirrored.Outlined.MenuBook,
        ),
        TopLevelDestination(
            route = Routes.SEARCH,
            labelResId = R.string.nav_search,
            selectedIcon = Icons.Filled.Search,
            unselectedIcon = Icons.Outlined.Search,
        ),
        TopLevelDestination(
            route = Routes.SETTINGS,
            labelResId = R.string.nav_settings,
            selectedIcon = Icons.Filled.Settings,
            unselectedIcon = Icons.Outlined.Settings,
        ),
    )

/** Re-exported so the navigation argument key has a single definition. */
internal const val BOOK_ID_ARGUMENT = BookDetailsViewModel.ARG_BOOK_ID
