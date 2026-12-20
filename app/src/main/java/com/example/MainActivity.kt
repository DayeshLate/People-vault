package com.example

import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Locale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.preferences.ThemeMode
import com.example.ui.navigation.BackupRoute
import com.example.ui.navigation.BatchCenterRoute
import com.example.ui.navigation.DocumentViewerRoute
import com.example.ui.navigation.PersonDetailRoute
import com.example.ui.navigation.PersonEditorRoute
import com.example.ui.navigation.PersonLandRecordsRoute
import com.example.ui.navigation.RecordsRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.screens.BackupScreen
import com.example.ui.screens.BatchCenterScreen
import com.example.ui.screens.DocumentViewerScreen
import com.example.ui.screens.PersonDetailScreen
import com.example.ui.screens.PersonEditorScreen
import com.example.ui.screens.PersonLandRecordsScreen
import com.example.ui.screens.RecordsListScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.RecordVaultTheme
import com.example.ui.viewmodel.VaultViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vaultViewModel: VaultViewModel = viewModel()
            val themeMode by vaultViewModel.themeMode.collectAsStateWithLifecycle()
            val appLanguage by vaultViewModel.appLanguage.collectAsStateWithLifecycle()
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            val baseContext = LocalContext.current
            val baseConfig = LocalConfiguration.current
            val localizedConfig = remember(appLanguage, baseConfig) {
                val locale = Locale(appLanguage.code)
                Configuration(baseConfig).apply {
                    setLocale(locale)
                    setLayoutDirection(locale)
                }
            }
            val localizedContext = remember(baseContext, localizedConfig) {
                val configCtx = baseContext.createConfigurationContext(localizedConfig)
                object : ContextWrapper(baseContext) {
                    override fun getResources(): Resources = configCtx.resources
                    override fun getAssets(): AssetManager = configCtx.assets
                }
            }
            LaunchedEffect(darkTheme) {
                val barStyle = if (darkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    )
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            CompositionLocalProvider(
                LocalConfiguration provides localizedConfig,
                LocalContext provides localizedContext,
            ) {
                RecordVaultTheme(darkTheme = darkTheme) {
                    RecordVaultApp(viewModel = vaultViewModel)
                }
            }
        }
    }
}

private data class TopLevelDestination(
    @StringRes val labelRes: Int,
    val route: Any,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

@Composable
fun RecordVaultApp(
    viewModel: VaultViewModel = viewModel(),
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val destinations = remember {
        listOf(
            TopLevelDestination(
                labelRes = R.string.nav_records,
                route = RecordsRoute,
                selectedIcon = Icons.Filled.Contacts,
                unselectedIcon = Icons.Outlined.Contacts,
                testTag = "nav_records",
            ),
            TopLevelDestination(
                labelRes = R.string.nav_batch,
                route = BatchCenterRoute,
                selectedIcon = Icons.Filled.AccountTree,
                unselectedIcon = Icons.Outlined.AccountTree,
                testTag = "nav_batch",
            ),
            TopLevelDestination(
                labelRes = R.string.nav_backup,
                route = BackupRoute,
                selectedIcon = Icons.Filled.Backup,
                unselectedIcon = Icons.Outlined.Backup,
                testTag = "nav_backup",
            ),
            TopLevelDestination(
                labelRes = R.string.nav_settings,
                route = SettingsRoute,
                selectedIcon = Icons.Filled.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                testTag = "nav_settings",
            ),
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isTopLevel = currentDestination == null ||
        currentDestination.hasRoute<RecordsRoute>() ||
        currentDestination.hasRoute<BatchCenterRoute>() ||
        currentDestination.hasRoute<BackupRoute>() ||
        currentDestination.hasRoute<SettingsRoute>()

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (isTopLevel && !useRail) {
                    NavigationBar(windowInsets = WindowInsets.navigationBars) {
                        destinations.forEach { dest ->
                            val selected = when (dest.route) {
                                is RecordsRoute -> currentDestination?.hasRoute<RecordsRoute>() == true
                                is BatchCenterRoute -> currentDestination?.hasRoute<BatchCenterRoute>() == true
                                is BackupRoute -> currentDestination?.hasRoute<BackupRoute>() == true
                                is SettingsRoute -> currentDestination?.hasRoute<SettingsRoute>() == true
                                else -> false
                            }
                            val label = stringResource(dest.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label,
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            ) {
                if (isTopLevel && useRail) {
                    NavigationRail {
                        destinations.forEach { dest ->
                            val selected = when (dest.route) {
                                is RecordsRoute -> currentDestination?.hasRoute<RecordsRoute>() == true
                                is BatchCenterRoute -> currentDestination?.hasRoute<BatchCenterRoute>() == true
                                is BackupRoute -> currentDestination?.hasRoute<BackupRoute>() == true
                                is SettingsRoute -> currentDestination?.hasRoute<SettingsRoute>() == true
                                else -> false
                            }
                            val label = stringResource(dest.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label,
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = RecordsRoute,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        composable<RecordsRoute> {
                            RecordsListScreen(
                                viewModel = viewModel,
                                onAddPerson = { navController.navigate(PersonEditorRoute(personId = null)) },
                                onOpenDetail = { id -> navController.navigate(PersonDetailRoute(personId = id)) },
                                onEditPerson = { id -> navController.navigate(PersonEditorRoute(personId = id)) },
                                onOpenLandRecords = { id -> navController.navigate(PersonLandRecordsRoute(personId = id)) },
                                onOpenBatchWithSelection = { ids ->
                                    viewModel.preselectInBatchCenter(ids)
                                    navigateTopLevel(BatchCenterRoute)
                                },
                            )
                        }
                        composable<BatchCenterRoute> {
                            BatchCenterScreen(viewModel = viewModel)
                        }
                        composable<BackupRoute> {
                            BackupScreen(viewModel = viewModel)
                        }
                        composable<SettingsRoute> {
                            SettingsScreen(viewModel = viewModel)
                        }
                        composable<PersonDetailRoute> { entry ->
                            val args = entry.toRoute<PersonDetailRoute>()
                            PersonDetailScreen(
                                personId = args.personId,
                                viewModel = viewModel,
                                onNavigateBack = { navController.popBackStack() },
                                onEditPerson = { id -> navController.navigate(PersonEditorRoute(personId = id)) },
                                onOpenLandRecords = { id -> navController.navigate(PersonLandRecordsRoute(personId = id)) },
                                onOpenDocumentViewer = { title, relPath, mime ->
                                    navController.navigate(
                                        DocumentViewerRoute(
                                            title = title,
                                            relativePath = relPath,
                                            mimeType = mime,
                                        )
                                    )
                                },
                            )
                        }
                        composable<PersonLandRecordsRoute> { entry ->
                            val args = entry.toRoute<PersonLandRecordsRoute>()
                            PersonLandRecordsScreen(
                                personId = args.personId,
                                viewModel = viewModel,
                                onNavigateBack = { navController.popBackStack() },
                                onOpenDocumentViewer = { title, relPath, mime ->
                                    navController.navigate(
                                        DocumentViewerRoute(
                                            title = title,
                                            relativePath = relPath,
                                            mimeType = mime,
                                        )
                                    )
                                },
                            )
                        }
                        composable<PersonEditorRoute> { entry ->
                            val args = entry.toRoute<PersonEditorRoute>()
                            PersonEditorScreen(
                                personId = args.personId,
                                viewModel = viewModel,
                                onNavigateBack = { navController.popBackStack() },
                                onSaved = { savedId ->
                                    if (args.personId == null) {
                                        navController.navigate(PersonDetailRoute(personId = savedId)) {
                                            popUpTo<RecordsRoute>()
                                        }
                                    } else {
                                        navController.popBackStack()
                                    }
                                },
                            )
                        }
                        composable<DocumentViewerRoute> { entry ->
                            val args = entry.toRoute<DocumentViewerRoute>()
                            DocumentViewerScreen(
                                title = args.title,
                                relativePath = args.relativePath,
                                mimeType = args.mimeType,
                                viewModel = viewModel,
                                onNavigateBack = { navController.popBackStack() },
                            )
                        }
                    }

                    if (isBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}
